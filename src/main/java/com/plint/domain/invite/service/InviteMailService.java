package com.plint.domain.invite.service;

import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import com.plint.domain.invite.entity.TeamInvite;
import com.plint.global.auth.Job;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.mail.MailService;

/**
 * 팀 초대 메일
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InviteMailService {

    private static final String SUBJECT = "[Plint] %s님이 %s 팀에 초대했어요";
    private static final String TEMPLATE = "mail/team-invite";

    private final MailService mailService;
    private final ITemplateEngine templateEngine;

    public void send(TeamInvite invite, String teamName, String inviterName, String inviteUrl) {
        String jobs = jobsText(invite.jobList());
        Context context = new Context();
        context.setVariable("teamName", teamName);
        context.setVariable("inviterName", inviterName);
        context.setVariable("jobs", jobs);
        context.setVariable("inviteUrl", inviteUrl);
        context.setVariable("expiresInDays", TeamInvite.VALIDITY.toDays());
        try {
            mailService.send(invite.getEmail(), SUBJECT.formatted(inviterName, teamName),
                    text(teamName, inviterName, inviteUrl), templateEngine.process(TEMPLATE, context));
        } catch (MailException e) {
            log.warn("초대 메일 발송 실패: inviteId={}", invite.getId(), e);
            throw new BusinessException(ErrorCode.INVITE_503_MAIL_SEND_FAILED);
        }
    }

    // 직무를 정하지 않았으면 메일에서 줄을 숨김
    private String jobsText(List<Job> jobs) {
        if (jobs.isEmpty()) {
            return null;
        }
        return jobs.stream().map(InviteMailService::jobName).collect(Collectors.joining(" · "));
    }

    private static String jobName(Job job) {
        return switch (job) {
            case PLANNER -> "기획";
            case FRONTEND -> "프론트엔드";
            case BACKEND -> "백엔드";
            case DESIGN -> "디자인";
            case QA -> "QA";
        };
    }

    // HTML을 못 보는 메일 앱용
    private String text(String teamName, String inviterName, String inviteUrl) {
        return """
                %s님이 Plint의 %s 팀에 초대했어요.

                초대 수락: %s

                초대는 %d일 동안만 쓸 수 있어요. 수락한 뒤 대표 관리자가 승인하면 팀에 들어가요.
                """.formatted(inviterName, teamName, inviteUrl, TeamInvite.VALIDITY.toDays());
    }
}
