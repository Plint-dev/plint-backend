package com.plint.domain.matching.service;

import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.plint.global.auth.Job;
import com.plint.infra.mail.NoticeMail;
import com.plint.infra.mail.NoticeMailSender;

/**
 * 지원 단계 변경 메일 (정책서 17d: 단계를 바꾸면 지원자에게 메일)
 */
@Slf4j
@Service
public class ApplicationStageMailService {

    private static final String MY_APPLICATIONS = "/find-team/applications";
    private static final DateTimeFormatter EXPIRES_AT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final NoticeMailSender noticeMailSender;
    private final String frontendUrl;

    public ApplicationStageMailService(NoticeMailSender noticeMailSender, @Value("${frontend.url}") String frontendUrl) {
        this.noticeMailSender = noticeMailSender;
        this.frontendUrl = frontendUrl;
    }

    /**
     * @return 보냈으면 true. 실패해도 단계는 바뀐 그대로
     */
    public boolean send(StageChange change) {
        if (change.email() == null) {
            log.warn("지원 단계 메일 미발송 (지원서에 이메일 없음): applicationId={}", change.applicationId());
            return false;
        }
        try {
            noticeMailSender.send(mail(change));
            return true;
        } catch (RuntimeException e) {
            log.warn("지원 단계 메일 발송 실패: applicationId={}", change.applicationId(), e);
            return false;
        }
    }

    private NoticeMail mail(StageChange change) {
        String team = change.teamName();
        String role = Job.valueOf(change.role()).displayName();
        return switch (change.status()) {
            case "DOC_PASSED" -> new NoticeMail(change.email(),
                    "[Plint] %s 팀 서류 전형을 통과했어요".formatted(team),
                    "서류를 통과했어요",
                    change.hasInterview()
                            ? "%s 팀에서 지원서를 확인했어요. 면접 시간을 고를 수 있게 되면 다시 메일로 알려 드려요.".formatted(team)
                            : "%s 팀에서 지원서를 확인했어요. 결과가 나오면 다시 메일로 알려 드려요.".formatted(team),
                    "지원 역할", role, "내 지원 현황 보기", frontendUrl + MY_APPLICATIONS, null);
            case "INTERVIEW" -> new NoticeMail(change.email(),
                    "[Plint] %s 팀 면접 시간을 골라 주세요".formatted(team),
                    "면접 시간을 골라 주세요",
                    "%s 팀이 면접 시간을 열었어요. 가능한 시간 하나를 골라 주세요.".formatted(team),
                    "지원 역할", role, "면접 시간 고르기",
                    frontendUrl + MY_APPLICATIONS + "/" + change.applicationId() + "/interview", null);
            case "ACCEPTED" -> accepted(change, team, role);
            case "REJECTED" -> new NoticeMail(change.email(),
                    "[Plint] %s 팀 지원 결과를 알려 드려요".formatted(team),
                    "이번에는 함께하지 못하게 됐어요",
                    "%s 팀에 지원해 주셔서 고마워요. 아쉽지만 이번에는 함께하지 못하게 됐어요. 다른 공고도 둘러보세요."
                            .formatted(team),
                    "지원 역할", role, "공고 보러 가기", frontendUrl + "/find-team", null);
            default -> throw new IllegalArgumentException("메일을 보낼 단계가 아닙니다: " + change.status());
        };
    }

    // 수락 전 초대가 있으면 수락 링크(실제 만료 시각 · 초대에 정한 직무), 이미 팀에 있거나 승인 대기면 내 지원 현황
    private NoticeMail accepted(StageChange change, String team, String role) {
        StageChange.Invite invite = change.invite();
        if (invite == null) {
            return new NoticeMail(change.email(), "[Plint] %s 팀에 합격했어요".formatted(team), "합격했어요",
                    "%s 팀에 합격했어요. 함께하게 되어 반가워요.".formatted(team),
                    "맡을 직무", role, "내 지원 현황 보기", frontendUrl + MY_APPLICATIONS, null);
        }
        String jobs = invite.jobs().isEmpty() ? role
                : invite.jobs().stream().map(Job::displayName).collect(Collectors.joining(" · "));
        return new NoticeMail(change.email(), "[Plint] %s 팀에 합격했어요".formatted(team), "합격했어요",
                "%s 팀에 합격했어요. 초대를 수락하고 대표 관리자가 승인하면 팀에 들어가요.".formatted(team),
                "맡을 직무", jobs, "초대 수락하기", frontendUrl + "/invite/" + invite.token(),
                "초대는 %s까지 쓸 수 있어요.".formatted(EXPIRES_AT.format(invite.expiresAt())));
    }
}
