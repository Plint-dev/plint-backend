package com.plint.infra.storage;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.global.security.jwt.JwtProperties;

/**
 * 로컬 저장소 파일의 임시 링크 서명 · 확인 (HMAC-SHA256, 서버 비밀 키). 키 · 만료 시각이 바뀌면 서명이 맞지 않음
 */
@Component
public class LocalFileUrlSigner {

    static final String PATH = "/api/v1/files";
    private static final String ALGORITHM = "HmacSHA256";

    private final byte[] secret;
    private final String baseUrl;
    private final Clock clock;

    @Autowired
    public LocalFileUrlSigner(JwtProperties jwtProperties,
                              @Value("${storage.public-base-url:http://localhost:8080}") String baseUrl) {
        this(jwtProperties, baseUrl, Clock.systemUTC());
    }

    LocalFileUrlSigner(JwtProperties jwtProperties, String baseUrl, Clock clock) {
        this.secret = ("file-url:" + jwtProperties.secret()).getBytes(StandardCharsets.UTF_8);
        this.baseUrl = baseUrl;
        this.clock = clock;
    }

    public String sign(String key, Duration validity) {
        long expires = clock.instant().plus(validity).getEpochSecond();
        return UriComponentsBuilder.fromUriString(baseUrl).path(PATH)
                .queryParam("key", key)
                .queryParam("expires", expires)
                .queryParam("signature", signature(key, expires))
                .encode()
                .toUriString();
    }

    /**
     * 서명이 맞고 아직 만료 전이면 true
     */
    public boolean verify(String key, long expires, String signature) {
        if (key == null || signature == null || clock.instant().getEpochSecond() > expires) {
            return false;
        }
        return MessageDigest.isEqual(signature(key, expires).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    private String signature(String key, long expires) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            byte[] digest = mac.doFinal((key + "\n" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("파일 링크 서명 실패", e);
        }
    }
}
