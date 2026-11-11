package com.plint.domain.team.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.team.dto.MemberAction;
import com.plint.domain.team.dto.MemberBlockedReason;
import com.plint.domain.team.dto.MemberRemoveResponse;
import com.plint.domain.team.dto.MemberResponse;
import com.plint.domain.team.dto.MemberRoleResponse;
import com.plint.domain.team.dto.MemberUpdateRequest;
import com.plint.domain.team.dto.MemberUpdateResponse;
import com.plint.domain.team.dto.OwnerTransferResponse;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;
import com.plint.domain.team.repository.MemberAssignmentRepository;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.team.service.JobAdminRule.Admin;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.auth.TeamRole;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 멤버 목록 · 역할 · 직무 변경, 내보내기 · 나가기 (TEAM-03~09).
 * 바꾸는 작업은 대표 관리자만(나가기 제외), 기획 · 개발 직무의 마지막 관리자는 빠질 수 없음
 */
@Service
@RequiredArgsConstructor
public class MemberService {

    private static final String ADMIN_CHANGED = "ADMIN_CHANGED";
    private static final String OWNER_TRANSFERRED = "OWNER_TRANSFERRED";

    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final MemberAssignmentRepository memberAssignmentRepository;
    private final NotificationRepository notificationRepository;
    private final TeamPermission teamPermission;

    /**
     * 대표 → 관리자 → 그 외 순, 같은 역할은 먼저 들어온 순.
     * 대표 관리자가 부르면 줄마다 할 수 있는 동작과 막힌 이유를 함께 줌
     */
    @Transactional(readOnly = true)
    public List<MemberResponse> list(Long userId, Long teamId) {
        TeamMembership me = teamPermission.requireMember(userId, teamId);
        List<TeamMember> members = activeMembers(teamId);
        Map<Long, String> names = userRepository.findAllById(members.stream().map(TeamMember::getUserId).toList())
                .stream().collect(Collectors.toMap(User::getId, User::getName));
        List<Admin> admins = members.stream().map(MemberService::toAdmin).toList();

        return members.stream()
                .sorted(Comparator.comparing(TeamMember::role)
                        .thenComparing(TeamMember::getJoinedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(member -> {
                    boolean lastJobAdmin = !member.isOwner()
                            && JobAdminRule.leavesJobWithoutAdmin(admins, Admin.removed(member.getId()));
                    return new MemberResponse(member.getId(), member.getUserId(), names.get(member.getUserId()),
                            member.role(), sortedJobs(member), member.fieldList(),
                            me.isOwner() ? actions(member, lastJobAdmin) : null,
                            me.isOwner() && lastJobAdmin ? MemberBlockedReason.LAST_JOB_ADMIN : null);
                })
                .toList();
    }

    /**
     * 보낸 칸만 바꿈. 직무가 바뀌면 그 멤버의 메뉴도 바뀜
     */
    @Transactional
    public MemberUpdateResponse update(Long userId, Long teamId, Long memberId, MemberUpdateRequest request) {
        List<TeamMember> members = lockForOwner(userId, teamId);
        TeamMember target = findActive(members, memberId);
        if (request.jobs() != null) {
            Set<Job> jobs = request.jobs().isEmpty() ? EnumSet.noneOf(Job.class) : EnumSet.copyOf(request.jobs());
            requireAdminsRemain(members, new Admin(target.getId(), target.isAdmin(), jobs));
            target.changeJobs(jobs);
        }
        if (request.fields() != null) {
            target.changeFields(request.fields());
        }
        return new MemberUpdateResponse(target.getId(), sortedJobs(target), target.fieldList());
    }

    @Transactional
    public MemberRoleResponse grantAdmin(Long userId, Long teamId, Long memberId) {
        TeamMember target = findActive(lockForOwner(userId, teamId), memberId);
        if (!target.isAdmin()) {
            target.grantAdmin();
            notifyRole(target, teamId);
        }
        return new MemberRoleResponse(target.getId(), target.role());
    }

    @Transactional
    public MemberRoleResponse revokeAdmin(Long userId, Long teamId, Long memberId) {
        List<TeamMember> members = lockForOwner(userId, teamId);
        TeamMember target = findActive(members, memberId);
        if (target.isOwner()) {
            throw new BusinessException(ErrorCode.TEAM_409_CANNOT_REVOKE_OWNER);
        }
        if (target.isAdmin()) {
            requireAdminsRemain(members, new Admin(target.getId(), false, target.getJobs()));
            target.revokeAdmin();
            notifyRole(target, teamId);
        }
        return new MemberRoleResponse(target.getId(), target.role());
    }

    /**
     * 대표를 다른 관리자에게 넘기고 나는 일반 관리자로 남음
     */
    @Transactional
    public OwnerTransferResponse transferOwner(Long userId, Long teamId, Long memberId) {
        List<TeamMember> members = lockForOwner(userId, teamId);
        TeamMember me = members.stream().filter(member -> member.isOwner() && member.getUserId().equals(userId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "대표 관리자만 할 수 있습니다."));
        TeamMember target = findActive(members, memberId);
        if (target.getId().equals(me.getId())) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "이미 대표 관리자입니다.");
        }
        if (!target.isAdmin()) {
            throw new BusinessException(ErrorCode.TEAM_409_TARGET_NOT_ADMIN);
        }
        // 팀당 대표 1명(uq_team_members_owner)이라 내려오는 쪽을 먼저 DB에 씀 (반영 순서는 조회 순서를 따라 바뀜)
        me.stepDownOwner();
        teamMemberRepository.flush();
        target.becomeOwner();
        notificationRepository.save(target.getUserId(), teamId, OWNER_TRANSFERRED,
                Map.of("fromUserId", me.getUserId()));
        return new OwnerTransferResponse(target.getId(), me.role());
    }

    @Transactional
    public MemberRemoveResponse remove(Long userId, Long teamId, Long memberId) {
        List<TeamMember> members = lockForOwner(userId, teamId);
        return leave(teamId, members, findActive(members, memberId));
    }

    @Transactional
    public void leave(Long userId, Long teamId) {
        teamPermission.requireMember(userId, teamId);
        teamRepository.findByIdForUpdate(teamId);
        List<TeamMember> members = activeMembers(teamId);
        TeamMember me = members.stream().filter(member -> member.getUserId().equals(userId)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
        leave(teamId, members, me);
    }

    // 내보내기 · 나가기 공통: 대표는 위임 전에 못 빠지고, 마지막 관리자도 못 빠짐. 맡던 일은 담당자를 비움
    private MemberRemoveResponse leave(Long teamId, List<TeamMember> members, TeamMember target) {
        if (target.isOwner()) {
            throw new BusinessException(ErrorCode.TEAM_409_OWNER_MUST_TRANSFER);
        }
        requireAdminsRemain(members, Admin.removed(target.getId()));
        target.remove();
        int issues = memberAssignmentRepository.unassignOpenIssues(teamId, target.getUserId());
        int tasks = memberAssignmentRepository.unassignOpenTasks(teamId, target.getUserId());
        return new MemberRemoveResponse(target.getId(), issues, tasks);
    }

    // 팀을 잠그고 활동 중인 멤버를 읽음 (규칙 확인과 변경 사이에 다른 변경이 끼지 않게).
    // 잠금을 기다리는 사이 대표가 바뀔 수 있어 잠근 뒤에 대표인지 다시 확인 (앞의 확인은 팀 밖 사람이 잠그지 못하게)
    private List<TeamMember> lockForOwner(Long userId, Long teamId) {
        teamPermission.requireOwner(userId, teamId);
        teamRepository.findByIdForUpdate(teamId);
        teamPermission.requireOwner(userId, teamId);
        return activeMembers(teamId);
    }

    private List<TeamMember> activeMembers(Long teamId) {
        return teamMemberRepository.findByTeamIdAndStatus(teamId, TeamMemberStatus.ACTIVE);
    }

    private static TeamMember findActive(List<TeamMember> members, Long memberId) {
        return members.stream().filter(member -> member.getId().equals(memberId)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_404_MEMBER_NOT_FOUND));
    }

    private static void requireAdminsRemain(List<TeamMember> members, Admin after) {
        if (JobAdminRule.leavesJobWithoutAdmin(members.stream().map(MemberService::toAdmin).toList(), after)) {
            throw new BusinessException(ErrorCode.TEAM_409_LAST_JOB_ADMIN);
        }
    }

    private void notifyRole(TeamMember target, Long teamId) {
        notificationRepository.save(target.getUserId(), teamId, ADMIN_CHANGED, Map.of("role", target.role().name()));
    }

    private static List<MemberAction> actions(TeamMember member, boolean lastJobAdmin) {
        List<MemberAction> actions = new ArrayList<>(List.of(MemberAction.EDIT_JOBS));
        if (member.role() == TeamRole.PROPOSER) {
            actions.add(MemberAction.GRANT_ADMIN);
        }
        if (member.role() == TeamRole.ADMIN) {
            if (!lastJobAdmin) {
                actions.add(MemberAction.REVOKE_ADMIN);
            }
            actions.add(MemberAction.TRANSFER_OWNER);
        }
        if (!member.isOwner() && !lastJobAdmin) {
            actions.add(MemberAction.REMOVE);
        }
        return actions;
    }

    private static Admin toAdmin(TeamMember member) {
        return new Admin(member.getId(), member.isAdmin(), member.getJobs());
    }

    private static List<Job> sortedJobs(TeamMember member) {
        return member.getJobs().stream().sorted().toList();
    }
}
