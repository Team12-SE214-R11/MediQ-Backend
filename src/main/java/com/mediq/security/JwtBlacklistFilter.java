package com.mediq.security;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Checks every authenticated JWT Bearer request against the Redis blacklist and account revocation cutoff (NFR-04.6)
 * immediately after signature verification, returning {@code 401 TOKEN_REVOKED} when invalidated and
 * {@code 401 TOKEN_EXPIRED} when only the role claim is out of date.
 */
public class JwtBlacklistFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(JwtBlacklistFilter.class);
	private static final String ACTIVE_STATUS = "ACTIVE";
	private static final Duration CACHE_MISS_TTL = Duration.ofSeconds(30);

	private final TokenRevocationStore tokenRevocationStore;

	private final AccountRevocationLookup accountRevocationLookup;

	private final ErrorResponseWriter errorResponseWriter;

	public JwtBlacklistFilter(TokenRevocationStore tokenRevocationStore, AccountRevocationLookup accountRevocationLookup,
			ErrorResponseWriter errorResponseWriter) {
		this.tokenRevocationStore = Objects.requireNonNull(tokenRevocationStore, "tokenRevocationStore");
		this.accountRevocationLookup = Objects.requireNonNull(accountRevocationLookup, "accountRevocationLookup");
		this.errorResponseWriter = Objects.requireNonNull(errorResponseWriter, "errorResponseWriter");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
			filterChain.doFilter(request, response);
			return;
		}

		Jwt jwt = jwtAuth.getToken();
		if (!JwtTokenProvider.TOKEN_TYPE_ACCESS.equals(jwt.getClaimAsString(JwtTokenProvider.CLAIM_TOKEN_TYPE))) {
			reject(response, CommonErrorCode.TOKEN_INVALID);
			return;
		}

		String jti = jwt.getId();
		if (jti == null || jti.isBlank()) {
			reject(response, CommonErrorCode.TOKEN_INVALID);
			return;
		}

		UUID accountId = parseUuid(jwt.getSubject());
		if (accountId == null) {
			reject(response, CommonErrorCode.TOKEN_INVALID);
			return;
		}

		if (!ACTIVE_STATUS.equals(jwt.getClaimAsString(JwtTokenProvider.CLAIM_STATUS))) {
			reject(response, CommonErrorCode.TOKEN_REVOKED);
			return;
		}

		Instant issuedAt = jwt.getIssuedAt();
		if (issuedAt == null) {
			reject(response, CommonErrorCode.TOKEN_INVALID);
			return;
		}

		try {
			if (tokenRevocationStore.isAccessTokenBlacklisted(jti)) {
				reject(response, CommonErrorCode.TOKEN_REVOKED);
				return;
			}
			AccountRevocationLookup.AccountAuthState authState = authState(accountId);
			if (!authState.active()) {
				rejectInactive(response, accountId);
				return;
			}
			if (authState.tokenValidAfter() != null && !issuedAt.isAfter(authState.tokenValidAfter())) {
				reject(response, CommonErrorCode.TOKEN_REVOKED);
				return;
			}
			// The role changed since this token was issued: the client refreshes, the session stays.
			if (authState.role() != null
					&& !authState.role().name().equals(jwt.getClaimAsString(JwtTokenProvider.CLAIM_ROLE))) {
				reject(response, CommonErrorCode.TOKEN_EXPIRED);
				return;
			}
		}
		catch (DataAccessException ex) {
			log.error("Failed to check token revocation state for account {}", accountId, ex);
			reject(response, CommonErrorCode.INTERNAL_ERROR);
			return;
		}

		filterChain.doFilter(request, response);
	}

	private AccountRevocationLookup.AccountAuthState authState(UUID accountId) {
		return tokenRevocationStore.findCachedAuthState(accountId).orElseGet(() -> loadAndCacheAuthState(accountId));
	}

	/**
	 * A session of an account that is no longer active ends with {@code TOKEN_REVOKED}. A suspension adds
	 * {@code details.reason} and {@code details.suspendedUntil}, so the client can tell it from a logout or a
	 * deletion. The cache only knows "inactive", so the suspension is read from the database, on this path only.
	 */
	private void rejectInactive(HttpServletResponse response, UUID accountId) throws IOException {
		Optional<AccountRevocationLookup.Suspension> suspension = accountRevocationLookup.findSuspension(accountId);
		if (suspension.isEmpty()) {
			reject(response, CommonErrorCode.TOKEN_REVOKED);
			return;
		}
		SecurityContextHolder.clearContext();
		errorResponseWriter.write(response, AppException.tokenRevokedBySuspension(suspension.get().until()));
	}

	private AccountRevocationLookup.AccountAuthState loadAndCacheAuthState(UUID accountId) {
		AccountRevocationLookup.AccountAuthState loaded = accountRevocationLookup.findAuthState(accountId)
			.orElseGet(() -> new AccountRevocationLookup.AccountAuthState(false, null));
		tokenRevocationStore.cacheAuthStateIfAbsent(accountId, loaded, CACHE_MISS_TTL);
		return loaded;
	}

	private void reject(HttpServletResponse response, CommonErrorCode errorCode) throws IOException {
		SecurityContextHolder.clearContext();
		errorResponseWriter.write(response, errorCode);
	}

	private static UUID parseUuid(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(raw);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

}
