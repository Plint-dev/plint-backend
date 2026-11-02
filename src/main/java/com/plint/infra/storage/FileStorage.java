package com.plint.infra.storage;

import java.time.Duration;

/**
 * 업로드 파일 저장소. 지금은 서버 폴더(LocalFileStorage), S3가 준비되면 구현만 바꿈
 */
public interface FileStorage {

    /**
     * @param key 저장 위치 (예: projects/7/versions/101.pdf)
     */
    void save(String key, byte[] content);

    byte[] load(String key);

    /**
     * 로그인 없이 잠깐 열 수 있는 링크 (S3의 서명 URL과 같은 역할)
     */
    String temporaryUrl(String key, Duration validity);
}
