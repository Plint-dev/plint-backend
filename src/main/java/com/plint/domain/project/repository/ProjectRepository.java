package com.plint.domain.project.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.plint.domain.project.entity.Project;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    /**
     * 같은 프로젝트에 버전 번호가 겹치지 않게 잠금
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Project p WHERE p.id = :id")
    Optional<Project> findByIdForUpdate(@Param("id") Long id);

    /**
     * 같은 팀에 같은 이름(앞뒤 공백 · 대소문자 무시)의 프로젝트가 있는지. 숨긴 프로젝트도 포함, 삭제한 건 제외
     */
    @Query("SELECT COUNT(p) > 0 FROM Project p WHERE p.teamId = :teamId AND LOWER(TRIM(p.name)) = LOWER(:name)")
    boolean existsNameInTeam(@Param("teamId") Long teamId, @Param("name") String name);

    /**
     * 이름 바꾸기용. 자기 자신은 빼고 같은 팀에 같은 이름이 있는지 (기준은 existsNameInTeam과 같음)
     */
    @Query("SELECT COUNT(p) > 0 FROM Project p WHERE p.teamId = :teamId AND p.id <> :projectId "
            + "AND LOWER(TRIM(p.name)) = LOWER(:name)")
    boolean existsOtherNameInTeam(@Param("teamId") Long teamId, @Param("projectId") Long projectId,
                                  @Param("name") String name);
}
