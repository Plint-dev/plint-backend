package com.plint.infra.appstore;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 애플 앱스토어 공개 정보 (키 없이). 앱 이름 검색(iTunes Search API)과 한국 스토어 최신 리뷰(공개 리뷰 피드).
 * 리뷰 피드는 애플이 문서로 보장하는 API가 아니라 형식이 바뀔 수 있음. 한 번에 최근 약 500개(50개씩 10쪽)까지
 */
@Slf4j
@Component
public class AppStoreClient {

    static final int MAX_PAGES = 10;
    private static final String COUNTRY = "kr";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public AppStoreClient(@Value("${appstore.base-url:https://itunes.apple.com}") String baseUrl,
                          ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.objectMapper = objectMapper;
    }

    public record App(String appStoreId, String name, String developer, String iconUrl) {
    }

    /**
     * @param externalId 리뷰 ID (같은 리뷰를 두 번 저장하지 않는 데 씀)
     */
    public record Review(String externalId, String content, OffsetDateTime writtenAt) {
    }

    public static class AppStoreException extends RuntimeException {
        public AppStoreException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * 한국 스토어에서 앱 이름으로 검색 (최대 10개)
     */
    public List<App> search(String term) {
        JsonNode json = get(uriBuilder -> uriBuilder.path("/search")
                .queryParam("term", term)
                .queryParam("country", COUNTRY)
                .queryParam("entity", "software")
                .queryParam("limit", 10)
                .build());
        List<App> apps = new ArrayList<>();
        for (JsonNode item : json.path("results")) {
            String id = item.path("trackId").asString("");
            if (!id.isEmpty()) {
                apps.add(new App(id, item.path("trackName").asString(""), item.path("artistName").asString(""),
                        item.path("artworkUrl100").asString(null)));
            }
        }
        return apps;
    }

    /**
     * 최신 리뷰부터, after보다 나중에 쓴 리뷰만 (after가 null이면 받을 수 있는 만큼)
     */
    public List<Review> reviewsAfter(String appStoreId, OffsetDateTime after) {
        List<Review> reviews = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            String path = "/%s/rss/customerreviews/page=%d/id=%s/sortby=mostrecent/json".formatted(COUNTRY, page, appStoreId);
            JsonNode entries = get(uriBuilder -> uriBuilder.path(path).build()).path("feed").path("entry");
            // 리뷰가 하나면 배열이 아니라 객체로 옴
            List<JsonNode> items = new ArrayList<>();
            if (entries.isArray()) {
                entries.forEach(items::add);
            } else if (entries.isObject()) {
                items.add(entries);
            }
            if (items.isEmpty()) {
                break;
            }
            boolean reachedOld = false;
            for (JsonNode entry : items) {
                Review review = review(entry);
                if (review == null) {
                    continue; // 첫 항목이 앱 정보인 옛 형식 등
                }
                if (after != null && !review.writtenAt().isAfter(after)) {
                    reachedOld = true;
                    break;
                }
                reviews.add(review);
            }
            if (reachedOld) {
                break;
            }
        }
        return reviews;
    }

    private static Review review(JsonNode entry) {
        String id = entry.path("id").path("label").asString("");
        String content = entry.path("content").path("label").asString("").strip();
        String updated = entry.path("updated").path("label").asString("");
        if (id.isEmpty() || content.isEmpty() || updated.isEmpty() || entry.path("im:rating").isMissingNode()) {
            return null;
        }
        String title = entry.path("title").path("label").asString("").strip();
        try {
            return new Review(id, title.isEmpty() ? content : title + "\n" + content, OffsetDateTime.parse(updated));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private JsonNode get(Function<UriBuilder, URI> uri) {
        try {
            String body = restClient.get().uri(uri).retrieve().body(String.class);
            return body == null || body.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(body);
        } catch (RestClientException | IllegalArgumentException e) {
            throw new AppStoreException("앱스토어 호출 실패: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new AppStoreException("앱스토어 답을 읽지 못함: " + e.getMessage(), e);
        }
    }
}
