package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.moderation.dto.CreateTagRequest;
import com.mediq.moderation.dto.TagSummary;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only tag management endpoints under {@code /api/v1/admin/tags} (API-ADM-14..15, UC-ADM-012..013).
 */
@RestController
@RequestMapping("/admin/tags")
@PreAuthorize("hasRole('ADMIN')")
public class AdminTagController {

	private final AdminTagService adminTagService;

	/** Creates the controller backed by {@link AdminTagService}. */
	public AdminTagController(AdminTagService adminTagService) {
		this.adminTagService = adminTagService;
	}

	/** Creates a new immutable specialty tag and returns 201 Created (API-ADM-14). */
	@PostMapping
	public ResponseEntity<TagSummary> createTag(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody CreateTagRequest request, HttpServletRequest httpRequest) {
		if (!request.unknownFieldNames().isEmpty()) {
			throw AppException.validation(request.unknownFieldNames().iterator().next(), FieldErrorCode.INVALID_FORMAT);
		}
		TagSummary created = adminTagService.createTag(UUID.fromString(jwt.getSubject()), request.getName(),
				httpRequest.getRemoteAddr());
		return ResponseEntity.status(HttpStatus.CREATED).body(created);
	}

	/** Soft-deletes an active specialty tag and returns 204 No Content (API-ADM-15). */
	@DeleteMapping("/{tagId}")
	public ResponseEntity<Void> deleteTag(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tagId,
			HttpServletRequest httpRequest) {
		adminTagService.deleteTag(UUID.fromString(jwt.getSubject()), tagId, httpRequest.getRemoteAddr());
		return ResponseEntity.noContent().build();
	}

}
