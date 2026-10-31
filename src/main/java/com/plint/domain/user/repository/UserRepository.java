package com.plint.domain.user.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.plint.domain.user.entity.User;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    // 로그인 후 이동할 화면을 정할 때 사용. TeamMember 엔티티가 생기면 팀 쪽 리포지토리로 옮김
    @Query(value = "SELECT status FROM team_members WHERE user_id = :userId AND status <> 'REMOVED'",
            nativeQuery = true)
    List<String> findTeamMemberStatuses(@Param("userId") Long userId);
}
