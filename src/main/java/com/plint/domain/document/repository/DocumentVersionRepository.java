package com.plint.domain.document.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.document.entity.DocumentVersion;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersion, Long> {
}
