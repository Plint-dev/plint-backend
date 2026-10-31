package com.plint.domain.team.entity;

import java.time.LocalDateTime;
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

import com.plint.global.auth.Job;
import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 팀 멤버. 팀 · 회원은 ID로만 참조. 분야(fields)는 멤버 관리 기능(#14)에서 매핑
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
}
