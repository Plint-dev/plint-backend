package com.plint.domain.invite.entity;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;
import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 팀 초대. 이메일을 넣으면 그 사람만, 비우면 링크를 연 누구나 수락할 수 있음 (수락하면 수락한 사람 이메일이 채워짐)
 */
@Getter
@Entity
@Table(name = "team_invites")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamInvite extends BaseCreatedTimeEntity {

    public static final Duration VALIDITY = Duration.ofDays(3);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "team_invite_id")
    private Long id;

    @Column(nullable = false)
    private Long teamId;

    private String email;

    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> jobs = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> fields = new ArrayList<>();

    @Column(nullable = false)
    private String token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TeamInviteStatus status;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    public static TeamInvite create(Long teamId, String email, List<Job> jobs, List<Field> fields,
                                    String token, LocalDateTime now) {
        TeamInvite invite = new TeamInvite();
        invite.teamId = teamId;
        invite.email = email;
        invite.jobs = jobs.stream().map(Enum::name).toList();
        invite.fields = fields.stream().map(Enum::name).toList();
        invite.token = token;
        invite.status = TeamInviteStatus.SENT;
        invite.expiresAt = now.plus(VALIDITY);
        return invite;
    }

    /**
     * 만료 처리 배치가 돌기 전이어도 시각이 지났으면 만료로 봄
     */
    public TeamInviteStatus currentStatus(LocalDateTime now) {
        if (status == TeamInviteStatus.SENT && !expiresAt.isAfter(now)) {
            return TeamInviteStatus.EXPIRED;
        }
        return status;
    }

    public List<Job> jobList() {
        return jobs == null ? List.of() : jobs.stream().map(Job::valueOf).toList();
    }

    public List<Field> fieldList() {
        return fields == null ? List.of() : fields.stream().map(Field::valueOf).toList();
    }

    public void accept(String acceptorEmail) {
        this.email = acceptorEmail;
        this.status = TeamInviteStatus.ACCEPTED;
    }

    public void resend(LocalDateTime now) {
        this.status = TeamInviteStatus.SENT;
        this.expiresAt = now.plus(VALIDITY);
    }

    public void approve() {
        this.status = TeamInviteStatus.APPROVED;
    }

    public void reject() {
        this.status = TeamInviteStatus.REJECTED;
    }

    public void cancel() {
        this.status = TeamInviteStatus.CANCELED;
    }
}
