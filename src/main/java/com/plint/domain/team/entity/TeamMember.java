package com.plint.domain.team.entity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.EnumSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamRole;
import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 팀 멤버. 팀 · 회원은 ID로만 참조
 */
@Getter
@Entity
@Table(name = "team_members")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamMember extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "team_member_id")
    private Long id;

    @Column(nullable = false)
    private Long teamId;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private boolean isAdmin;

    @Column(nullable = false)
    private boolean isOwner;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TeamMemberStatus status;

    private LocalDateTime joinedAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> fields = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "team_member_jobs", joinColumns = @JoinColumn(name = "team_member_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "job", nullable = false)
    private Set<Job> jobs = EnumSet.noneOf(Job.class);

    /**
     * 팀을 만든 사람 → 대표 관리자로 바로 합류
     */
    public static TeamMember owner(Long teamId, Long userId, Set<Job> jobs, LocalDateTime joinedAt) {
        TeamMember member = new TeamMember();
        member.teamId = teamId;
        member.userId = userId;
        member.isAdmin = true;
        member.isOwner = true;
        member.status = TeamMemberStatus.ACTIVE;
        member.joinedAt = joinedAt;
        member.jobs.addAll(jobs);
        return member;
    }

    /**
     * 초대를 수락한 사람 → 대표가 승인할 때까지 승인 대기
     */
    public static TeamMember pending(Long teamId, Long userId, Collection<Job> jobs, Collection<Field> fields) {
        TeamMember member = new TeamMember();
        member.teamId = teamId;
        member.userId = userId;
        member.status = TeamMemberStatus.PENDING_APPROVAL;
        member.jobs.addAll(jobs);
        member.fields = fields.stream().map(Enum::name).toList();
        return member;
    }

    /**
     * 내보낸 뒤 다시 초대를 수락한 경우 (팀 · 회원 조합은 한 줄만 둘 수 있어 기존 줄을 다시 씀)
     */
    public void rejoinPending(Collection<Job> jobs, Collection<Field> fields) {
        this.status = TeamMemberStatus.PENDING_APPROVAL;
        this.isAdmin = false;
        this.isOwner = false;
        this.joinedAt = null;
        this.jobs.clear();
        this.jobs.addAll(jobs);
        this.fields = fields.stream().map(Enum::name).toList();
    }

    public void approve(LocalDateTime now) {
        this.status = TeamMemberStatus.ACTIVE;
        this.joinedAt = now;
    }

    /**
     * 내보내기 · 나가기 · 승인 거절. 다시 들어오면 제안자로 시작
     */
    public void remove() {
        this.status = TeamMemberStatus.REMOVED;
        this.isAdmin = false;
        this.isOwner = false;
    }

    public void grantAdmin() {
        this.isAdmin = true;
    }

    public void revokeAdmin() {
        this.isAdmin = false;
    }

    /**
     * 대표를 넘겨받음 (관리자만 받을 수 있음)
     */
    public void becomeOwner() {
        this.isOwner = true;
    }

    /**
     * 대표를 넘기고 일반 관리자로 남음
     */
    public void stepDownOwner() {
        this.isOwner = false;
    }

    public void changeJobs(Collection<Job> jobs) {
        this.jobs.clear();
        this.jobs.addAll(jobs);
    }

    public void changeFields(Collection<Field> fields) {
        this.fields = fields.stream().distinct().map(Enum::name).toList();
    }

    public List<Field> fieldList() {
        return fields == null ? List.of() : fields.stream().map(Field::valueOf).toList();
    }

    public TeamRole role() {
        if (isOwner) {
            return TeamRole.OWNER;
        }
        return isAdmin ? TeamRole.ADMIN : TeamRole.PROPOSER;
    }

    public boolean isJoinedOrPending() {
        return status != TeamMemberStatus.REMOVED;
    }
}
