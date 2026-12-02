package com.plint.domain.auth.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.auth.dto.PasswordChangeRequest;
import com.plint.domain.auth.dto.SessionResponse;
import com.plint.domain.auth.repository.LoginAttemptRepository;
import com.plint.domain.auth.repository.RefreshTokenRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 계정 보안 (AUTH-17 ~ 19 · 22): 로그인한 기기 · 기기 로그아웃 · 계정 삭제 · 비밀번호 변경
 */
@Service
@RequiredArgsConstructor
public class AccountSecurityService {

    private static final String DELETED_NAME = "탈퇴한 사용자";

    private final RefreshTokenRepository refreshTokenRepository;
    private final AuthService authService;
    private final JdbcClient jdbcClient;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptRepository loginAttemptRepository;

    /**
     * 현재 비밀번호를 확인하고 새 비밀번호로 바꿈. 지금 기기만 남기고 다른 기기는 모두 로그아웃
     * (refreshToken 쿠키가 없어 지금 기기를 모르면 모든 기기). 현재 비밀번호를 틀리면 로그인 실패로 세어
     * 10분 안에 5번이면 로그인과 함께 잠김 (훔친 Access Token으로 비밀번호를 맞춰 보지 못하게)
     *
     * @return 로그아웃한 다른 기기 수
     */
    @Transactional
    public int changePassword(Long userId, PasswordChangeRequest request, String refreshToken) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_404_USER_NOT_FOUND));
        if (!user.hasPassword()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "비밀번호로 로그인하는 계정이 아닙니다.");
        }
        String email = user.getEmail();
        if (loginAttemptRepository.isLocked(email)) {
            throw new BusinessException(ErrorCode.AUTH_429_LOGIN_LOCKED);
        }
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            loginAttemptRepository.increaseFailed(email);
            throw new BusinessException(ErrorCode.AUTH_400_CURRENT_PASSWORD_WRONG);
        }
        loginAttemptRepository.reset(email);
        PasswordPolicy.validateBytes(request.newPassword());
        if (request.newPassword().equals(request.currentPassword())) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "현재 비밀번호와 다른 비밀번호를 써 주세요.");
        }

        user.changePassword(passwordEncoder.encode(request.newPassword()));
        String current = authService.currentSessionId(userId, refreshToken);
        if (current == null) {
            int count = refreshTokenRepository.sessions(userId).size();
            refreshTokenRepository.deleteAll(userId);
            return count;
        }
        return logoutAll(userId, refreshToken, true);
    }

    /**
     * @param refreshToken 이 요청의 refreshToken 쿠키 (지금 기기 표시용)
     */
    public List<SessionResponse> sessions(Long userId, String refreshToken) {
        String current = authService.currentSessionId(userId, refreshToken);
        return refreshTokenRepository.sessions(userId).stream()
                .map(session -> new SessionResponse(session.sessionId(), session.device(), session.ip(),
                        kst(session.createdAt()), kst(session.lastUsedAt()),
                        Objects.equals(session.sessionId(), current)))
                .toList();
    }

    /**
     * @return 지금 기기를 로그아웃했으면 true (쿠키를 지워야 함)
     */
    public boolean logoutSession(Long userId, String sessionId, String refreshToken) {
        if (!refreshTokenRepository.exists(userId, sessionId)) {
            throw new BusinessException(ErrorCode.AUTH_404_SESSION_NOT_FOUND);
        }
        refreshTokenRepository.delete(userId, sessionId);
        return sessionId.equals(authService.currentSessionId(userId, refreshToken));
    }

    /**
     * @param keepCurrent true면 지금 기기만 남김 (다른 기기 로그아웃), false면 모든 기기
     * @return 로그아웃한 기기 수
     */
    public int logoutAll(Long userId, String refreshToken, boolean keepCurrent) {
        String current = keepCurrent ? authService.currentSessionId(userId, refreshToken) : null;
        if (keepCurrent && current == null) {
            throw new BusinessException(ErrorCode.AUTH_401_REFRESH_EXPIRED);
        }
        int count = 0;
        for (RefreshTokenRepository.Session session : refreshTokenRepository.sessions(userId)) {
            if (!session.sessionId().equals(current)) {
                refreshTokenRepository.delete(userId, session.sessionId());
                count++;
            }
        }
        if (!keepCurrent) {
            refreshTokenRepository.deleteAll(userId);
        }
        return count;
    }

    /**
     * 되돌릴 수 없음. 대표 관리자인 팀이 있으면 먼저 위임해야 함. 모든 팀에서 나가고, 이메일 · 이름 · 로그인 수단 ·
     * 팀 찾기 프로필을 지워 같은 이메일로 다시 가입할 수 있게 함. 남긴 이슈 · 의견 등은 "탈퇴한 사용자"로 남음
     */
    @Transactional
    public void deleteAccount(Long userId) {
        List<String> ownedTeams = jdbcClient.sql("""
                        SELECT t.name FROM team_members m JOIN teams t ON t.team_id = m.team_id
                        WHERE m.user_id = :userId AND m.status = 'ACTIVE' AND m.is_owner AND t.deleted_at IS NULL
                        """)
                .param("userId", userId)
                .query(String.class)
                .list();
        if (!ownedTeams.isEmpty()) {
            throw new BusinessException(ErrorCode.USER_409_OWNER_TRANSFER_REQUIRED,
                    "대표 관리자인 팀(%s)이 있습니다. 대표 관리자를 넘긴 뒤 탈퇴할 수 있습니다."
                            .formatted(String.join(", ", ownedTeams)));
        }
        jdbcClient.sql("""
                        UPDATE team_members SET status = 'REMOVED', is_admin = false
                        WHERE user_id = :userId AND status = 'ACTIVE'
                        """)
                .param("userId", userId)
                .update();
        jdbcClient.sql("""
                        UPDATE users SET email = :email, name = :name, password_hash = NULL, google_sub = NULL,
                                         email_verified_at = NULL, roles = NULL, skills = NULL, available_hours = NULL,
                                         work_type = NULL, portfolio_url = NULL, github_url = NULL, github_login = NULL,
                                         github_connected = false, updated_at = now()
                        WHERE user_id = :userId
                        """)
                .param("email", "deleted-" + userId + "@deleted.plint.invalid")
                .param("name", DELETED_NAME)
                .param("userId", userId)
                .update();
        refreshTokenRepository.deleteAll(userId);
    }

    private static OffsetDateTime kst(Instant instant) {
        return instant == null ? null : instant.atZone(KstTime.ZONE).toOffsetDateTime();
    }
}
