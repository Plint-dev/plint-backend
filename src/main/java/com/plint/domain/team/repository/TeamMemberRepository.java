package com.plint.domain.team.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;

public interface TeamMemberRepository extends JpaRepository<TeamMember, Long> {

    long countByTeamIdAndStatus(Long teamId, TeamMemberStatus status);
}
