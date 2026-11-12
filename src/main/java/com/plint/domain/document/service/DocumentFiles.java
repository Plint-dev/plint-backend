package com.plint.domain.document.service;

import java.util.UUID;

/**
 * 원본 PDF 저장 위치. 올릴 때마다 새 위치를 써서, 파일을 바꾸다 DB 반영이 실패해도 앞선 파일이 남게 함
 */
public final class DocumentFiles {

    private DocumentFiles() {
    }

    public static String key(Long projectId, Long versionId) {
        return "projects/%d/versions/%d-%s.pdf".formatted(projectId, versionId, UUID.randomUUID());
    }
}
