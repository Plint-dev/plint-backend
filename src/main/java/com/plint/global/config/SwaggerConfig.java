package com.plint.global.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SwaggerConfig {

    private static final String BEARER_SCHEME = "bearerAuth";
    private static final String DOMAIN_PACKAGE = "com.plint.domain.";
    private static final String PUBLIC_PATH_PREFIX = "/api/v1/auth/";
    private static final Set<String> AUTH_REQUIRED_PATHS = Set.of("/api/v1/auth/logout");
    private static final String PUBLIC_GET_PATH = "/api/v1/invites/{token}";

    // 도메인 패키지 → Swagger 태그. 순서대로 화면에 표시됨 (설명은 각 package-info와 맞춤)
    private static final Map<String, Tag> DOMAIN_TAGS = new LinkedHashMap<>();

    static {
        addTag("auth", "인증", "가입 · 로그인 · 이메일 인증 · 초대 수락");
        addTag("user", "회원", "프로필 · 개인 설정");
        addTag("team", "팀", "팀 · 멤버 · 직무 · 초대 · 메뉴 권한");
        addTag("teamrule", "팀 규칙", "팀 규칙");
        addTag("project", "프로젝트", "프로젝트 · 홈");
        addTag("document", "기획서", "기획서 버전 · 섹션 · 추출 확인 · 버전 매칭");
        addTag("requirement", "요구사항", "요구사항 · 문장 · 확인 기록");
        addTag("issue", "이슈", "이슈 · 선택지 · 의견 요청 · 의견");
        addTag("decision", "결정", "결정 · 수정안 · 버전별 결정 상태");
        addTag("task", "태스크", "태스크 · 갱신안");
        addTag("schedule", "일정", "일정");
        addTag("feedback", "피드백", "피드백 설정 · 수집 · 주제");
        addTag("github", "GitHub", "저장소 · PR · 커밋 연결");
        addTag("matching", "매칭", "프로필 · 공고 · 지원 · 면접 시간");
        addTag("notification", "알림", "알림 · 알림 설정 · 메일 발송함");
        addTag("aijob", "AI 작업", "AI 작업 상태 · 재시도");
    }

    private static void addTag(String domain, String name, String description) {
        DOMAIN_TAGS.put(domain, new Tag().name(name).description(description));
    }

    @Bean
    public OpenAPI openAPI() {
        // 모든 API에 Bearer 토큰 기본 적용 → 화면 우측 상단 Authorize 버튼에 토큰 입력
        return new OpenAPI()
                .info(new Info()
                        .title("Plint API")
                        .description("Plint 백엔드 API 문서")
                        .version("v1"))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME))
                .tags(List.copyOf(DOMAIN_TAGS.values()));
    }

    // 컨트롤러에 @Tag를 달지 않아도 패키지(com.plint.domain.{도메인})로 태그를 묶음
    @Bean
    public OperationCustomizer domainTagCustomizer() {
        return (operation, handlerMethod) -> {
            Tag tag = findDomainTag(handlerMethod.getBeanType().getPackageName());
            if (tag != null) {
                operation.setTags(List.of(tag.getName()));
            }
            return operation;
        };
    }

    // 인증 API(SecurityConfig의 permitAll)는 자물쇠 표시 제거
    @Bean
    public OpenApiCustomizer publicPathCustomizer() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, pathItem) -> {
                if (path.startsWith(PUBLIC_PATH_PREFIX) && !AUTH_REQUIRED_PATHS.contains(path)) {
                    pathItem.readOperations().forEach(operation -> operation.setSecurity(List.of()));
                }
                if (path.equals(PUBLIC_GET_PATH) && pathItem.getGet() != null) {
                    pathItem.getGet().setSecurity(List.of());
                }
            });
        };
    }

    private static Tag findDomainTag(String packageName) {
        if (!packageName.startsWith(DOMAIN_PACKAGE)) {
            return null;
        }
        String domain = packageName.substring(DOMAIN_PACKAGE.length()).split("\\.")[0];
        return DOMAIN_TAGS.get(domain);
    }
}
