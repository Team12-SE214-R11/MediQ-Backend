package com.mediq.security;

import java.time.Clock;
import java.util.List;

import com.mediq.common.api.ApiWebConfig;
import com.mediq.common.api.ErrorResponseWriter;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Stateless Spring Security configuration: JWT Bearer authentication, RBAC via {@code @PreAuthorize}, and CORS
 * aligned with the React/Vite frontend and OpenAPI contract.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({ SecurityProperties.class, WebAuthnProperties.class })
@Import(JwtConfig.class)
public class SecurityConfig {

	private static final String AUTH_PREFIX = ApiWebConfig.API_PREFIX + "/auth";

	private static final String IMAGES_ROUTE = ApiWebConfig.API_PREFIX + "/images";

	private static final String IMAGE_PREVIEW_ROUTE = IMAGES_ROUTE + "/{id}/preview/{variant}";

	private static final String PUBLIC_CONTENT_MEDIA_ROUTE = "/media/content/**";

	private static final String[] IMAGE_AUTHOR_ROLES = { Role.NORMAL_USER.name(), Role.VERIFIED_DOCTOR.name() };

	static final String[] PUBLIC_AUTH_ANONYMOUS_ONLY_POST_ROUTES = { AUTH_PREFIX + "/register",
			AUTH_PREFIX + "/verify-email", AUTH_PREFIX + "/resend-verification", AUTH_PREFIX + "/login",
			AUTH_PREFIX + "/refresh", AUTH_PREFIX + "/forgot-password", AUTH_PREFIX + "/reset-password",
			AUTH_PREFIX + "/2fa/verify", AUTH_PREFIX + "/passkey/login" };

	static final String[] PUBLIC_AUTH_POST_ROUTES = { AUTH_PREFIX + "/register", AUTH_PREFIX + "/verify-email",
			AUTH_PREFIX + "/resend-verification", AUTH_PREFIX + "/login", AUTH_PREFIX + "/refresh",
			AUTH_PREFIX + "/forgot-password", AUTH_PREFIX + "/reset-password", AUTH_PREFIX + "/2fa/verify",
			AUTH_PREFIX + "/passkey/login", AUTH_PREFIX + "/passkey/challenge" };

	static final String[] PUBLIC_DOCS_AND_HEALTH_ROUTES = { "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
			"/actuator/health", "/actuator/health/**" };

	@Bean
	@ConditionalOnMissingBean
	Clock clock() {
		return Clock.systemUTC();
	}

	/** Matches the cost factor 12 used in Flyway seed data (NFR-04.1). */
	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder(12);
	}

	/** Registers the ownership-aware permission evaluator across domain modules. */
	@Bean
	CustomPermissionEvaluator customPermissionEvaluator(ObjectProvider<OwnershipChecker> ownershipCheckers) {
		return new CustomPermissionEvaluator(ownershipCheckers.stream().toList());
	}

	/** Binds {@link CustomPermissionEvaluator} into Spring Security {@code @PreAuthorize} expressions. */
	@Bean
	MethodSecurityExpressionHandler methodSecurityExpressionHandler(CustomPermissionEvaluator permissionEvaluator) {
		DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
		handler.setPermissionEvaluator(permissionEvaluator);
		return handler;
	}

	@Bean
	RestAuthenticationEntryPoint restAuthenticationEntryPoint(ObjectProvider<ErrorResponseWriter> writerProvider,
			JsonMapper jsonMapper) {
		ErrorResponseWriter writer = writerProvider.getIfAvailable(() -> new ErrorResponseWriter(jsonMapper));
		return new RestAuthenticationEntryPoint(writer);
	}

	@Bean
	RestAccessDeniedHandler restAccessDeniedHandler(ObjectProvider<ErrorResponseWriter> writerProvider,
			JsonMapper jsonMapper) {
		ErrorResponseWriter writer = writerProvider.getIfAvailable(() -> new ErrorResponseWriter(jsonMapper));
		return new RestAccessDeniedHandler(writer);
	}

	@Bean
	OriginCheckFilter originCheckFilter(SecurityProperties properties, ObjectProvider<ErrorResponseWriter> writerProvider,
			JsonMapper jsonMapper) {
		ErrorResponseWriter writer = writerProvider.getIfAvailable(() -> new ErrorResponseWriter(jsonMapper));
		return new OriginCheckFilter(properties, writer);
	}

	@Bean
	JwtBlacklistFilter jwtBlacklistFilter(TokenRevocationStore revocationStore,
			AccountRevocationLookup accountRevocationLookup,
			ObjectProvider<ErrorResponseWriter> writerProvider, JsonMapper jsonMapper) {
		ErrorResponseWriter writer = writerProvider.getIfAvailable(() -> new ErrorResponseWriter(jsonMapper));
		return new JwtBlacklistFilter(revocationStore, accountRevocationLookup, writer);
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(SecurityProperties properties) {
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(properties.cors().allowedOrigins());
		config.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		config.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE));
		config.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));
		config.setAllowCredentials(true);
		config.setMaxAge(3600L);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);
		return source;
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, RestAuthenticationEntryPoint authenticationEntryPoint,
			RestAccessDeniedHandler accessDeniedHandler, OriginCheckFilter originCheckFilter,
			JwtBlacklistFilter jwtBlacklistFilter, ObjectProvider<JwtDecoder> jwtDecoderProvider,
			ObjectProvider<JwtAuthenticationConverter> jwtAuthConverterProvider) {
		http.csrf(AbstractHttpConfigurer::disable)
			.cors(Customizer.withDefaults())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(authenticationEntryPoint)
				.accessDeniedHandler(accessDeniedHandler))
			.authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.OPTIONS, "/**")
				.permitAll()
				.requestMatchers(HttpMethod.POST, PUBLIC_AUTH_POST_ROUTES)
				.permitAll()
				.requestMatchers(HttpMethod.POST, IMAGES_ROUTE)
				.hasAnyRole(IMAGE_AUTHOR_ROLES)
				.requestMatchers(HttpMethod.GET, IMAGE_PREVIEW_ROUTE)
				.hasAnyRole(IMAGE_AUTHOR_ROLES)
				.requestMatchers(HttpMethod.HEAD, IMAGE_PREVIEW_ROUTE)
				.hasAnyRole(IMAGE_AUTHOR_ROLES)
				.requestMatchers(HttpMethod.GET, IMAGES_ROUTE + "/**", PUBLIC_CONTENT_MEDIA_ROUTE)
				.permitAll()
				.requestMatchers(HttpMethod.HEAD, PUBLIC_CONTENT_MEDIA_ROUTE)
				.permitAll()
				.requestMatchers(PUBLIC_DOCS_AND_HEALTH_ROUTES)
				.permitAll()
				.requestMatchers(ApiWebConfig.API_PREFIX + "/admin/**")
				.hasRole(Role.ADMIN.name())
				.requestMatchers(HttpMethod.POST, ApiWebConfig.API_PREFIX + "/reports")
				.hasAnyRole(Role.NORMAL_USER.name(), Role.VERIFIED_DOCTOR.name())
				.anyRequest()
				.authenticated())
			.addFilterBefore(originCheckFilter, BearerTokenAuthenticationFilter.class)
			.addFilterAfter(jwtBlacklistFilter, BearerTokenAuthenticationFilter.class);

		JwtDecoder jwtDecoder = jwtDecoderProvider.getIfAvailable();
		if (jwtDecoder != null) {
			BearerTokenResolver tokenResolver = bearerTokenResolver();
			http.oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(authenticationEntryPoint)
				.accessDeniedHandler(accessDeniedHandler)
				.bearerTokenResolver(tokenResolver)
				.jwt(jwt -> {
					jwt.decoder(jwtDecoder);
					JwtAuthenticationConverter converter = jwtAuthConverterProvider.getIfAvailable();
					if (converter != null) {
						jwt.jwtAuthenticationConverter(converter);
					}
				}));
		}

		return http.build();
	}

	/**
	 * Ignores stale {@code Authorization: Bearer ...} headers on strictly-public auth endpoints (for example
	 * {@code /auth/refresh} when the frontend interceptor retries after receiving 401).
	 */
	private static BearerTokenResolver bearerTokenResolver() {
		DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
		return request -> {
			if (HttpMethod.POST.matches(request.getMethod())) {
				String path = request.getRequestURI();
				String contextPath = request.getContextPath();
				if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
					path = path.substring(contextPath.length());
				}
				for (String publicRoute : PUBLIC_AUTH_ANONYMOUS_ONLY_POST_ROUTES) {
					if (publicRoute.equals(path)) {
						return null;
					}
				}
			}
			return delegate.resolve(request);
		};
	}

}
