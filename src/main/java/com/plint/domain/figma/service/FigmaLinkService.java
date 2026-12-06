package com.plint.domain.figma.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.figma.dto.FigmaLinkIdResponse;
import com.plint.domain.figma.dto.FigmaLinkListResponse;
import com.plint.domain.figma.dto.FigmaLinkRequest;
import com.plint.domain.figma.dto.FigmaLinkResponse;
import com.plint.domain.figma.dto.FigmaPreviewResponse;
import com.plint.domain.figma.repository.FigmaLinkRepository;
import com.plint.domain.figma.repository.FigmaLinkRepository.Link;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.figma.FigmaClient;
import com.plint.global.util.KstTime;
import com.plint.infra.figma.FigmaClient.Preview;

/**
 * Figma 링크 (FIG-01 ~ 06). 보기 · 추가는 프로젝트 팀 멤버 누구나, 이름 바꾸기 · 삭제는 추가한 사람 또는 팀 관리자.
 * 파일 이름 · 미리보기는 피그마 oEmbed에서 받고, 미리보기 주소가 만료되면 목록 · 보기 때 다시 받음
 */
@Service
@RequiredArgsConstructor
public class FigmaLinkService {

    static final int NAME_LIMIT = 100;
    static final int URL_LIMIT = 2000;
    // 만료 직전 주소를 내주지 않도록 이만큼 남았으면 미리 다시 받음
    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(10);
    // 미리보기를 못 받은 파일은 매번 부르지 않고 이만큼 뒤에 다시 시도
    private static final Duration RETRY_AFTER = Duration.ofHours(1);
    // figma.com/{종류}/{파일 키}/... (file은 예전 디자인 주소)
    private static final Pattern PATH = Pattern.compile("^/(design|file|proto|board)/([0-9A-Za-z]{22,128})(/.*)?$");

    private final FigmaLinkRepository figmaLinkRepository;
    private final TeamPermission teamPermission;
    private final FigmaClient figmaClient;

    public FigmaPreviewResponse preview(Long userId, Long projectId, String url) {
        teamPermission.requireProjectMember(userId, projectId);
        FigmaUrl figmaUrl = parse(url);
        Optional<Preview> preview = figmaClient.preview(figmaUrl.url());
        return new FigmaPreviewResponse(figmaUrl.kind(), preview.map(Preview::fileName).orElse(null),
                preview.map(Preview::thumbnailUrl).orElse(null), preview.isPresent());
    }

    public FigmaLinkListResponse list(Long userId, Long projectId, String kind, String keyword) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        String kindFilter = kindFilter(kind);
        String word = keyword == null || keyword.isBlank() ? null : keyword.strip().toLowerCase(Locale.ROOT);
        List<Link> matched = figmaLinkRepository.findByProject(projectId).stream()
                .filter(link -> word == null || contains(link.name(), word) || contains(link.fileName(), word))
                .toList();
        FigmaLinkListResponse.Counts counts = new FigmaLinkListResponse.Counts(matched.size(),
                count(matched, "DESIGN"), count(matched, "PROTOTYPE"), count(matched, "FIGJAM"));
        List<Link> shown = refresh(matched.stream()
                .filter(link -> kindFilter == null || kindFilter.equals(link.kind()))
                .toList());
        return new FigmaLinkListResponse(counts, shown.stream().map(link -> response(link, userId, membership)).toList());
    }

    public FigmaLinkResponse detail(Long userId, Long figmaLinkId) {
        Link link = find(figmaLinkId);
        TeamMembership membership = teamPermission.requireProjectMember(userId, link.projectId());
        return response(refresh(List.of(link)).getFirst(), userId, membership);
    }

    @Transactional
    public FigmaLinkIdResponse create(Long userId, Long projectId, FigmaLinkRequest request) {
        teamPermission.requireProjectMember(userId, projectId);
        if (request == null) {
            throw invalid("추가할 링크를 보내 주세요.");
        }
        FigmaUrl figmaUrl = parse(request.url());
        if (figmaLinkRepository.existsUrl(projectId, figmaUrl.url())) {
            throw new BusinessException(ErrorCode.FIGMA_409_DUPLICATED);
        }
        Optional<Preview> preview = figmaClient.preview(figmaUrl.url());
        String fileName = preview.map(Preview::fileName).orElse(null);
        String name = blankToNull(request.name());
        if (name == null && fileName != null) {
            name = fileName.length() > NAME_LIMIT ? fileName.substring(0, NAME_LIMIT) : fileName;
        }
        validateName(name);
        requireUniqueName(projectId, name, null);
        Instant editedAt = preview.isPresent() ? figmaClient.editedAt(figmaUrl.url()).orElse(null) : null;
        return new FigmaLinkIdResponse(figmaLinkRepository.insert(projectId, userId, figmaUrl.url(), name,
                figmaUrl.kind(), fileName, preview.map(Preview::thumbnailUrl).orElse(null), nextCheck(preview),
                preview.isPresent(), editedAt));
    }

    @Transactional
    public FigmaLinkIdResponse rename(Long userId, Long figmaLinkId, FigmaLinkRequest request) {
        Link link = editable(userId, figmaLinkId, "추가한 사람이나 관리자만 이름을 바꿀 수 있습니다.");
        String name = request == null ? null : blankToNull(request.name());
        validateName(name);
        requireUniqueName(link.projectId(), name, figmaLinkId);
        figmaLinkRepository.updateName(figmaLinkId, name);
        return new FigmaLinkIdResponse(figmaLinkId);
    }

    @Transactional
    public void delete(Long userId, Long figmaLinkId) {
        editable(userId, figmaLinkId, "추가한 사람이나 관리자만 지울 수 있습니다.");
        figmaLinkRepository.delete(figmaLinkId);
    }

    /**
     * 피그마 파일 링크인지 확인하고 종류를 정함. 앞뒤 공백만 지우고 주소는 그대로 저장
     */
    static FigmaUrl parse(String raw) {
        String url = raw == null ? "" : raw.strip();
        if (url.isEmpty() || url.length() > URL_LIMIT) {
            throw new BusinessException(ErrorCode.FIGMA_400_INVALID_URL);
        }
        try {
            URI uri = new URI(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            Matcher matcher = PATH.matcher(uri.getPath() == null ? "" : uri.getPath());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !(host.equals("figma.com") || host.equals("www.figma.com"))
                    || !matcher.matches()) {
                throw new BusinessException(ErrorCode.FIGMA_400_INVALID_URL);
            }
            String kind = switch (matcher.group(1)) {
                case "proto" -> "PROTOTYPE";
                case "board" -> "FIGJAM";
                default -> "DESIGN";
            };
            return new FigmaUrl(url, kind);
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.FIGMA_400_INVALID_URL);
        }
    }

    record FigmaUrl(String url, String kind) {
    }

    /**
     * iframe용 주소: 같은 경로를 embed.figma.com으로, embed-host 표시
     */
    static String embedUrl(String url) {
        URI uri = URI.create(url);
        String query = uri.getRawQuery() == null ? "" : uri.getRawQuery() + "&";
        return "https://embed.figma.com" + uri.getRawPath() + "?" + query + "embed-host=plint";
    }

    // 미리보기 주소가 곧 만료되는 링크만 피그마에 다시 물어봄 (여러 개면 한꺼번에)
    private List<Link> refresh(List<Link> links) {
        Instant soon = Instant.now().plus(REFRESH_MARGIN);
        List<Integer> stale = new ArrayList<>();
        for (int i = 0; i < links.size(); i++) {
            Instant expiresAt = links.get(i).thumbnailExpiresAt();
            if (expiresAt == null || expiresAt.isBefore(soon)) {
                stale.add(i);
            }
        }
        if (stale.isEmpty()) {
            return links;
        }
        List<Link> result = new ArrayList<>(links);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // 미리보기와 편집 시각을 함께 (공유가 막힌 파일은 편집 시각을 묻지 않음)
            List<CompletableFuture<Fetched>> futures = stale.stream()
                    .map(i -> CompletableFuture.supplyAsync(() -> fetch(links.get(i).url()), executor))
                    .toList();
            for (int n = 0; n < stale.size(); n++) {
                int i = stale.get(n);
                Link link = links.get(i);
                Fetched fetched = futures.get(n).join();
                Optional<Preview> preview = fetched.preview();
                String fileName = preview.map(Preview::fileName).orElse(null);
                String thumbnail = preview.map(Preview::thumbnailUrl).orElse(null);
                Instant expiresAt = nextCheck(preview);
                Instant editedAt = fetched.editedAt().orElse(link.figmaEditedAt());
                figmaLinkRepository.updatePreview(link.figmaLinkId(), fileName, thumbnail, expiresAt,
                        preview.isPresent(), fetched.editedAt().orElse(null));
                result.set(i, new Link(link.figmaLinkId(), link.projectId(), link.url(), link.name(), link.kind(),
                        fileName != null ? fileName : link.fileName(), thumbnail, expiresAt, preview.isPresent(),
                        editedAt, link.createdBy(), link.createdByName(), link.createdAt()));
            }
        }
        return result;
    }

    private record Fetched(Optional<Preview> preview, Optional<Instant> editedAt) {
    }

    private Fetched fetch(String url) {
        Optional<Preview> preview = figmaClient.preview(url);
        return new Fetched(preview, preview.isPresent() ? figmaClient.editedAt(url) : Optional.empty());
    }

    // 다음에 피그마에 다시 물어볼 때: 미리보기 주소가 만료될 때, 못 받았거나 썸네일이 아직 없으면 한 시간 뒤
    private static Instant nextCheck(Optional<Preview> preview) {
        return preview.map(Preview::thumbnailExpiresAt).orElse(Instant.now().plus(RETRY_AFTER));
    }

    private Link find(Long figmaLinkId) {
        return figmaLinkRepository.find(figmaLinkId)
                .orElseThrow(() -> new BusinessException(ErrorCode.FIGMA_404_LINK_NOT_FOUND));
    }

    private Link editable(Long userId, Long figmaLinkId, String forbiddenMessage) {
        Link link = find(figmaLinkId);
        TeamMembership membership = teamPermission.requireProjectMember(userId, link.projectId());
        if (!canEdit(link, userId, membership)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, forbiddenMessage);
        }
        return link;
    }

    // 목록에서 이름으로 구분하므로 프로젝트 안에서 같은 이름은 막음 (대소문자 무시)
    private void requireUniqueName(Long projectId, String name, Long excludeId) {
        if (figmaLinkRepository.existsName(projectId, name, excludeId)) {
            throw new BusinessException(ErrorCode.FIGMA_409_DUPLICATED_NAME);
        }
    }

    private static boolean canEdit(Link link, Long userId, TeamMembership membership) {
        return link.createdBy().equals(userId) || membership.isAdmin();
    }

    private static FigmaLinkResponse response(Link link, Long userId, TeamMembership membership) {
        return new FigmaLinkResponse(link.figmaLinkId(), link.name(), link.url(), embedUrl(link.url()), link.kind(),
                link.fileName(), link.thumbnailUrl(), link.previewable(), link.createdBy(),
                link.createdByName(), link.createdAt(),
                link.figmaEditedAt() == null ? null : link.figmaEditedAt().atZone(KstTime.ZONE).toOffsetDateTime(),
                canEdit(link, userId, membership));
    }

    private static String kindFilter(String kind) {
        if (kind == null || kind.isBlank() || kind.equalsIgnoreCase("ALL")) {
            return null;
        }
        String upper = kind.strip().toUpperCase(Locale.ROOT);
        if (!List.of("DESIGN", "PROTOTYPE", "FIGJAM").contains(upper)) {
            throw invalid("kind는 DESIGN / PROTOTYPE / FIGJAM 중에서 보내 주세요.");
        }
        return upper;
    }

    private static int count(List<Link> links, String kind) {
        return (int) links.stream().filter(link -> kind.equals(link.kind())).count();
    }

    private static boolean contains(String value, String word) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(word);
    }

    private static void validateName(String name) {
        if (name == null) {
            throw invalid("이름을 입력해 주세요.");
        }
        if (name.length() > NAME_LIMIT) {
            throw invalid("이름은 %d자까지 쓸 수 있습니다.".formatted(NAME_LIMIT));
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
