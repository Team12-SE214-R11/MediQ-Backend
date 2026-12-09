package com.mediq.social;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/comments")
public class CommentController {

	private static final String MEMBER_WRITE_ACCESS = "hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')";

	@GetMapping
	public ResponseEntity<Void> listRootComments() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@PostMapping
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<Void> createComment() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@GetMapping("/{commentId}/replies")
	public ResponseEntity<Void> listCommentReplies(@PathVariable("commentId") UUID commentId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@PostMapping("/{commentId}/replies")
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<Void> replyToComment(@PathVariable("commentId") UUID commentId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@PutMapping("/{commentId}")
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<Void> editComment(@PathVariable("commentId") UUID commentId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@DeleteMapping("/{commentId}")
	@PreAuthorize(MEMBER_WRITE_ACCESS)
	public ResponseEntity<Void> deleteComment(@PathVariable("commentId") UUID commentId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

}
