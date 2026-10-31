package com.plint.domain.auth.service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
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

    private static final int BCRYPT_MAX_BYTES = 72;
    private static final String EMAIL_UNIQUE_CONSTRAINT = "uq_users_email";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailCodeService emailCodeService;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenRepository refreshTokenRepository;

    /**
     * 메일 인증 전 계정에 다시 가입하면 이름 · 비밀번호를 덮어씀.
     * 남이 먼저 가입해 두어도 인증(AUTH-02) 때 비밀번호를 확인하므로 그 비밀번호로는 인증할 수 없음
     */
    @Transactional
    public SignupResponse signup(SignupRequest request) {
        // @Size는 글자 수 기준이라 한글 등은 BCrypt 한도(72바이트)를 넘을 수 있음
        if (request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessException(ErrorCode.AUTH_400_PASSWORD_TOO_LONG);
        }
        String email = normalize(request.email());
        String name = request.name().trim();
        String passwordHash = passwordEncoder.encode(request.password());

        Optional<User> existing = userRepository.findByEmail(email);
        if (existing.isPresent()) {
            User user = existing.get();
            if (user.isEmailVerified()) {
                throw new BusinessException(ErrorCode.AUTH_409_EMAIL_ALREADY_USED);
            }
            user.replaceUnverifiedSignup(name, passwordHash);
            return new SignupResponse(user.getId(), false, NextStep.VERIFY_EMAIL);
        }

        try {
            User user = userRepository.saveAndFlush(User.createWithEmail(email, passwordHash, name));
            return new SignupResponse(user.getId(), false, NextStep.VERIFY_EMAIL);
        } catch (DataIntegrityViolationException e) {
            // 같은 이메일로 동시에 가입하면 조회는 둘 다 통과하고 INSERT에서 걸림
            if (isConstraintViolation(e, EMAIL_UNIQUE_CONSTRAINT)) {
                throw new BusinessException(ErrorCode.AUTH_409_EMAIL_ALREADY_USED);
            }
            throw e;
        }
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
        // 코드 확인 → 비밀번호 확인 → 코드 사용 순서. 비밀번호가 틀려도 코드는 남아 다시 가입한 뒤 그대로 쓸 수 있음
        // 비밀번호를 코드보다 먼저 확인하면 코드 없이도 비밀번호를 맞춰 볼 수 있어 순서를 지킴
        emailCodeService.check(email, request.code());

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_404_USER_NOT_FOUND));
        // 코드는 메일 주인만 받으니, 비밀번호까지 맞아야 가입한 본인이 인증한 것으로 봄
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.AUTH_400_PASSWORD_MISMATCH);
        }
        emailCodeService.consume(email, request.code());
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

    private boolean isConstraintViolation(Throwable e, String constraintName) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && constraintName.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }

    // 대소문자만 다른 이메일로 중복 가입되지 않게
    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
