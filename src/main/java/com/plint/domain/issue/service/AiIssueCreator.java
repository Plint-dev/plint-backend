package com.plint.domain.issue.service;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.issue.entity.IssueType;
import com.plint.domain.issue.repository.IssueWriteRepository;
import com.plint.domain.issue.repository.IssueWriteRepository.NewIssue;
import com.plint.domain.issue.service.AssigneeRule.Member;
import com.plint.domain.requirement.repository.ConflictCandidateRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Conflict;

/**
 * 충돌 판정 결과를 AI 이슈로 만듦 (#24). 두 요구사항을 이슈에 연결하고 담당자는 기본값 규칙으로.
 * 타입은 요구사항 분야로, 상태는 논의(DISCUSSION), 요청자 · 기한은 비움
 */
@Component
@RequiredArgsConstructor
public class AiIssueCreator {

    private static final String SOURCE = "AI";
    private static final int SUMMARY_LIMIT = 300; // issues.summary

    private final ConflictCandidateRepository conflictCandidateRepository;
    private final IssueWriteRepository issueWriteRepository;

    /**
     * 분석을 마무리하는 트랜잭션 안에서 부름
     *
     * @return 만든 이슈 수
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int createFromConflicts(Long projectId, Long versionId) {
        List<Conflict> conflicts = conflictCandidateRepository.findConflictsWithoutIssue(versionId);
        if (conflicts.isEmpty()) {
            return 0;
        }
        issueWriteRepository.lockProject(projectId);
        List<Member> members = new ArrayList<>(issueWriteRepository.members(projectId));
        for (Conflict conflict : conflicts) {
            IssueType type = IssueType.fromFields(conflict.fields());
            Long assigneeId = AssigneeRule.choose(type, true, members);
            Long issueId = issueWriteRepository.insert(new NewIssue(projectId, conflict.title(), conflict.reason(),
                    summary(conflict.reason()), SOURCE, type, conflict.verdict(), conflict.severity(), assigneeId,
                    versionId, conflict.requirementIds()));
            conflictCandidateRepository.linkIssue(conflict.candidateId(), issueId);
            countAssigned(members, assigneeId);
        }
        return conflicts.size();
    }

    // 같은 분석에서 여러 이슈를 맡길 때 한 사람에게 몰리지 않게 맡은 수를 바로 늘림
    private static void countAssigned(List<Member> members, Long assigneeId) {
        for (int i = 0; i < members.size(); i++) {
            Member member = members.get(i);
            if (member.userId().equals(assigneeId)) {
                members.set(i, new Member(member.userId(), member.admin(), member.owner(), member.jobs(),
                        member.openIssues() + 1, member.joinedAt()));
            }
        }
    }

    private static String summary(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() > SUMMARY_LIMIT ? reason.substring(0, SUMMARY_LIMIT - 1) + "…" : reason;
    }
}
