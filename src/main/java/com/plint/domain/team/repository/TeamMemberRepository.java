package com.plint.domain.team.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;

public interface TeamMemberRepository extends JpaRepository<TeamMember, Long> {

    long countByTeamIdAndStatus(Long teamId, TeamMemberStatus status);

    Optional<TeamMember> findByTeamIdAndUserId(Long teamId, Long userId);

    Optional<TeamMember> findByTeamIdAndIsOwnerTrue(Long teamId);

    List<TeamMember> findByTeamIdAndStatus(Long teamId, TeamMemberStatus status);
}
