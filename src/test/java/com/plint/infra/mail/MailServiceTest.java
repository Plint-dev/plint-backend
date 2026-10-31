package com.plint.infra.mail;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

class MailServiceTest {

    private final JavaMailSender mailSender = mock(JavaMailSender.class);

    @Test
    void 운영에서_발송_계정이_없으면_성공으로_넘기지_않고_실패한다() {
        MailService mailService = new MailService(mailSender, "", false);

        assertThatThrownBy(() -> mailService.send("a@test.plint", "제목", "123456", "<p>123456</p>"))
                .isInstanceOf(MailSendException.class);
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    void 로컬에서_발송_계정이_없으면_로그로_대신한다() {
        MailService mailService = new MailService(mailSender, "", true);

        assertThatCode(() -> mailService.send("a@test.plint", "제목", "123456", "<p>123456</p>"))
                .doesNotThrowAnyException();
        verify(mailSender, never()).send(any(MimeMessage.class));
    }
}
