package com.plint.domain.document.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.plint.domain.document.entity.DocumentVersion;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersion, Long> {

    // 같은 버전에 분석 시작이 동시에 들어와도 작업이 하나만 생기게
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM DocumentVersion v WHERE v.id = :id")
    Optional<DocumentVersion> findByIdForUpdate(@Param("id") Long id);

    Optional<DocumentVersion> findFirstByProjectIdOrderByMajorDescMinorDesc(Long projectId);

    List<DocumentVersion> findAllByProjectIdOrderByMajorDescMinorDesc(Long projectId);

    long countByProjectId(Long projectId);
}
