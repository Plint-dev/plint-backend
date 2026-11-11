package com.plint.domain.ai.repository;

import java.util.Collection;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;

public interface AiJobRepository extends JpaRepository<AiJob, Long> {

    boolean existsByKindAndTargetIdAndStatusIn(AiJobKind kind, Long targetId, Collection<AiJobStatus> statuses);

    boolean existsByProjectIdAndKindAndStatusIn(Long projectId, AiJobKind kind, Collection<AiJobStatus> statuses);
}
