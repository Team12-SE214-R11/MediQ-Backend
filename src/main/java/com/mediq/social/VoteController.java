package com.mediq.social;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class VoteController {

	@PutMapping("/articles/{articleId}/vote")
	public ResponseEntity<Void> voteArticle(@PathVariable("articleId") UUID articleId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@PutMapping("/comments/{commentId}/vote")
	public ResponseEntity<Void> voteComment(@PathVariable("commentId") UUID commentId) {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

}
