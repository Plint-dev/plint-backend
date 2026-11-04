package com.plint.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Swagger 문서에 API별 에러 응답(@ApiErrors) · 공통 401 · 500이 들어가는지
 */
@SpringBootTest
@AutoConfigureMockMvc
class SwaggerErrorResponseTest {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void API별_에러_응답과_예시가_상태_코드별로_들어간다() throws Exception {
        JsonNode responses = docs().get("paths").get("/api/v1/issues/{issueId}/decision").get("post").get("responses");

        assertThat(responses.propertyNames()).containsExactly("200", "400", "401", "403", "404", "409", "500");
        JsonNode forbidden = responses.get("403").get("content").get("application/json").get("examples");
        assertThat(forbidden.propertyNames()).containsExactlyInAnyOrder("ISSUE_403_CANNOT_DECIDE", "TEAM_403_NOT_MEMBER");
        JsonNode example = forbidden.get("ISSUE_403_CANNOT_DECIDE").get("value");
        assertThat(example.get("success").asBoolean()).isFalse();
        assertThat(example.get("code").asString()).isEqualTo("ISSUE_403_CANNOT_DECIDE");
        assertThat(example.get("message").asString()).isEqualTo("이슈를 결정할 권한이 없습니다.");
        assertThat(responses.get("401").get("content").get("application/json").get("examples").propertyNames())
                .containsExactlyInAnyOrder("COMMON_401_UNAUTHORIZED", "AUTH_401_TOKEN_EXPIRED");
    }

    @Test
    void 로그인_없는_API에는_401을_붙이지_않는다() throws Exception {
        JsonNode responses = docs().get("paths").get("/api/v1/auth/login").get("post").get("responses");

        assertThat(responses.has("401")).isTrue();   // 로그인 실패 401은 있음
        assertThat(responses.get("401").get("content").get("application/json").get("examples").propertyNames())
                .containsExactly("AUTH_401_LOGIN_FAILED");
    }

    @Test
    void 모든_API에_실패_응답이_하나_이상_있다() throws Exception {
        List<String> missing = new ArrayList<>();
        docs().get("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (METHODS.contains(op.getKey()) && !op.getValue().get("responses").has("500")) {
                missing.add(op.getKey() + " " + path.getKey());
            }
        }));
        assertThat(missing).isEmpty();
    }

    private JsonNode docs() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }
}
