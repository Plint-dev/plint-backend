package com.plint.domain.matching.service;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import com.plint.domain.matching.dto.GithubAuthorizeResponse;
import com.plint.domain.matching.dto.ApplicantProfileRequest;
import com.plint.domain.matching.dto.ApplicantProfileResponse;
import com.plint.domain.matching.dto.ProfileRequest;
import com.plint.domain.matching.dto.ProfileResponse;
import com.plint.domain.matching.repository.GithubStateRepository;
import com.plint.domain.matching.repository.GithubStateRepository.GithubState;
import com.plint.domain.matching.repository.ProfileRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.oauth.GithubOAuthClient;
import com.plint.infra.oauth.GithubOAuthClient.GithubUser;

/**
 * 팀 찾기 프로필 (MAT-07 ~ 10). GitHub 연결은 계정 확인만 하고 토큰은 저장하지 않음
 */
@Slf4j
@Service
public class ProfileService {

    static final String DEFAULT_REDIRECT = "/find-team/profile";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> ROLES = Set.of("PLANNER", "FRONTEND", "BACKEND", "DESIGN", "QA");
    private static final Set<String> WORK_TYPES = Set.of("ONLINE", "OFFLINE", "BOTH");
    private static final int MAX_SKILLS = 20;
    private static final int SKILL_LIMIT = 50;
    private static final int HOURS_LIMIT = 100;
    private static final int URL_LIMIT = 500;
    private static final int MAX_REDIRECT_LENGTH = 300;
    // 지원용 프로필 최대 개수 · 이름 길이
    static final int MAX_PROFILES = 5;
    private static final int TITLE_LIMIT = 50;
    static final String DEFAULT_TITLE = "기본 프로필";

    private final ProfileRepository profileRepository;
    private final GithubStateRepository githubStateRepository;
    private final GithubOAuthClient githubOAuthClient;
    private final String frontendUrl;

    public ProfileService(ProfileRepository profileRepository, GithubStateRepository githubStateRepository,
                          GithubOAuthClient githubOAuthClient, @Value("${frontend.url}") String frontendUrl) {
        this.profileRepository = profileRepository;
        this.githubStateRepository = githubStateRepository;
        this.githubOAuthClient = githubOAuthClient;
        this.frontendUrl = frontendUrl;
    }

    @Transactional(readOnly = true)
    public ProfileResponse get(Long userId) {
        return profileRepository.find(userId).orElseThrow(() -> new BusinessException(ErrorCode.AUTH_404_USER_NOT_FOUND));
    }

    /**
     * 기본 프로필을 통째로 바꿈 (없으면 기본 프로필로 만듦)
     */
    @Transactional
    public void save(Long userId, ProfileRequest request) {
        ProfileRequest profile = normalize(request);
        profileRepository.find(userId)
                .filter(ProfileResponse::exists)
                .ifPresentOrElse(found -> profileRepository.update(defaultProfileId(userId), null, profile),
                        () -> profileRepository.insert(userId, DEFAULT_TITLE, profile, true));
    }

    // ---- MAT-21 ~ 25 지원용 프로필 여러 개

    @Transactional(readOnly = true)
    public List<ApplicantProfileResponse> list(Long userId) {
        return profileRepository.list(userId);
    }

    /**
     * 첫 프로필이면 기본 프로필
     */
    @Transactional
    public ApplicantProfileResponse create(Long userId, ApplicantProfileRequest request) {
        String title = title(request);
        ProfileRequest profile = normalize(request.fields());
        int count = profileRepository.count(userId);
        if (count >= MAX_PROFILES) {
            throw new BusinessException(ErrorCode.MATCH_409_PROFILE_LIMIT);
        }
        Long profileId = profileRepository.insert(userId, title, profile, count == 0);
        return owned(userId, profileId);
    }

    @Transactional
    public ApplicantProfileResponse update(Long userId, Long profileId, ApplicantProfileRequest request) {
        owned(userId, profileId);
        profileRepository.update(profileId, title(request), normalize(request.fields()));
        return owned(userId, profileId);
    }

    /**
     * 기본 프로필을 지우면 가장 최근에 고친 프로필이 기본이 됨
     */
    @Transactional
    public void delete(Long userId, Long profileId) {
        ApplicantProfileResponse profile = owned(userId, profileId);
        profileRepository.delete(profileId);
        if (profile.isDefault()) {
            profileRepository.latest(userId).ifPresent(next -> profileRepository.makeDefault(userId, next));
        }
    }

    @Transactional
    public ApplicantProfileResponse makeDefault(Long userId, Long profileId) {
        owned(userId, profileId);
        profileRepository.makeDefault(userId, profileId);
        return owned(userId, profileId);
    }

    private ApplicantProfileResponse owned(Long userId, Long profileId) {
        return profileRepository.findOwned(userId, profileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_404_PROFILE_NOT_FOUND));
    }

    private Long defaultProfileId(Long userId) {
        return profileRepository.list(userId).stream()
                .filter(ApplicantProfileResponse::isDefault)
                .map(ApplicantProfileResponse::profileId)
                .findFirst()
                .orElseThrow();
    }

    private static String title(ApplicantProfileRequest request) {
        String title = request == null ? null : blankToNull(request.title());
        if (title == null) {
            throw invalid("프로필 이름을 입력해 주세요.");
        }
        if (title.length() > TITLE_LIMIT) {
            throw invalid("프로필 이름은 %d자까지 쓸 수 있습니다.".formatted(TITLE_LIMIT));
        }
        return title;
    }

    private ProfileRequest normalize(ProfileRequest request) {
        if (request == null || request.roles() == null || request.roles().isEmpty()) {
            throw invalid("역할을 하나 이상 골라 주세요.");
        }
        LinkedHashSet<String> roles = new LinkedHashSet<>();
        for (String role : request.roles()) {
            if (role == null || !ROLES.contains(role)) {
                throw invalid("역할 값이 올바르지 않습니다: " + role);
            }
            roles.add(role);
        }
        LinkedHashSet<String> skills = new LinkedHashSet<>();
        for (String skill : request.skills() == null ? List.<String>of() : request.skills()) {
            String trimmed = blankToNull(skill);
            if (trimmed == null) {
                continue;
            }
            if (trimmed.length() > SKILL_LIMIT) {
                throw invalid("기술 이름은 %d자까지 쓸 수 있습니다.".formatted(SKILL_LIMIT));
            }
            skills.add(trimmed);
        }
        if (skills.size() > MAX_SKILLS) {
            throw invalid("기술은 %d개까지 넣을 수 있습니다.".formatted(MAX_SKILLS));
        }
        String hours = blankToNull(request.availableHours());
        if (hours != null && hours.length() > HOURS_LIMIT) {
            throw invalid("가능 시간은 %d자까지 쓸 수 있습니다.".formatted(HOURS_LIMIT));
        }
        String workType = blankToNull(request.workType());
        if (workType != null && !WORK_TYPES.contains(workType)) {
            throw invalid("진행 방식 값이 올바르지 않습니다: " + workType);
        }
        return new ProfileRequest(List.copyOf(roles), List.copyOf(skills), hours, workType,
                url(request.portfolioUrl(), "포트폴리오"), url(request.githubUrl(), "GitHub"));
    }

    // ---- MAT-09 · 10 GitHub 연결

    public GithubAuthorizeResponse authorizeGithub(Long userId, String redirect) {
        if (!get(userId).exists()) {
            throw new BusinessException(ErrorCode.MATCH_400_PROFILE_REQUIRED);
        }
        if (!githubOAuthClient.configured()) {
            log.error("GitHub OAuth App 설정(GITHUB_CLIENT_ID · SECRET · REDIRECT_URI)이 비어 있음");
            throw new BusinessException(ErrorCode.COMMON_500_INTERNAL_ERROR, "GitHub 연결을 지금 쓸 수 없습니다.");
        }
        String state = randomToken();
        githubStateRepository.save(state, new GithubState(userId, safeRedirect(redirect)));
        return new GithubAuthorizeResponse(githubOAuthClient.authorizeUrl(state));
    }

    /**
     * 성공하면 프론트엔드 경로?github=connected, 실패하면 ?error=코드로 보낼 주소
     */
    @Transactional
    public String githubCallback(String code, String state, String error) {
        GithubState saved = state == null ? null : githubStateRepository.consume(state);
        if (saved == null) {
            return redirectUrl(DEFAULT_REDIRECT, "error", ErrorCode.AUTH_400_INVALID_STATE.getCode());
        }
        if (error != null || code == null || code.isBlank()) {
            return redirectUrl(saved.redirect(), "error", ErrorCode.MATCH_401_GITHUB_FAILED.getCode());
        }
        try {
            GithubUser user = githubOAuthClient.fetchUser(code);
            profileRepository.connectGithub(saved.userId(), user.login(), user.htmlUrl());
            return redirectUrl(saved.redirect(), "github", "connected");
        } catch (BusinessException e) {
            return redirectUrl(saved.redirect(), "error", e.getErrorCode().getCode());
        }
    }

    private String redirectUrl(String path, String key, String value) {
        return UriComponentsBuilder.fromUriString(frontendUrl + path).queryParam(key, value).build().toUriString();
    }

    // 다른 사이트로 보내지 못하게 프론트엔드 안의 경로("/..."로 시작)만 받음
    static String safeRedirect(String redirect) {
        if (redirect == null || redirect.isBlank() || redirect.length() > MAX_REDIRECT_LENGTH
                || !redirect.startsWith("/") || redirect.startsWith("//")
                || redirect.contains("\\") || redirect.chars().anyMatch(Character::isISOControl)) {
            return DEFAULT_REDIRECT;
        }
        return redirect;
    }

    private static String url(String value, String name) {
        String url = blankToNull(value);
        if (url == null) {
            return null;
        }
        if (url.length() > URL_LIMIT) {
            throw invalid("%s 링크는 %d자까지 쓸 수 있습니다.".formatted(name, URL_LIMIT));
        }
        try {
            String scheme = URI.create(url).getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                throw invalid("%s 링크는 http 또는 https 주소로 입력해 주세요.".formatted(name));
            }
        } catch (IllegalArgumentException e) {
            throw invalid("%s 링크 주소가 올바르지 않습니다.".formatted(name));
        }
        return url;
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
