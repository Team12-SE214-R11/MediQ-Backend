package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.TagContentsResponse;
import com.mediq.content.dto.TagItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/tags} (API-SOC-11); the Tag Picker, tag browsing and the admin tag screen all use it. */
@RestController
@RequestMapping("/tags")
@Validated
public class TagController {

	private final TagService tagService;

	public TagController(TagService tagService) {
		this.tagService = tagService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public PaginationResponse<TagItem> list(@RequestParam(required = false) @Size(max = 100) String q,
			@Valid PageQuery query) {
		return tagService.list(q, query);
	}

	/** Everything filed under one specialty: questions and articles together, newest first (API-SOC-23). */
	@GetMapping("/{tagId}/contents")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public TagContentsResponse contents(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tagId,
			@RequestParam(defaultValue = "ALL") TagContentFilter contentType, @Valid CursorQuery query) {
		return tagService.contents(UUID.fromString(jwt.getSubject()), tagId, contentType, query);
	}

}
