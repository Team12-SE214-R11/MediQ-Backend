package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.dto.ArticleDetail;
import com.mediq.content.dto.ArticleSummary;
import com.mediq.content.dto.SaveArticleRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Article endpoints under {@code /api/v1/articles} (API-SOC-06..10). Only a VERIFIED_DOCTOR writes (BR-06); ADMIN may
 * only read one article. The service checks the stored role again, so a revoked doctor's old token is refused.
 */
@RestController
@RequestMapping("/articles")
public class ArticleController {

	private final ArticleService articleService;

	public ArticleController(ArticleService articleService) {
		this.articleService = articleService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public CursorPaginationResponse<ArticleSummary> list(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) UUID tagId, @Valid CursorQuery query) {
		return articleService.list(UUID.fromString(jwt.getSubject()), tagId, query);
	}

	@PostMapping
	@PreAuthorize("hasRole('VERIFIED_DOCTOR')")
	public ResponseEntity<ArticleDetail> create(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody SaveArticleRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(articleService.create(UUID.fromString(jwt.getSubject()), request));
	}

	@GetMapping("/{articleId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public ArticleDetail get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID articleId) {
		return articleService.get(UUID.fromString(jwt.getSubject()), articleId);
	}

	@PutMapping("/{articleId}")
	@PreAuthorize("hasRole('VERIFIED_DOCTOR') and hasPermission(#articleId, 'ARTICLE', 'WRITE')")
	public ArticleDetail edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID articleId,
			@Valid @RequestBody SaveArticleRequest request) {
		return articleService.edit(UUID.fromString(jwt.getSubject()), articleId, request);
	}

	@DeleteMapping("/{articleId}")
	@PreAuthorize("hasRole('VERIFIED_DOCTOR') and hasPermission(#articleId, 'ARTICLE', 'DELETE')")
	public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID articleId) {
		articleService.delete(UUID.fromString(jwt.getSubject()), articleId);
		return ResponseEntity.noContent().build();
	}

}
