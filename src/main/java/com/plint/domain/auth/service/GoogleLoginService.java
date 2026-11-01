package com.plint.domain.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.domain.auth.dto.GoogleAuthorizeResponse;
import com.plint.domain.auth.dto.GoogleAuthorizeResult;
import com.plint.domain.auth.dto.GoogleCallbackResult;
import com.plint.domain.auth.dto.LoginResult;
import com.plint.domain.auth.dto.NextStep;
import com.plint.domain.auth.repository.OAuthStateRepository;
import com.plint.domain.auth.repository.OAuthStateRepository.OAuthState;
import com.plint.domain.invite.service.InviteService;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.oauth.GoogleOAuthClient;
import com.plint.infra.oauth.GoogleUser;

/**
 * Google 로그인 흐름: 로그인 주소 발급(AUTH-05) → Google 로그인 → 콜백(AUTH-06)에서 로그인 후 프론트엔드로 이동
 */
@Slf4j
@Service
public class GoogleLoginService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DEFAULT_REDIRECT = "/";
    private static final int MAX_REDIRECT_LENGTH = 200;

    private final GoogleOAuthClient googleOAuthClient;
    private final OAuthStateRepository oAuthStateRepository;
    private final AuthService authService;
    private final InviteService inviteService;
    private final String frontendUrl;

    public GoogleLoginService(GoogleOAuthClient googleOAuthClient, OAuthStateRepository oAuthStateRepository,
                              AuthService authService, InviteService inviteService,
                              @Value("${frontend.url}") String frontendUrl) {
        this.googleOAuthClient = googleOAuthClient;
        this.oAuthStateRepository = oAuthStateRepository;
        this.authService = authService;
        this.inviteService = inviteService;
        this.frontendUrl = frontendUrl;
    }

    /**
     * state는 Redis와 브라우저 쿠키 양쪽에 남김. 콜백에서 둘 다 맞아야 이 브라우저가 시작한 로그인으로 봄
     */
    public GoogleAuthorizeResult authorize(String inviteToken, String redirect) {
        // 초대 링크에서 시작했으면 Google로 보내기 전에 초대가 살아 있는지 확인
        if (inviteToken != null) {
            inviteService.validate(inviteToken);
        }
        String state = randomToken();
        String nonce = randomToken();
        oAuthStateRepository.save(state, new OAuthState(nonce, safeRedirect(redirect), inviteToken));
        return new GoogleAuthorizeResult(new GoogleAuthorizeResponse(googleOAuthClient.authorizeUrl(state, nonce)), state);
    }

    /**
     * 브라우저가 Google에서 돌아온 요청이라 실패해도 JSON 대신 프론트엔드 로그인 화면으로 보냄
     *
     * @param cookieState 로그인을 시작한 브라우저의 state 쿠키
     * @param error 사용자가 Google 로그인을 취소하면 Google이 채워 보냄
     */
    public GoogleCallbackResult callback(String code, String state, String cookieState, String error) {
        if (!sameState(state, cookieState)) {
            return failure(ErrorCode.AUTH_400_INVALID_STATE);
        }
        OAuthState saved = oAuthStateRepository.consume(state);
        if (saved == null) {
            return failure(ErrorCode.AUTH_400_INVALID_STATE);
        }
        if (error != null || code == null || code.isBlank()) {
            return failure(ErrorCode.AUTH_401_OAUTH_FAILED);
        }

        try {
            GoogleUser googleUser = googleOAuthClient.fetchUser(code, saved.nonce());
            LoginResult<NextStep> result = authService.loginWithGoogle(googleUser);
            // 초대 링크로 들어왔으면 프론트엔드가 로그인 뒤 초대 수락(AUTH-11)을 부를 수 있게 토큰을 돌려줌
            UriComponentsBuilder redirectUrl = UriComponentsBuilder.fromUriString(frontendUrl + saved.redirect())
                    .queryParam("next", result.response());
            if (saved.inviteToken() != null) {
                redirectUrl.queryParam("inviteToken", saved.inviteToken());
            }
            return new GoogleCallbackResult(redirectUrl.build().toUriString(), result.refreshToken());
        } catch (BusinessException e) {
            return failure(e.getErrorCode());
        } catch (RuntimeException e) {
            log.error("Google 로그인 처리 중 오류", e);
            return failure(ErrorCode.AUTH_401_OAUTH_FAILED);
        }
    }

    private GoogleCallbackResult failure(ErrorCode errorCode) {
        String redirectUrl = UriComponentsBuilder.fromUriString(frontendUrl + "/login")
                .queryParam("error", errorCode.name())
                .build()
                .toUriString();
        return new GoogleCallbackResult(redirectUrl, null);
    }

    private boolean sameState(String state, String cookieState) {
        if (state == null || cookieState == null) {
            return false;
        }
        return MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), cookieState.getBytes(StandardCharsets.UTF_8));
    }

    // 다른 사이트로 보내지 못하게 프론트엔드 안의 경로("/..."로 시작)만 받음
    private String safeRedirect(String redirect) {
        if (redirect == null || redirect.isBlank() || redirect.length() > MAX_REDIRECT_LENGTH
                || !redirect.startsWith("/") || redirect.startsWith("//")
                || redirect.contains("\\") || redirect.chars().anyMatch(Character::isISOControl)) {
            return DEFAULT_REDIRECT;
        }
        return redirect;
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
