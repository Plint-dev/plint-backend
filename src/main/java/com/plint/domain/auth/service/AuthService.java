package com.plint.domain.auth.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.auth.dto.EmailCodePurpose;
import com.plint.domain.auth.dto.EmailCodeSendRequest;
import com.plint.domain.auth.dto.EmailCodeSendResponse;
import com.plint.domain.auth.dto.EmailVerifyRequest;
import com.plint.domain.auth.dto.EmailVerifyResponse;
import com.plint.domain.auth.dto.LoginResult;
import com.plint.domain.auth.dto.NextStep;
import com.plint.domain.auth.dto.SignupRequest;
import com.plint.domain.auth.dto.SignupResponse;
import com.plint.domain.auth.dto.UserSummaryResponse;
import com.plint.domain.auth.repository.RefreshTokenRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.jwt.JwtTokenProvider;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailCodeService emailCodeService;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenRepository refreshTokenRepository;

    @Transactional
    public SignupResponse signup(SignupRequest request) {
        String email = normalize(request.email());
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.AUTH_409_EMAIL_ALREADY_USED);
        }

        User user = userRepository.save(
                User.createWithEmail(email, passwordEncoder.encode(request.password()), request.name().trim()));
        return new SignupResponse(user.getId(), false, NextStep.VERIFY_EMAIL);
    }

    // 메일 발송 중에 DB 연결을 붙잡지 않도록 트랜잭션 없이 실행
    public EmailCodeSendResponse sendEmailCode(EmailCodeSendRequest request) {
        if (request.purpose() == EmailCodePurpose.ADD_PASSWORD) {
            throw new BusinessException(ErrorCode.AUTH_400_UNSUPPORTED_PURPOSE);
        }

        String email = normalize(request.email());
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_404_USER_NOT_FOUND));
        if (user.isEmailVerified()) {
            throw new BusinessException(ErrorCode.AUTH_409_EMAIL_ALREADY_VERIFIED);
        }

        return new EmailCodeSendResponse(emailCodeService.send(email));
    }

    /**
     * 코드가 맞으면 메일 인증을 끝내고 바로 로그인 상태로 만듦
     */
    @Transactional
    public LoginResult verifyEmail(EmailVerifyRequest request) {
        String email = normalize(request.email());
        emailCodeService.verify(email, request.code());

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_404_USER_NOT_FOUND));
        if (!user.isEmailVerified()) {
            user.verifyEmail(LocalDateTime.now());
        }

        String accessToken = jwtTokenProvider.createAccessToken(user.getId());
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId());
        refreshTokenRepository.save(user.getId(), refreshToken,
                jwtTokenProvider.getProperties().refreshTokenValidity());

        EmailVerifyResponse response = new EmailVerifyResponse(
                accessToken, UserSummaryResponse.from(user), resolveNextStep(user.getId()));
        return new LoginResult(response, refreshToken);
    }

    // 소속 팀 상태로 다음 화면 결정. 팀 찾기 대기(WAITING_INVITE)는 팀 매칭 기능에서 추가
    private NextStep resolveNextStep(Long userId) {
        List<String> statuses = userRepository.findTeamMemberStatuses(userId);
        if (statuses.contains("ACTIVE")) {
            return NextStep.HOME;
        }
        if (statuses.contains("PENDING_APPROVAL")) {
            return NextStep.PENDING_APPROVAL;
        }
        return NextStep.ONBOARDING;
    }

    // 대소문자만 다른 이메일로 중복 가입되지 않게
    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
