package com.plint.global.config;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;

import com.plint.global.error.ApiErrors;
import com.plint.global.error.ErrorCode;

@Configuration
public class SwaggerConfig {

    private static final String BEARER_SCHEME = "bearerAuth";
    private static final String DOMAIN_PACKAGE = "com.plint.domain.";
    private static final String PUBLIC_PATH_PREFIX = "/api/v1/auth/";
    private static final Set<String> AUTH_REQUIRED_PATHS = Set.of("/api/v1/auth/logout", "/api/v1/auth/password");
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

    // API마다 @ApiErrors로 적은 에러 + 모든 API 공통 500을 상태 코드별 예시로
    @Bean
    public OperationCustomizer errorResponseCustomizer() {
        return (operation, handlerMethod) -> {
            addErrors(operation, bindingErrors(handlerMethod));
            ApiErrors errors = handlerMethod.getMethodAnnotation(ApiErrors.class);
            if (errors != null) {
                addErrors(operation, List.of(errors.value()));
            }
            addErrors(operation, List.of(ErrorCode.COMMON_500_INTERNAL_ERROR));
            return operation;
        };
    }

    // 인증 API(SecurityConfig의 permitAll)는 자물쇠 표시 제거, 나머지는 401(로그인 필요 · 토큰 만료) 추가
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
                pathItem.readOperations().forEach(operation -> {
                    if (operation.getSecurity() == null || !operation.getSecurity().isEmpty()) {
                        addErrors(operation, List.of(ErrorCode.COMMON_401_UNAUTHORIZED, ErrorCode.AUTH_401_TOKEN_EXPIRED));
                    }
                    sortResponses(operation);
                });
            });
        };
    }

    /**
     * 요청 값 바인딩에서 나는 공통 400: 문자열이 아닌 경로 · 쿼리 값 → 타입 오류, 필수 쿼리 값 → 값 없음, JSON 본문 → 형식 오류
     */
    private static List<ErrorCode> bindingErrors(HandlerMethod handlerMethod) {
        List<ErrorCode> codes = new ArrayList<>();
        for (MethodParameter parameter : handlerMethod.getMethodParameters()) {
            RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
            boolean bound = requestParam != null || parameter.hasParameterAnnotation(PathVariable.class);
            if (bound && parameter.getParameterType() != String.class && parameter.getParameterType() != MultipartFile.class
                    && !codes.contains(ErrorCode.COMMON_400_TYPE_MISMATCH)) {
                codes.add(ErrorCode.COMMON_400_TYPE_MISMATCH);
            }
            if (requestParam != null && requestParam.required() && ValueConstants.DEFAULT_NONE.equals(requestParam.defaultValue())
                    && !codes.contains(ErrorCode.COMMON_400_MISSING_PARAMETER)) {
                codes.add(ErrorCode.COMMON_400_MISSING_PARAMETER);
            }
            if (parameter.hasParameterAnnotation(RequestBody.class) && !codes.contains(ErrorCode.COMMON_400_INVALID_JSON)) {
                codes.add(ErrorCode.COMMON_400_INVALID_JSON);
            }
        }
        return codes;
    }

    private static void addErrors(Operation operation, List<ErrorCode> codes) {
        if (operation.getResponses() == null) {
            operation.setResponses(new ApiResponses());
        }
        for (ErrorCode code : codes) {
            String status = String.valueOf(code.getStatus().value());
            ApiResponse response = operation.getResponses().computeIfAbsent(status, key -> new ApiResponse()
                    .description(code.getStatus().getReasonPhrase())
                    .content(new Content().addMediaType(org.springframework.http.MediaType.APPLICATION_JSON_VALUE,
                            new MediaType())));
            MediaType json = response.getContent().get(org.springframework.http.MediaType.APPLICATION_JSON_VALUE);
            if (json.getExamples() != null && json.getExamples().containsKey(code.getCode())) {
                continue;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("code", code.getCode());
            body.put("message", code.getMessage());
            body.put("data", null);
            json.addExamples(code.getCode(), new Example().summary(code.getCode()).value(body));
            response.description(response.getDescription() + "\n- `" + code.getCode() + "` " + code.getMessage());
        }
    }

    // 200 → 400 → 401 … 순서로
    private static void sortResponses(Operation operation) {
        if (operation.getResponses() == null) {
            return;
        }
        ApiResponses sorted = new ApiResponses();
        operation.getResponses().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .forEach(entry -> sorted.addApiResponse(entry.getKey(), entry.getValue()));
        operation.setResponses(sorted);
    }

    private static Tag findDomainTag(String packageName) {
        if (!packageName.startsWith(DOMAIN_PACKAGE)) {
            return null;
        }
        String domain = packageName.substring(DOMAIN_PACKAGE.length()).split("\\.")[0];
        return DOMAIN_TAGS.get(domain);
    }
}
