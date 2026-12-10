package com.mediq.social;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.social.dto.CommentContentRequest;
import com.mediq.social.dto.CommentResponse;
import com.mediq.social.dto.CreateCommentRequest;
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

@RestController
@RequestMapping("/comments")
public class CommentController {

	private static final String MEMBER_WRITE_ACCESS = "hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')";

	private static final String COMMENT_READ_ACCESS = "hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')";

	private final CommentService comments;

	public CommentController(CommentService comments) {
		this.comments = comments;
	}

	@GetMapping
	@PreAuthorize(COMMENT_READ_ACCESS)
	public CursorPaginationResponse<CommentResponse> listRootComments(@AuthenticationPrincipal Jwt jwt,
			@RequestParam("rootType") RootType rootType, @RequestParam("rootId") UUID rootId, @Valid CursorQuery query) {
		return comments.listRootComments(rootType, rootId, voter(jwt), query);
	}

	@PostMapping
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<CommentResponse> createComment(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody CreateCommentRequest request) {
		request.validateAllowedFields();
		return ResponseEntity.status(HttpStatus.CREATED).body(comments.create(accountId(jwt), request.rootType(),
				request.rootId(), request.content(), request.imageIds()));
	}

	@GetMapping("/{commentId}/replies")
	@PreAuthorize(COMMENT_READ_ACCESS)
	public CursorPaginationResponse<CommentResponse> listCommentReplies(@AuthenticationPrincipal Jwt jwt,
			@PathVariable("commentId") UUID commentId, @Valid CursorQuery query) {
		return comments.listReplies(commentId, voter(jwt), query);
	}

	@PostMapping("/{commentId}/replies")
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<CommentResponse> replyToComment(@AuthenticationPrincipal Jwt jwt,
			@PathVariable("commentId") UUID commentId, @Valid @RequestBody CommentContentRequest request) {
		request.validateAllowedFields();
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(comments.reply(accountId(jwt), commentId, request.content(), request.imageIds()));
	}

	@PutMapping("/{commentId}")
	@PreAuthorize(MEMBER_WRITE_ACCESS + " and hasPermission(#commentId, 'COMMENT', 'WRITE')")
	public CommentResponse editComment(@AuthenticationPrincipal Jwt jwt, @PathVariable("commentId") UUID commentId,
			@Valid @RequestBody CommentContentRequest request) {
		request.validateAllowedFields();
		return comments.edit(accountId(jwt), commentId, request.content(), request.imageIds());
	}

	@DeleteMapping("/{commentId}")
	@PreAuthorize(MEMBER_WRITE_ACCESS + " and hasPermission(#commentId, 'COMMENT', 'WRITE')")
	public ResponseEntity<Void> deleteComment(@AuthenticationPrincipal Jwt jwt,
			@PathVariable("commentId") UUID commentId) {
		comments.delete(accountId(jwt), commentId);
		return ResponseEntity.noContent().build();
	}

	private static UUID voter(Jwt jwt) {
		return Role.ADMIN.name().equals(jwt.getClaimAsString(JwtTokenProvider.CLAIM_ROLE)) ? null : accountId(jwt);
	}

	private static UUID accountId(Jwt jwt) {
		return UUID.fromString(jwt.getSubject());
	}

}
