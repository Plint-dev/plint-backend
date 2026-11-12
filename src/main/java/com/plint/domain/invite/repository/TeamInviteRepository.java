package com.plint.domain.invite.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.entity.TeamInviteStatus;

public interface TeamInviteRepository extends JpaRepository<TeamInvite, Long> {

    Optional<TeamInvite> findByToken(String token);

    // 링크만 만든 초대는 팀 도메인 메일 계정 누구나 수락할 수 있어 동시에 두 사람이 수락하지 못하게 잠금
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM TeamInvite i WHERE i.token = :token")
    Optional<TeamInvite> findByTokenForUpdate(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM TeamInvite i WHERE i.id = :id AND i.teamId = :teamId")
    Optional<TeamInvite> findByIdAndTeamIdForUpdate(@Param("id") Long id, @Param("teamId") Long teamId);

    /**
     * 팀 도메인을 비우면 메일 없이 만든 링크 초대는 수락할 수 있는 사람이 없어 취소
     */
    @Modifying
    @Query("""
            UPDATE TeamInvite i SET i.status = com.plint.domain.invite.entity.TeamInviteStatus.CANCELED
            WHERE i.teamId = :teamId AND i.email IS NULL
              AND i.status IN (com.plint.domain.invite.entity.TeamInviteStatus.SENT,
                               com.plint.domain.invite.entity.TeamInviteStatus.EXPIRED)
            """)
    int cancelLinkInvites(@Param("teamId") Long teamId);

    List<TeamInvite> findByTeamIdAndStatusInOrderByCreatedAtDesc(Long teamId, Collection<TeamInviteStatus> statuses);

    /**
     * 아직 수락하지 않은 살아 있는 초대가 있는지
     */
    @Query("""
            SELECT COUNT(i) > 0 FROM TeamInvite i
            WHERE i.teamId = :teamId AND i.email = :email
              AND i.status = com.plint.domain.invite.entity.TeamInviteStatus.SENT AND i.expiresAt > :now
            """)
    boolean existsOpenInvite(@Param("teamId") Long teamId, @Param("email") String email, @Param("now") LocalDateTime now);
}
