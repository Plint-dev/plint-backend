package com.plint.domain.auth.service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import com.plint.domain.auth.dto.LoginRequest;
import com.plint.domain.auth.dto.LoginResponse;
import com.plint.domain.auth.dto.LoginResult;
import com.plint.domain.auth.dto.NextStep;
import com.plint.domain.auth.dto.SignupRequest;
import com.plint.domain.auth.dto.SignupResponse;
import com.plint.domain.auth.dto.TokenRefreshResponse;
import com.plint.domain.auth.dto.UserSummaryResponse;
import com.plint.domain.auth.repository.LoginAttemptRepository;
import com.plint.domain.auth.repository.RefreshTokenRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.domain.user.repository.UserTeamQueryRepository;
import com.plint.domain.user.repository.UserTeamQueryRepository.TeamMembershipRow;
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
    private final LoginAttemptRepository loginAttemptRepository;
    private final UserTeamQueryRepository userTeamQueryRepository;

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
    public LoginResult<EmailVerifyResponse> verifyEmail(EmailVerifyRequest request) {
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
        String refreshToken = issueRefreshToken(user.getId());

        EmailVerifyResponse response = new EmailVerifyResponse(
                accessToken, UserSummaryResponse.from(user), resolveDestination(user.getId()).next());
        return new LoginResult<>(response, refreshToken);
    }

    /**
     * 실패 이유(없는 이메일 · 틀린 비밀번호 · Google 전용 계정)는 구분해 알려 주지 않음.
     * 같은 이메일로 10분 안에 5번 틀리면 비밀번호가 맞아도 잠금
     */
    @Transactional(readOnly = true)
    public LoginResult<LoginResponse> login(LoginRequest request) {
        String email = normalize(request.email());
        if (loginAttemptRepository.isLocked(email)) {
            throw new BusinessException(ErrorCode.AUTH_429_LOGIN_LOCKED);
        }

        User user = userRepository.findByEmail(email)
                .filter(found -> found.getPasswordHash() != null
                        && passwordEncoder.matches(request.password(), found.getPasswordHash()))
                .orElse(null);
        if (user == null) {
            loginAttemptRepository.increaseFailed(email);
            throw new BusinessException(ErrorCode.AUTH_401_LOGIN_FAILED);
        }
        loginAttemptRepository.reset(email);
        // 비밀번호가 맞은 뒤에만 알려서 남의 가입 여부를 확인하는 데 쓰이지 않게
        if (!user.isEmailVerified()) {
            throw new BusinessException(ErrorCode.AUTH_403_EMAIL_NOT_VERIFIED);
        }

        String accessToken = jwtTokenProvider.createAccessToken(user.getId());
        String refreshToken = issueRefreshToken(user.getId());
        Destination destination = resolveDestination(user.getId());
        LoginResponse response = new LoginResponse(accessToken, UserSummaryResponse.from(user),
                destination.next(), destination.teamId(), destination.projectId());
        return new LoginResult<>(response, refreshToken);
    }

    /**
     * Refresh Token을 새로 바꿔 줌 (한 번 쓴 Refresh Token은 다시 못 씀).
     * 바꾼 직후 10초 안에 직전 토큰이 오면 동시 요청(탭 여러 개)으로 보고 방금 바꾼 토큰을 그대로 줌.
     * 그 뒤에 이미 바뀐 토큰이 다시 오면 탈취로 보고 그 회원의 토큰을 모두 끊어 다시 로그인하게 함
     */
    @Transactional(readOnly = true)
    public LoginResult<TokenRefreshResponse> refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.AUTH_401_REFRESH_EXPIRED);
        }
        Long userId = jwtTokenProvider.parseRefreshToken(refreshToken);
        if (!userRepository.existsById(userId)) {
            throw new BusinessException(ErrorCode.AUTH_401_REFRESH_EXPIRED);
        }

        String issued = refreshTokenRepository.rotate(
                userId, refreshToken, jwtTokenProvider.createRefreshToken(userId), refreshTokenValidity());
        if (issued == null) {
            refreshTokenRepository.delete(userId);
            throw new BusinessException(ErrorCode.AUTH_401_REFRESH_EXPIRED);
        }
        return new LoginResult<>(new TokenRefreshResponse(jwtTokenProvider.createAccessToken(userId)), issued);
    }

    /**
     * Refresh Token을 무효로 함. 이미 발급한 Access Token은 만료(30분)까지 남으므로 프론트엔드가 버림
     */
    public void logout(Long userId) {
        refreshTokenRepository.delete(userId);
    }

    private String issueRefreshToken(Long userId) {
        String refreshToken = jwtTokenProvider.createRefreshToken(userId);
        refreshTokenRepository.save(userId, refreshToken, refreshTokenValidity());
        return refreshToken;
    }

    private Duration refreshTokenValidity() {
        return jwtTokenProvider.getProperties().refreshTokenValidity();
    }

    // 소속 팀 상태로 다음 화면 결정. 팀 찾기 대기(WAITING_INVITE)는 팀 매칭 기능에서 추가
    private Destination resolveDestination(Long userId) {
        List<TeamMembershipRow> memberships = userTeamQueryRepository.findMemberships(userId);
        Optional<TeamMembershipRow> active = memberships.stream()
                .filter(membership -> "ACTIVE".equals(membership.status()))
                .findFirst();
        if (active.isPresent()) {
            Long teamId = active.get().teamId();
            return new Destination(NextStep.HOME, teamId,
                    userTeamQueryRepository.findLatestProjectId(teamId).orElse(null));
        }
        return memberships.stream()
                .filter(membership -> "PENDING_APPROVAL".equals(membership.status()))
                .findFirst()
                .map(pending -> new Destination(NextStep.PENDING_APPROVAL, pending.teamId(), null))
                .orElse(new Destination(NextStep.ONBOARDING, null, null));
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

    private record Destination(NextStep next, Long teamId, Long projectId) {
    }
}
