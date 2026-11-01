package com.plint.domain.document.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 기획서 버전 (v1, v1.1, v2 …). 원문은 편집기 JSON(content)으로 저장
 */
@Getter
@Entity
@Table(name = "document_versions")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentVersion extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "document_version_id")
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(nullable = false)
    private int major;

    @Column(nullable = false)
    private int minor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentSource source;

    private String fileKey;

    private String fileName;

    @JdbcTypeCode(SqlTypes.JSON)
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentVersionStatus status;

    @Column(nullable = false)
    private Long createdBy;

    public static DocumentVersion first(Long projectId, DocumentSource source, String fileName, String content,
                                        Long createdBy) {
        DocumentVersion version = new DocumentVersion();
        version.projectId = projectId;
        version.major = 1;
        version.minor = 0;
        version.source = source;
        version.fileName = fileName;
        version.content = content;
        // 표 · 2단 추출 확인 항목은 #20에서 만들고, 그 전까지는 바로 분석할 수 있는 상태
        version.status = DocumentVersionStatus.EXTRACTED;
        version.createdBy = createdBy;
        return version;
    }

    public void startAnalyzing() {
        this.status = DocumentVersionStatus.ANALYZING;
    }

    public void finishAnalyzing() {
        this.status = DocumentVersionStatus.READY;
    }

    public void failAnalyzing() {
        this.status = DocumentVersionStatus.FAILED;
    }

    public void attachFile(String fileKey) {
        this.fileKey = fileKey;
    }

    /**
     * v1, v2.1 (작은 버전이 0이면 생략)
     */
    public String label() {
        return minor == 0 ? "v" + major : "v" + major + "." + minor;
    }
}
