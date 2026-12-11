package com.mediq.content;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.SearchHit;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/search} (API-SOC-22): one search box over questions, articles, doctors and tags. */
@RestController
@RequestMapping("/search")
@Validated
public class SearchController {

	private final GlobalSearchService searchService;

	public SearchController(GlobalSearchService searchService) {
		this.searchService = searchService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public PaginationResponse<SearchHit> search(@RequestParam @NotBlank @Size(max = 200) String q,
			@RequestParam(defaultValue = "ALL") SearchCategory category, @Valid PageQuery query) {
		return searchService.search(q.strip(), category, query);
	}

}
