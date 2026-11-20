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

    // 같은 버전 원문을 고칠 때마다 +1. 원문 위치를 보내는 요청(요구사항 직접 추가)이 같은 원문을 보고 있는지 확인용
    @Column(nullable = false)
    private int contentRevision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentVersionStatus status;

    @Column(nullable = false)
    private Long createdBy;

    public static DocumentVersion first(Long projectId, DocumentSource source, String fileName, String content,
                                        int extractionChecks, Long createdBy) {
        DocumentVersion version = new DocumentVersion();
        version.projectId = projectId;
        version.major = 1;
        version.minor = 0;
        version.source = source;
        version.fileName = fileName;
        version.content = content;
        version.status = extractionStatus(extractionChecks);
        version.createdBy = createdBy;
        return version;
    }

    /**
     * 승인된 수정안을 반영한 작은 버전 (v2 → v2.1). 분석을 거치지 않고 바로 READY.
     * 원본 파일과 글이 달라지므로 파일은 잇지 않음
     */
    public static DocumentVersion nextMinor(DocumentVersion base, DocumentSource source, String content,
                                            Long createdBy) {
        DocumentVersion version = new DocumentVersion();
        version.projectId = base.projectId;
        version.major = base.major;
        version.minor = base.minor + 1;
        version.source = source;
        version.content = content;
        version.status = DocumentVersionStatus.READY;
        version.createdBy = createdBy;
        return version;
    }

    /**
     * 같은 날 다음 결정을 오늘의 작은 버전에 이어서 반영 (번호 그대로). 재사용 조건은 SameDayMinorVersion
     */
    public void reviseContent(String content) {
        this.content = content;
        this.contentRevision++;
    }

    /**
     * 서비스 밖에서 고친 기획서를 새 파일로 올린 큰 버전 (v2.1 → v3). 추출 확인부터 다시
     */
    public static DocumentVersion nextMajor(DocumentVersion base, DocumentSource source, String fileName,
                                            String content, int extractionChecks, Long createdBy) {
        DocumentVersion version = new DocumentVersion();
        version.projectId = base.projectId;
        version.major = base.major + 1;
        version.minor = 0;
        version.source = source;
        version.fileName = fileName;
        version.content = content;
        version.status = extractionStatus(extractionChecks);
        version.createdBy = createdBy;
        return version;
    }

    /**
     * 앞 버전과 짝지은 문장 중 사람이 확인할 것이 남음 (DOC-11~13)
     */
    public void waitForMatchCheck() {
        this.status = DocumentVersionStatus.MATCHING;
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

    /**
     * 분석을 시작하기 전 (글자 추출 · 추출 확인 단계)
     */
    public boolean isDraft() {
        return status == DocumentVersionStatus.EXTRACTED || status == DocumentVersionStatus.CHECKING;
    }

    public void attachFile(String fileKey) {
        this.fileKey = fileKey;
    }

    /**
     * 분석 전에 파일을 바꿔 다시 추출 (DOC-06). 붙여넣은 글로 바꾸면 파일 정보는 지움
     */
    public void replaceExtraction(DocumentSource source, String fileName, String content, int extractionChecks) {
        this.source = source;
        this.fileName = fileName;
        this.fileKey = null;
        this.content = content;
        this.contentRevision++;
        this.status = extractionStatus(extractionChecks);
    }

    /**
     * 분석 전에 원문을 고치거나 확인 항목을 처리 (DOC-05). 남은 항목이 없으면 분석 시작 가능
     */
    public void editContent(String content, int remainingChecks) {
        this.content = content;
        this.contentRevision++;
        this.status = extractionStatus(remainingChecks);
    }

    private static DocumentVersionStatus extractionStatus(int remainingChecks) {
        return remainingChecks > 0 ? DocumentVersionStatus.CHECKING : DocumentVersionStatus.EXTRACTED;
    }

    /**
     * v1, v2.1 (작은 버전이 0이면 생략)
     */
    public String label() {
        return minor == 0 ? "v" + major : "v" + major + "." + minor;
    }
}
