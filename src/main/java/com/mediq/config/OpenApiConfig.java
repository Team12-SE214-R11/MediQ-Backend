package com.mediq.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the {@code bearerAuth} JWT security scheme in SpringDoc OpenAPI so Swagger UI shows an
 * {@code Authorize} button for testing protected endpoints.
 */
@Configuration(proxyBeanMethods = false)
@SecurityScheme(
	name = "bearerAuth",
	type = SecuritySchemeType.HTTP,
	scheme = "bearer",
	bearerFormat = "JWT"
)
public class OpenApiConfig {

	/** Adds {@code bearerAuth} as a global security requirement in the generated OpenAPI specification. */
	@Bean
	public OpenAPI mediqOpenApi() {
		return new OpenAPI().addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
	}

}
