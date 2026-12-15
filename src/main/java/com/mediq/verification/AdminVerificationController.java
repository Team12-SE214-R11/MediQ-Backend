package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.dto.ReviewDecision;
import com.mediq.verification.dto.ReviewReason;
import com.mediq.verification.internal.VerificationReviewService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin decisions on submitted doctor verification requests (API-DV-08..10). */
@RestController
@RequestMapping("/admin/verification-requests")
@PreAuthorize("hasRole('ADMIN')")
public class AdminVerificationController {

	private final VerificationReviewService reviews;

	public AdminVerificationController(VerificationReviewService reviews) {
		this.reviews = reviews;
	}

	@PostMapping("/{requestId}/approve")
	public ReviewDecision approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			HttpServletRequest request) {
		return reviews.approve(requestId, UUID.fromString(jwt.getSubject()), request.getRemoteAddr());
	}

	@PostMapping("/{requestId}/reject")
	public ReviewDecision reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			@Valid @RequestBody ReviewReason body, HttpServletRequest request) {
		return reviews.reject(requestId, UUID.fromString(jwt.getSubject()), body.reason(), request.getRemoteAddr());
	}

	@PostMapping("/{requestId}/revoke")
	public ReviewDecision revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			@Valid @RequestBody ReviewReason body, HttpServletRequest request) {
		return reviews.revoke(requestId, UUID.fromString(jwt.getSubject()), body.reason(), request.getRemoteAddr());
	}
}
