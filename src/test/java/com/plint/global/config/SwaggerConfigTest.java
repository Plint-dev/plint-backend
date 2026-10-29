package com.plint.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

import com.plint.domain.team.SwaggerTestTeamController;

class SwaggerConfigTest {

    private final SwaggerConfig swaggerConfig = new SwaggerConfig();

    @Test
    void Bearer_JWT_인증이_기본_적용된다() {
        OpenAPI openAPI = swaggerConfig.openAPI();

        SecurityScheme scheme = openAPI.getComponents().getSecuritySchemes().get("bearerAuth");
        assertThat(scheme.getType()).isEqualTo(SecurityScheme.Type.HTTP);
        assertThat(scheme.getScheme()).isEqualTo("bearer");
        assertThat(openAPI.getSecurity()).anySatisfy(item -> assertThat(item).containsKey("bearerAuth"));
    }

    @Test
    void 도메인_패키지로_태그를_묶는다() throws Exception {
        HandlerMethod handlerMethod = new HandlerMethod(
                new SwaggerTestTeamController(), SwaggerTestTeamController.class.getMethod("hello"));
        Operation operation = new Operation().addTagsItem("swagger-test-team-controller");

        swaggerConfig.domainTagCustomizer().customize(operation, handlerMethod);

        assertThat(operation.getTags()).containsExactly("팀");
    }

    @Test
    void 도메인_밖_컨트롤러는_태그를_그대로_둔다() throws Exception {
        HandlerMethod handlerMethod = new HandlerMethod(this, SwaggerConfigTest.class.getDeclaredMethod("도메인_밖_컨트롤러는_태그를_그대로_둔다"));
        Operation operation = new Operation().addTagsItem("etc");

        swaggerConfig.domainTagCustomizer().customize(operation, handlerMethod);

        assertThat(operation.getTags()).containsExactly("etc");
    }

    @Test
    void 인증_API는_자물쇠를_뺀다() {
        Operation login = new Operation();
        Operation me = new Operation();
        OpenAPI openAPI = new OpenAPI().paths(new Paths()
                .addPathItem("/api/v1/auth/login", new PathItem().post(login))
                .addPathItem("/api/v1/users/me", new PathItem().get(me)));

        swaggerConfig.publicPathCustomizer().customise(openAPI);

        assertThat(login.getSecurity()).isEmpty();
        assertThat(me.getSecurity()).isNull();
    }
}
