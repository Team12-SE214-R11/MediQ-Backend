package com.mediq.content;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.TagItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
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

}
