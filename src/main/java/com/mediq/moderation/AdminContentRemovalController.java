package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.moderation.dto.ContentRemovalRequest;
import com.mediq.moderation.dto.ContentRemovalResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only content cascade removal endpoint under {@code /api/v1/admin/content-removals} (API-ADM-09, UC-ADM-008).
 */
@RestController
@RequestMapping("/admin/content-removals")
@PreAuthorize("hasRole('ADMIN')")
public class AdminContentRemovalController {

	private final ContentRemovalService contentRemovalService;

	/** Creates the controller backed by {@link ContentRemovalService}. */
	public AdminContentRemovalController(ContentRemovalService contentRemovalService) {
		this.contentRemovalService = contentRemovalService;
	}

	/** Soft-deletes an {@code ACTIVE} question, article, or comment with cascade to replies and images (API-ADM-09). */
	@PostMapping
	public ContentRemovalResponse removeContent(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ContentRemovalRequest request, HttpServletRequest httpRequest) {
		if (!request.unknownFieldNames().isEmpty()) {
			throw AppException.validation(request.unknownFieldNames().iterator().next(), FieldErrorCode.INVALID_FORMAT);
		}
		return contentRemovalService.removeContent(UUID.fromString(jwt.getSubject()), request.getContentType(),
				request.getContentId(), request.getReason(), httpRequest.getRemoteAddr());
	}

}
