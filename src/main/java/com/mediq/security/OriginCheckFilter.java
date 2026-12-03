package com.mediq.security;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.mediq.common.api.ApiWebConfig;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * CSRF guard for cookie-bearing auth endpoints ({@code /logout}, {@code /refresh}, {@code /password}).
 *
 * <p>Follows OpenAPI {@code auth.yaml} (API-AUTH-05, 06, 17): requires a matching {@code Origin}, or a matching origin
 * extracted from {@code Referer} when {@code Origin} is absent. When {@code Origin} is present and wrong (or
 * {@code "null"}), {@code Referer} is not accepted as fallback.
 */
public class OriginCheckFilter extends OncePerRequestFilter {

	private static final String LOGOUT_PATH = ApiWebConfig.API_PREFIX + "/auth/logout";

	private static final String REFRESH_PATH = ApiWebConfig.API_PREFIX + "/auth/refresh";

	private static final String PASSWORD_PATH = ApiWebConfig.API_PREFIX + "/auth/password";

	private final Set<String> allowedOrigins;

	private final ErrorResponseWriter errorResponseWriter;

	public OriginCheckFilter(SecurityProperties properties, ErrorResponseWriter errorResponseWriter) {
		this.allowedOrigins = properties.cors()
			.allowedOrigins()
			.stream()
			.map(OriginCheckFilter::normalizeOrigin)
			.filter(origin -> origin != null)
			.collect(Collectors.toUnmodifiableSet());
		this.errorResponseWriter = errorResponseWriter;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String path = requestPath(request);
		String method = request.getMethod();
		if (HttpMethod.POST.matches(method)) {
			return !LOGOUT_PATH.equals(path) && !REFRESH_PATH.equals(path);
		}
		if (HttpMethod.PUT.matches(method)) {
			return !PASSWORD_PATH.equals(path);
		}
		return true;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		String originHeader = request.getHeader(HttpHeaders.ORIGIN);
		String candidateOrigin;
		if (originHeader != null) {
			candidateOrigin = normalizeOrigin(originHeader);
		}
		else {
			candidateOrigin = normalizeOrigin(request.getHeader(HttpHeaders.REFERER));
		}

		if (candidateOrigin == null || !allowedOrigins.contains(candidateOrigin)) {
			errorResponseWriter.write(response, CommonErrorCode.FORBIDDEN);
			return;
		}
		filterChain.doFilter(request, response);
	}

	private static String requestPath(HttpServletRequest request) {
		String uri = request.getRequestURI();
		String contextPath = request.getContextPath();
		if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
			return uri.substring(contextPath.length());
		}
		return uri;
	}

	private static String normalizeOrigin(String rawUri) {
		if (rawUri == null) {
			return null;
		}
		String trimmed = rawUri.strip();
		if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
			return null;
		}
		try {
			URI uri = URI.create(trimmed);
			String scheme = uri.getScheme();
			String host = uri.getHost();
			if (scheme == null || host == null) {
				return null;
			}
			String lowerScheme = scheme.toLowerCase(Locale.ROOT);
			if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
				return null;
			}
			String lowerHost = host.toLowerCase(Locale.ROOT);
			int port = uri.getPort();
			boolean defaultPort = port == -1 || ("http".equals(lowerScheme) && port == 80)
					|| ("https".equals(lowerScheme) && port == 443);
			return defaultPort ? lowerScheme + "://" + lowerHost : lowerScheme + "://" + lowerHost + ":" + port;
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

}
