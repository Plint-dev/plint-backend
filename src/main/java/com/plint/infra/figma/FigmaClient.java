package com.plint.infra.figma;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 피그마 oEmbed (키 없이). 링크 하나로 파일 이름 · 미리보기 이미지를 받음.
 * "링크가 있는 누구나 보기"로 공유하지 않은 파일 · 없는 파일은 404라 빈 값으로 돌려줌
 */
@Slf4j
@Component
public class FigmaClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int FILE_NAME_LIMIT = 300;
    // 미리보기 주소에 만료 시각이 없을 때 다시 받을 때까지 쓰는 시간 (oEmbed cache_age 기본값과 같음)
    private static final Duration DEFAULT_CACHE = Duration.ofHours(1);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public FigmaClient(@Value("${figma.base-url:https://www.figma.com}") String baseUrl, ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);
        // 링크 안의 & · = 까지 인코딩해야 피그마가 링크 전체를 받음 (기본 방식은 링크가 &에서 잘림)
        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(baseUrl);
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.VALUES_ONLY);
        this.restClient = RestClient.builder().uriBuilderFactory(uriFactory).requestFactory(requestFactory).build();
        this.objectMapper = objectMapper;
    }

    /**
     * @param fileName           피그마 파일 이름
     * @param thumbnailUrl       미리보기 이미지 주소 (피그마 서명이 붙어 있어 만료됨)
     * @param thumbnailExpiresAt 미리보기 주소가 만료되는 시각
     */
    public record Preview(String fileName, String thumbnailUrl, Instant thumbnailExpiresAt) {
    }

    /**
     * 못 받으면(비공개 · 없는 파일 · 피그마 장애) 빈 값. 링크 추가는 미리보기 없이도 되므로 예외를 던지지 않음
     */
    public Optional<Preview> preview(String url) {
        try {
            String body = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/oembed").queryParam("url", "{url}").build(url))
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                return Optional.empty();
            }
            JsonNode json = objectMapper.readTree(body);
            String title = json.path("title").asString("").strip();
            if (title.length() > FILE_NAME_LIMIT) {
                title = title.substring(0, FILE_NAME_LIMIT);
            }
            String thumbnail = json.path("thumbnail_url").asString("").strip();
            if (title.isEmpty() && thumbnail.isEmpty()) {
                return Optional.empty();
            }
            long cacheAge = json.path("cache_age").asLong(DEFAULT_CACHE.toSeconds());
            return Optional.of(new Preview(title.isEmpty() ? null : title, thumbnail.isEmpty() ? null : thumbnail,
                    thumbnail.isEmpty() ? null : expiresAt(thumbnail, cacheAge)));
        } catch (RuntimeException e) {
            log.info("피그마 미리보기를 받지 못함: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static final Pattern FILE_URL = Pattern.compile("figma\\.com/(design|file|proto|board)/([0-9A-Za-z]+)");
    private static final Pattern TOUCHED_AT = Pattern.compile("\"touched_at\":\"([^\"]+)\"");

    /**
     * 피그마 파일의 마지막 편집 시각. 공개 파일 페이지 안의 touched_at을 읽음 (공식 API가 아니라 못 읽으면 빈 값).
     * 비공개 파일은 페이지가 열리지 않아 빈 값
     */
    public Optional<Instant> editedAt(String url) {
        Matcher file = FILE_URL.matcher(url);
        if (!file.find()) {
            return Optional.empty();
        }
        String type = file.group(1).equals("board") ? "board" : "design";
        try {
            String html = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/{type}/{key}").build(type, file.group(2)))
                    .header("User-Agent", "Mozilla/5.0 (compatible; Plint)")
                    .retrieve()
                    .body(String.class);
            return touchedAt(html);
        } catch (RuntimeException e) {
            log.info("피그마 편집 시각을 받지 못함: {}", e.getMessage());
            return Optional.empty();
        }
    }

    static Optional<Instant> touchedAt(String html) {
        if (html == null) {
            return Optional.empty();
        }
        Matcher matcher = TOUCHED_AT.matcher(html);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(matcher.group(1)));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    // 미리보기 주소의 expiration(초)을 쓰고, 없으면 cache_age만큼
    static Instant expiresAt(String thumbnailUrl, long cacheAgeSeconds) {
        try {
            String expiration = UriComponentsBuilder.fromUriString(thumbnailUrl).build()
                    .getQueryParams().getFirst("expiration");
            if (expiration != null) {
                return Instant.ofEpochSecond(Long.parseLong(expiration));
            }
        } catch (IllegalArgumentException e) {
            // 형식이 다르면 cache_age 기준
        }
        return Instant.now().plusSeconds(Math.max(cacheAgeSeconds, 60));
    }
}
