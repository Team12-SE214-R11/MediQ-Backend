package com.mediq.social;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.social.dto.BookmarkItem;
import com.mediq.social.dto.BookmarkRequest;
import com.mediq.social.dto.BookmarkState;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/bookmarks")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class BookmarkController {

	private final BookmarkService bookmarks;

	public BookmarkController(BookmarkService bookmarks) {
		this.bookmarks = bookmarks;
	}

	@GetMapping
	public CursorPaginationResponse<BookmarkItem> listMyBookmarks(@AuthenticationPrincipal Jwt jwt,
			@Valid CursorQuery query) {
		return bookmarks.listMyBookmarks(UUID.fromString(jwt.getSubject()), query);
	}

	@PutMapping
	public BookmarkState toggleBookmark(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BookmarkRequest request) {
		if (request.unknownField() != null) {
			throw AppException.validation(request.unknownField(), FieldErrorCode.INVALID_FORMAT);
		}
		return bookmarks.setBookmark(UUID.fromString(jwt.getSubject()), request);
	}

}
