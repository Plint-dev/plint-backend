package com.plint.infra.mail;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 메일 발송 (Gmail SMTP). 발송 계정이 없으면(로컬) 보내지 않고 로그로 남김
 */
@Slf4j
@Service
public class MailService {

    private static final String SENDER_NAME = "Plint";

    private final JavaMailSender mailSender;
    private final String from;

    public MailService(JavaMailSender mailSender, @Value("${spring.mail.username:}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    /**
     * HTML 메일. HTML을 못 보는 메일 앱에서는 text가 대신 보임
     *
     * @throws MailException 발송 실패 시
     */
    public void send(String to, String subject, String text, String html) {
        if (!StringUtils.hasText(from)) {
            log.info("[메일 미발송: MAIL_USERNAME 없음] to={}, subject={}\n{}", to, subject, text);
            return;
        }
        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from, SENDER_NAME);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(text, html);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new MailPreparationException("메일을 만들지 못했습니다.", e);
        }
        mailSender.send(message);
    }
}
