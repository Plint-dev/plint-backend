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
import com.plint.domain.issue.service.ConflictGrouping.Group;
import com.plint.domain.requirement.repository.ConflictCandidateRepository;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Conflict;

/**
 * 충돌 판정 결과를 AI 이슈로 만듦 (#24). 같은 원인의 판정은 하나로 묶어(TC-12) 요구사항을 모두 연결하고 담당자는 기본값 규칙으로.
 * 타입은 요구사항 분야로, 상태는 논의(DISCUSSION), 요청자 · 기한은 비움
 */
@Component
@RequiredArgsConstructor
public class AiIssueCreator {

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
        // 같은 원인(같은 종류 · 서로 모두 충돌)인 판정은 이슈 하나로
        List<Group> groups = ConflictGrouping.group(conflicts);
        for (Group group : groups) {
            Conflict lead = group.lead();
            IssueType type = IssueType.fromFields(group.fields());
            Long assigneeId = AssigneeRule.choose(type, true, members);
            Long issueId = issueWriteRepository.insert(NewIssue.ai(projectId, lead.title(), lead.reason(),
                    summary(lead.reason()), type, lead.verdict(), lead.severity(), assigneeId,
                    versionId, group.requirementIds()));
            group.conflicts().forEach(conflict -> conflictCandidateRepository.linkIssue(conflict.candidateId(),
                    issueId));
            AssigneeRule.countAssigned(members, assigneeId);
        }
        return groups.size();
    }

    private static String summary(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() > SUMMARY_LIMIT ? reason.substring(0, SUMMARY_LIMIT - 1) + "…" : reason;
    }
}
