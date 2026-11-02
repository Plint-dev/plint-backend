package com.plint.infra.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 서버 폴더에 파일 저장 (S3 준비 전 임시)
 */
@Component
public class LocalFileStorage implements FileStorage {

    private final Path root;
    private final LocalFileUrlSigner urlSigner;

    public LocalFileStorage(@Value("${storage.local-dir}") String localDir, LocalFileUrlSigner urlSigner) {
        this.root = Path.of(localDir).toAbsolutePath().normalize();
        this.urlSigner = urlSigner;
    }

    /**
     * 서명한 다운로드 링크 (LocalFileController가 확인 후 내려줌)
     */
    @Override
    public String temporaryUrl(String key, Duration validity) {
        resolve(key);
        return urlSigner.sign(key, validity);
    }

    @Override
    public void save(String key, byte[] content) {
        Path path = resolve(key);
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, content);
        } catch (IOException e) {
            throw new UncheckedIOException("파일 저장 실패: " + key, e);
        }
    }

    @Override
    public byte[] load(String key) {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("파일 읽기 실패: " + key, e);
        }
    }

    // 키에 ../ 등이 섞여 저장 폴더 밖으로 나가지 못하게
    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("잘못된 파일 키: " + key);
        }
        return path;
    }
}
