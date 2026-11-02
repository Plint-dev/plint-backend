package com.plint.domain.document.service;

/**
 * 원본 PDF 저장 위치
 */
final class DocumentFiles {

    private DocumentFiles() {
    }

    static String key(Long projectId, Long versionId) {
        return "projects/%d/versions/%d.pdf".formatted(projectId, versionId);
    }
}
