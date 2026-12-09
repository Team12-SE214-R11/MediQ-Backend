package com.mediq.social;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/bookmarks")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class BookmarkController {

	@GetMapping
	public ResponseEntity<Void> listMyBookmarks() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

	@PutMapping
	public ResponseEntity<Void> toggleBookmark() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}

}
