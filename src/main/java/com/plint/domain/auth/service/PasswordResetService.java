package com.plint.domain.auth.service;

import java.util.Locale;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.auth.dto.EmailCodePurpose;
import com.plint.domain.auth.dto.EmailCodeSendResponse;
import com.plint.domain.auth.dto.PasswordResetCodeRequest;
import com.plint.domain.auth.dto.PasswordResetRequest;
import com.plint.domain.auth.repository.EmailCodeRepository;
import com.plint.domain.auth.repository.LoginAttemptRepository;
import com.plint.domain.auth.repository.RefreshTokenRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.mail.NoticeMail;
import com.plint.infra.mail.NoticeMailSender;

/**
 * 잊은 비밀번호 재설정 (AUTH-20 · 21).
 * 가입한 이메일인지 알 수 없게, 코드 요청은 어떤 이메일이든 같은 응답을 줌
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final String GOOGLE_ONLY_SUBJECT = "[Plint] 비밀번호 재설정 안내";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailCodeService emailCodeService;
    private final EmailCodeRepository emailCodeRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final LoginAttemptRepository loginAttemptRepository;
    private final NoticeMailSender noticeMailSender;

    @Value("${frontend.url}")
    private String frontendUrl;

    /**
     * 비밀번호로 가입하고 메일 인증까지 마친 계정이면 코드를, Google로만 가입한 계정이면 "Google로 로그인" 안내를 메일로 보냄.
     * 없는 이메일 · 메일 인증 전 계정은 아무것도 보내지 않음 (응답은 모두 같음).
     * 재전송 1분 제한은 계정이 없어도 똑같이 걸어 응답으로 가입 여부를 알 수 없게 함
     */
    public EmailCodeSendResponse sendCode(PasswordResetCodeRequest request) {
        String email = normalize(request.email());
        if (!emailCodeRepository.tryStartCooldown(email)) {
            throw new BusinessException(ErrorCode.AUTH_429_TOO_MANY_REQUESTS);
        }

        User user = userRepository.findByEmail(email)
                .filter(User::isEmailVerified)
                .orElse(null);
        if (user != null && user.hasPassword()) {
            emailCodeService.issue(EmailCodePurpose.RESET_PASSWORD, email);
        } else if (user != null) {
            sendGoogleOnlyNotice(email);
        }
        return new EmailCodeSendResponse(EmailCodeRepository.CODE_TTL.toSeconds());
    }

    /**
     * 코드가 맞으면 새 비밀번호로 바꾸고, 모든 기기에서 로그아웃 · 로그인 잠금 해제. 바로 로그인시키지는 않음
     */
    @Transactional
    public void reset(PasswordResetRequest request) {
        String email = normalize(request.email());
        PasswordPolicy.validateBytes(request.newPassword());
        emailCodeService.check(EmailCodePurpose.RESET_PASSWORD, email, request.code());

        // 코드를 받은 뒤 계정이 지워졌거나 Google 전용으로 바뀐 경우
        User user = userRepository.findByEmail(email)
                .filter(found -> found.isEmailVerified() && found.hasPassword())
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_410_CODE_EXPIRED));
        emailCodeService.consume(EmailCodePurpose.RESET_PASSWORD, email, request.code());

        user.changePassword(passwordEncoder.encode(request.newPassword()));
        refreshTokenRepository.deleteAll(user.getId());
        loginAttemptRepository.reset(email);
    }

    // 안내 메일은 코드가 아니라서 실패해도 다시 요청하면 됨. 실패를 알리면 가입 여부가 드러나므로 로그만 남김
    private void sendGoogleOnlyNotice(String email) {
        try {
            noticeMailSender.send(new NoticeMail(email, GOOGLE_ONLY_SUBJECT,
                    "Google 계정으로 가입한 이메일이에요",
                    "이 이메일은 비밀번호 없이 Google 계정으로 가입되어 있어서 재설정할 비밀번호가 없어요. "
                            + "로그인 화면에서 'Google로 계속하기'를 눌러 주세요.",
                    null, null, "로그인하러 가기", frontendUrl + "/login",
                    "본인이 요청하지 않았다면 이 메일을 무시해 주세요."));
        } catch (MailException e) {
            log.warn("비밀번호 재설정 안내 메일 발송 실패: to={}", email, e);
        }
    }

    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
