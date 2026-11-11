package com.plint.infra.mail;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * 알림 메일 공통 틀로 보내기
 */
@Component
@RequiredArgsConstructor
public class NoticeMailSender {

    private static final String TEMPLATE = "mail/notice";

    private final MailService mailService;
    private final ITemplateEngine templateEngine;

    /**
     * @throws org.springframework.mail.MailException 발송 실패 시
     */
    public void send(NoticeMail mail) {
        Context context = new Context();
        context.setVariable("heading", mail.heading());
        context.setVariable("body", mail.body());
        context.setVariable("boxLabel", mail.boxLabel());
        context.setVariable("boxValue", mail.boxValue());
        context.setVariable("buttonText", mail.buttonText());
        context.setVariable("buttonUrl", mail.buttonUrl());
        context.setVariable("note", mail.note());
        mailService.send(mail.to(), mail.subject(), text(mail), templateEngine.process(TEMPLATE, context));
    }

    // HTML을 못 보는 메일 앱용
    private static String text(NoticeMail mail) {
        StringBuilder text = new StringBuilder()
                .append(mail.heading()).append("\n\n")
                .append(mail.body()).append("\n");
        if (mail.boxValue() != null) {
            text.append(mail.boxLabel()).append(": ").append(mail.boxValue()).append("\n");
        }
        text.append("\n").append(mail.buttonText()).append(": ").append(mail.buttonUrl()).append("\n");
        if (mail.note() != null) {
            text.append("\n").append(mail.note()).append("\n");
        }
        return text.toString();
    }
}
