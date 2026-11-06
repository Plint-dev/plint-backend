package com.plint.infra.oauth;

import java.time.Duration;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 찾기 프로필의 GitHub 계정 확인 (read:user). 받은 토큰은 아이디 · 주소를 읽는 데만 쓰고 저장하지 않음
 */
@Slf4j
@Component
@EnableConfigurationProperties(GithubOAuthProperties.class)
public class GithubOAuthClient {

    private static final String AUTHORIZE_URL = "https://github.com/login/oauth/authorize";
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private static final String USER_URL = "https://api.github.com/user";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final GithubOAuthProperties properties;
    private final RestClient restClient;

    public GithubOAuthClient(GithubOAuthProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    public record GithubUser(String login, String htmlUrl) {
    }

    public boolean configured() {
        return properties.configured();
    }

    public String authorizeUrl(String state) {
        return UriComponentsBuilder.fromUriString(AUTHORIZE_URL)
                .queryParam("client_id", properties.clientId())
                .queryParam("redirect_uri", properties.redirectUri())
                .queryParam("scope", "read:user")
                .queryParam("state", state)
                .queryParam("allow_signup", "false")
                .encode()
                .build()
                .toUriString();
    }

    public GithubUser fetchUser(String code) {
        try {
            TokenResponse token = restClient.post()
                    .uri(TOKEN_URL)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(tokenForm(code))
                    .retrieve()
                    .body(TokenResponse.class);
            if (token == null || token.accessToken() == null) {
                throw new BusinessException(ErrorCode.MATCH_401_GITHUB_FAILED);
            }
            UserResponse user = restClient.get()
                    .uri(USER_URL)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.accessToken())
                    .retrieve()
                    .body(UserResponse.class);
            if (user == null || user.login() == null) {
                throw new BusinessException(ErrorCode.MATCH_401_GITHUB_FAILED);
            }
            return new GithubUser(user.login(), user.htmlUrl() == null ? "https://github.com/" + user.login()
                    : user.htmlUrl());
        } catch (RestClientException e) {
            log.warn("GitHub 계정 확인 실패: {}", e.getMessage());
            throw new BusinessException(ErrorCode.MATCH_401_GITHUB_FAILED);
        }
    }

    private MultiValueMap<String, String> tokenForm(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("code", code);
        form.add("redirect_uri", properties.redirectUri());
        return form;
    }

    private record TokenResponse(@JsonProperty("access_token") String accessToken) {
    }

    private record UserResponse(String login, @JsonProperty("html_url") String htmlUrl) {
    }
}
