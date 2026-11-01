package com.plint.domain.team.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.plint.domain.team.entity.Team;

public interface TeamRepository extends JpaRepository<Team, Long> {

    // 멤버 역할 · 직무를 바꿀 때 팀 단위로 잠가 "마지막 관리자" 규칙이 동시 요청에 깨지지 않게
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Team t WHERE t.id = :id")
    Optional<Team> findByIdForUpdate(@Param("id") Long id);
}
