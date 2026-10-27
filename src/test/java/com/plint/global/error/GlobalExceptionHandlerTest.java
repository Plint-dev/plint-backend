package com.plint.global.error;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.plint.global.response.ApiResponse;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void 성공_응답은_공통_형식으로_감싼다() throws Exception {
        mockMvc.perform(get("/test/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("COMMON_200_OK"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.data").value("hello"));
    }

    @Test
    void BusinessException은_에러코드의_상태와_코드로_응답한다() throws Exception {
        mockMvc.perform(get("/test/business"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"))
                .andExpect(jsonPath("$.message").value(ErrorCode.COMMON_403_FORBIDDEN.getMessage()))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void 요청_본문_검증_실패는_400_VALIDATION() throws Exception {
        mockMvc.perform(post("/test/body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"))
                .andExpect(jsonPath("$.message").value(startsWith("name: ")));
    }

    @Test
    void 경로_변수_검증_실패는_400_VALIDATION() throws Exception {
        mockMvc.perform(get("/test/path/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_VALIDATION"));
    }

    @Test
    void JSON_형식_오류는_400_INVALID_JSON() throws Exception {
        mockMvc.perform(post("/test/body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_INVALID_JSON"));
    }

    @Test
    void 필수_파라미터_누락은_400_MISSING_PARAMETER() throws Exception {
        mockMvc.perform(get("/test/param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_MISSING_PARAMETER"));
    }

    @Test
    void 파라미터_타입_불일치는_400_TYPE_MISMATCH() throws Exception {
        mockMvc.perform(get("/test/param").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_400_TYPE_MISMATCH"));
    }

    @Test
    void 지원하지_않는_메서드는_405() throws Exception {
        mockMvc.perform(post("/test/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("COMMON_405_METHOD_NOT_ALLOWED"));
    }

    @Test
    void 메서드_보안_거부는_403() throws Exception {
        mockMvc.perform(get("/test/denied"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("COMMON_403_FORBIDDEN"));
    }

    @Test
    void 예상하지_못한_예외는_500() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("COMMON_500_INTERNAL_ERROR"));
    }

    @RestController
    static class TestController {

        @GetMapping("/test/ok")
        ApiResponse<String> ok() {
            return ApiResponse.success("hello");
        }

        @GetMapping("/test/business")
        ApiResponse<Void> business() {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN);
        }

        @PostMapping("/test/body")
        ApiResponse<Void> body(@Valid @RequestBody TestRequest request) {
            return ApiResponse.success();
        }

        @GetMapping("/test/path/{id}")
        ApiResponse<Long> path(@PathVariable @Min(1) Long id) {
            return ApiResponse.success(id);
        }

        @GetMapping("/test/param")
        ApiResponse<Integer> param(@RequestParam Integer page) {
            return ApiResponse.success(page);
        }

        @GetMapping("/test/denied")
        ApiResponse<Void> denied() {
            throw new AccessDeniedException("denied");
        }

        @GetMapping("/test/unexpected")
        ApiResponse<Void> unexpected() {
            throw new IllegalStateException("boom");
        }
    }

    record TestRequest(@NotBlank String name) {
    }
}
