package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import com.mediq.common.api.ErrorResponseWriter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OriginCheckFilterTest {

	private static OriginCheckFilter newFilter() {
		SecurityProperties props = new SecurityProperties(
				new SecurityProperties.Jwt("0123456789abcdef0123456789abcdef", Duration.ofMinutes(15),
						Duration.ofDays(7)),
				new SecurityProperties.Cookie(false),
				new SecurityProperties.Cors(List.of("https://mediq.health", "http://localhost:5173")));
		return new OriginCheckFilter(props, new ErrorResponseWriter(JsonMapper.builder().build()));
	}

	@Test
	void allowsMatchingOriginAndRefererFallbackOnCookieEndpoints() throws Exception {
		OriginCheckFilter filter = newFilter();

		MockHttpServletRequest withOrigin = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
		withOrigin.addHeader(HttpHeaders.ORIGIN, "http://localhost:5173");
		MockHttpServletResponse res1 = new MockHttpServletResponse();
		MockFilterChain chain1 = new MockFilterChain();
		filter.doFilter(withOrigin, res1, chain1);
		assertThat(chain1.getRequest()).isNotNull();

		MockHttpServletRequest withReferer = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
		withReferer.addHeader(HttpHeaders.REFERER, "https://mediq.health/settings/security");
		MockHttpServletResponse res2 = new MockHttpServletResponse();
		MockFilterChain chain2 = new MockFilterChain();
		filter.doFilter(withReferer, res2, chain2);
		assertThat(chain2.getRequest()).isNotNull();
	}

	@Test
	void rejectsMissingNullOrMismatchedOriginEvenWithValidReferer() throws Exception {
		OriginCheckFilter filter = newFilter();

		MockHttpServletRequest missingBoth = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
		MockHttpServletResponse res1 = new MockHttpServletResponse();
		filter.doFilter(missingBoth, res1, new MockFilterChain());
		assertThat(res1.getStatus()).isEqualTo(403);
		assertThat(res1.getContentAsString()).contains("\"code\":\"FORBIDDEN\"");

		MockHttpServletRequest nullOrigin = new MockHttpServletRequest("PUT", "/api/v1/auth/password");
		nullOrigin.addHeader(HttpHeaders.ORIGIN, "null");
		MockHttpServletResponse res2 = new MockHttpServletResponse();
		filter.doFilter(nullOrigin, res2, new MockFilterChain());
		assertThat(res2.getStatus()).isEqualTo(403);

		MockHttpServletRequest wrongOriginValidReferer = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
		wrongOriginValidReferer.addHeader(HttpHeaders.ORIGIN, "https://evil.example");
		wrongOriginValidReferer.addHeader(HttpHeaders.REFERER, "https://mediq.health/settings");
		MockHttpServletResponse res3 = new MockHttpServletResponse();
		filter.doFilter(wrongOriginValidReferer, res3, new MockFilterChain());
		assertThat(res3.getStatus()).isEqualTo(403);
	}

	@Test
	void skipsNonCookieEndpoints() throws Exception {
		OriginCheckFilter filter = newFilter();

		MockHttpServletRequest loginReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
		MockHttpServletResponse res = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(loginReq, res, chain);

		assertThat(chain.getRequest()).isNotNull();
	}

}
