package com.acadelys.aia.infrastructure.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI/Swagger foundation. Business endpoints document their
 * permissions, error codes and idempotency behavior as part of their
 * definition of done (architecture doc §20.6).
 *
 * <p>All endpoints require a JWT bearer access token by default; public
 * endpoints (auth, candidate token-in-URL flows) opt out with an empty
 * {@code @SecurityRequirements} annotation.</p>
 */
@Configuration
public class OpenApiConfig {

    private static final String BEARER_AUTH = "bearerAuth";

    @Bean
    public OpenAPI aiaOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Acadelys Interview Automator API")
                        .version("0.1.0")
                        .description("""
                                Evidence-first technical hiring platform API.
                                Base path: /api/v1 — REST conventions are defined in \
                                docs/architecture/01-product-system-architecture.md §20."""))
                .components(new Components().addSecuritySchemes(BEARER_AUTH,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Short-lived access token from /api/v1/auth/login "
                                        + "or /api/v1/auth/refresh.")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }
}
