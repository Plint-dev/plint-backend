package com.plint.domain.auth.service;

import java.security.SecureRandom;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import com.plint.domain.auth.dto.EmailCodePurpose;
import com.plint.domain.auth.repository.EmailCodeRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.mail.MailService;

/**
 * 6자리 인증 코드 발급 · 메일 발송 · 확인
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailCodeService {

    // 10분 안에 100만 가지 코드를 다 대입해 보지 못하게 틀린 횟수를 제한
    static final int MAX_FAILED_COUNT = 5;

    private static final String SUBJECT = "[Plint] 인증 코드 %s"; // 휴대폰 알림에서 바로 보이게 제목에 코드 포함
    private static final String RESET_SUBJECT = "[Plint] 비밀번호 재설정 코드 %s";
    private static final String TEMPLATE = "mail/email-code";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailCodeRepository emailCodeRepository;
    private final MailService mailService;
    private final ITemplateEngine templateEngine;

    /**
     * @return 코드 유효 시간(초)
     */
    public long send(EmailCodePurpose purpose, String email) {
        if (!emailCodeRepository.tryStartCooldown(email)) {
            throw new BusinessException(ErrorCode.AUTH_429_TOO_MANY_REQUESTS);
        }
        return issue(purpose, email);
    }

    /**
     * 재전송 제한 없이 코드를 새로 만들어 보냄. 재전송 1분 제한은 부르는 쪽에서 먼저 걸어 둠
     *
     * @return 코드 유효 시간(초)
     */
    public long issue(EmailCodePurpose purpose, String email) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        emailCodeRepository.save(purpose, email, code);

        try {
            boolean reset = purpose == EmailCodePurpose.RESET_PASSWORD;
            mailService.send(email, (reset ? RESET_SUBJECT : SUBJECT).formatted(code),
                    mailText(code, reset), mailHtml(code, reset));
        } catch (MailException e) {
            log.warn("인증 메일 발송 실패: to={}", email, e);
            emailCodeRepository.deleteWithCooldown(purpose, email);
            throw new BusinessException(ErrorCode.AUTH_503_MAIL_SEND_FAILED);
        }
        return EmailCodeRepository.CODE_TTL.toSeconds();
    }

    /**
     * 코드가 맞는지 확인만 함. 다른 확인(비밀번호)이 끝나면 {@link #consume}으로 지움
     */
    public void check(EmailCodePurpose purpose, String email, String code) {
        switch (emailCodeRepository.check(purpose, email, code, MAX_FAILED_COUNT)) {
            case MATCHED -> {
            }
            case MISMATCHED -> throw new BusinessException(ErrorCode.AUTH_400_CODE_INVALID);
            case NOT_FOUND -> throw new BusinessException(ErrorCode.AUTH_410_CODE_EXPIRED);
        }
    }

    /**
     * 코드를 지워 한 번만 쓰이게 함. 동시 요청으로 이미 쓰였으면 만료로 처리
     */
    public void consume(EmailCodePurpose purpose, String email, String code) {
        if (!emailCodeRepository.consume(purpose, email, code)) {
            throw new BusinessException(ErrorCode.AUTH_410_CODE_EXPIRED);
        }
    }

    private String mailHtml(String code, boolean reset) {
        Context context = new Context();
        context.setVariable("code", code);
        context.setVariable("reset", reset);
        context.setVariable("expiresInMinutes", EmailCodeRepository.CODE_TTL.toMinutes());
        return templateEngine.process(TEMPLATE, context);
    }

    // HTML을 못 보는 메일 앱용
    private String mailText(String code, boolean reset) {
        return """
                Plint %s 코드입니다.

                인증 코드: %s

                10분 안에 입력해 주세요.
                본인이 요청하지 않았다면 이 메일을 무시해 주세요.
                """.formatted(reset ? "비밀번호 재설정" : "이메일 인증", code);
    }
}
