package com.plint.domain.team.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.team.entity.Team;

public interface TeamRepository extends JpaRepository<Team, Long> {
}
