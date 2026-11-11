package com.plint.domain.invite.service;

import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import com.plint.domain.team.entity.Team;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.auth.Job;
import com.plint.infra.mail.NoticeMail;
import com.plint.infra.mail.NoticeMailSender;

/**
 * 멤버 승인 메일 (정책서 01e: 승인되면 본인에게 메일). 실패해도 승인은 그대로, 로그만 남김
 */
@Slf4j
@Service
public class MemberApprovedMailService {

    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final NoticeMailSender noticeMailSender;
    private final String frontendUrl;

    public MemberApprovedMailService(UserRepository userRepository, TeamRepository teamRepository,
                                     NoticeMailSender noticeMailSender, @Value("${frontend.url}") String frontendUrl) {
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
        this.noticeMailSender = noticeMailSender;
        this.frontendUrl = frontendUrl;
    }

    @TransactionalEventListener
    public void onApproved(MemberApproved event) {
        try {
            User user = userRepository.findById(event.userId()).orElseThrow();
            String teamName = teamRepository.findById(event.teamId()).map(Team::getName).orElseThrow();
            String ownerName = userRepository.findById(event.ownerId()).map(User::getName).orElse("대표 관리자");
            String jobs = event.jobs().isEmpty() ? null
                    : event.jobs().stream().map(Job::displayName).collect(Collectors.joining(" · "));
            noticeMailSender.send(new NoticeMail(user.getEmail(),
                    "[Plint] %s 팀 합류가 승인됐어요".formatted(teamName),
                    "%s 팀에 합류했어요".formatted(teamName),
                    "%s님이 합류를 승인했어요. 지금 바로 팀 공간에 들어갈 수 있어요.".formatted(ownerName),
                    "맡을 직무", jobs, "팀 공간으로 가기", frontendUrl + "/", null));
        } catch (RuntimeException e) {
            log.warn("멤버 승인 메일 발송 실패: teamId={}, userId={}", event.teamId(), event.userId(), e);
        }
    }
}
