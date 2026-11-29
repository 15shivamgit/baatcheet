package dev.baatcheet.web.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Describes the REST API for springdoc (05-api §1): title, version and the Bearer JWT scheme, so
 * Swagger UI's "Authorize" button works with a token from {@code POST /api/v1/auth/login}. The
 * document itself is only served in the dev profile ({@code springdoc.api-docs.enabled}).
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

  private static final String BEARER = "bearer-jwt";

  @Bean
  OpenAPI baatcheetOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Baatcheet API")
                .version("v1")
                .description(
                    "REST API of the Baatcheet web chat. Real-time messaging uses STOMP over"
                        + " WebSocket at /ws (see docs/specs/04-protocol.md §3).")
                .license(new License().name("MIT")))
        .components(
            new Components()
                .addSecuritySchemes(
                    BEARER,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
        .addSecurityItem(new SecurityRequirement().addList(BEARER));
  }
}
