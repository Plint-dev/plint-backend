package com.plint.infra.storage;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 로컬 저장소의 임시 링크로 파일 내려받기 (로그인 없이, 서명 · 만료로 확인). S3로 바꾸면 쓰지 않음
 */
@Hidden
@RestController
@RequiredArgsConstructor
public class LocalFileController {

    private final LocalFileUrlSigner urlSigner;
    private final FileStorage fileStorage;

    @GetMapping(LocalFileUrlSigner.PATH)
    public ResponseEntity<byte[]> download(@RequestParam String key, @RequestParam long expires,
                                           @RequestParam String signature) {
        if (!urlSigner.verify(key, expires, signature)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "링크가 만료됐거나 올바르지 않습니다.");
        }
        byte[] content;
        try {
            content = fileStorage.load(key);
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.COMMON_404_NOT_FOUND, "파일을 찾을 수 없습니다.");
        }
        return ResponseEntity.ok()
                .contentType(contentType(key))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().build().toString())
                .cacheControl(CacheControl.noStore())
                .body(content);
    }

    // 저장 위치의 확장자로 (기획서 PDF · 프로필 이미지)
    private static MediaType contentType(String key) {
        String lower = key.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".png")) {
            return MediaType.IMAGE_PNG;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return MediaType.IMAGE_JPEG;
        }
        if (lower.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.APPLICATION_PDF;
    }
}
