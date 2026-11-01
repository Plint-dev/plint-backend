package com.plint.infra.oauth;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * Google 로그인 (OpenID Connect). 로그인 주소를 만들고, 돌아온 code를 ID 토큰으로 바꿔 검증
 */
@Slf4j
@Component
@EnableConfigurationProperties(GoogleOAuthProperties.class)
public class GoogleOAuthClient {

    private static final String AUTHORIZE_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String JWK_SET_URL = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final GoogleOAuthProperties properties;
    private final RestClient restClient;
    private final NimbusJwtDecoder idTokenDecoder;

    public GoogleOAuthClient(GoogleOAuthProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();

        // 서명(Google 공개키) · 만료 · 발급자 · 우리 앱용 토큰인지 확인
        this.idTokenDecoder = NimbusJwtDecoder.withJwkSetUri(JWK_SET_URL).build();
        this.idTokenDecoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtClaimValidator<String>("iss", ISSUERS::contains),
                new JwtClaimValidator<List<String>>("aud",
                        aud -> aud != null && aud.contains(properties.clientId()))));
    }

    /**
     * @param state 로그인 요청을 보낸 브라우저인지 확인하는 값 (CSRF 방지)
     * @param nonce ID 토큰이 이번 요청에서 나온 것인지 확인하는 값 (재사용 방지)
     */
    public String authorizeUrl(String state, String nonce) {
        return UriComponentsBuilder.fromUriString(AUTHORIZE_URL)
                .queryParam("response_type", "code")
                .queryParam("client_id", properties.clientId())
                .queryParam("redirect_uri", properties.redirectUri())
                .queryParam("scope", "openid email profile")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("prompt", "select_account")
                .encode()
                .build()
                .toUriString();
    }

    public GoogleUser fetchUser(String code, String nonce) {
        try {
            TokenResponse token = restClient.post()
                    .uri(TOKEN_URL)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(tokenForm(code))
                    .retrieve()
                    .body(TokenResponse.class);
            if (token == null || token.idToken() == null) {
                throw new BusinessException(ErrorCode.AUTH_401_OAUTH_FAILED);
            }
            Jwt idToken = idTokenDecoder.decode(token.idToken());
            if (!nonce.equals(idToken.getClaimAsString("nonce"))) {
                throw new BusinessException(ErrorCode.AUTH_401_OAUTH_FAILED);
            }
            return new GoogleUser(
                    idToken.getSubject(),
                    idToken.getClaimAsString("email"),
                    Boolean.TRUE.equals(idToken.getClaimAsBoolean("email_verified")),
                    idToken.getClaimAsString("name"));
        } catch (RestClientException | JwtException e) {
            log.warn("Google 로그인 실패", e);
            throw new BusinessException(ErrorCode.AUTH_401_OAUTH_FAILED);
        }
    }

    private MultiValueMap<String, String> tokenForm(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("redirect_uri", properties.redirectUri());
        return form;
    }

    private record TokenResponse(@JsonProperty("id_token") String idToken) {
    }
}
