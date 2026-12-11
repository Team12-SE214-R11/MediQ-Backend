package com.mediq.social;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.social.dto.VoteRequest;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.TargetType;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class VoteController {

	private final VoteService votes;

	public VoteController(VoteService votes) {
		this.votes = votes;
	}

	@PutMapping("/articles/{articleId}/vote")
	public VoteResponse voteArticle(@AuthenticationPrincipal Jwt jwt, @PathVariable("articleId") UUID articleId,
			@Valid @RequestBody VoteRequest request) {
		return vote(jwt, TargetType.ARTICLE, articleId, request);
	}

	@PutMapping("/comments/{commentId}/vote")
	public VoteResponse voteComment(@AuthenticationPrincipal Jwt jwt, @PathVariable("commentId") UUID commentId,
			@Valid @RequestBody VoteRequest request) {
		return vote(jwt, TargetType.COMMENT, commentId, request);
	}

	private VoteResponse vote(Jwt jwt, TargetType type, UUID id, VoteRequest request) {
		if (request.unknownField() != null) {
			throw AppException.validation(request.unknownField(), FieldErrorCode.INVALID_FORMAT);
		}
		return votes.setVote(UUID.fromString(jwt.getSubject()), type, id, request.state());
	}

}
