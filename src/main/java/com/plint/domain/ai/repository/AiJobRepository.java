package com.plint.domain.ai.repository;

import java.util.Collection;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;

public interface AiJobRepository extends JpaRepository<AiJob, Long> {

    boolean existsByKindAndTargetIdAndStatusIn(AiJobKind kind, Long targetId, Collection<AiJobStatus> statuses);

    boolean existsByProjectIdAndKindAndStatusIn(Long projectId, AiJobKind kind, Collection<AiJobStatus> statuses);

    /**
     * 버전의 가장 최근 분석 작업 (DOC_ANALYZE · VERSION_MATCH · REVERIFY). 원문 검토가 진행률 · 실패를 보여 줄 때 씀
     */
    java.util.Optional<AiJob> findFirstByTargetIdAndKindInOrderByIdDesc(Long targetId, Collection<AiJobKind> kinds);
}
