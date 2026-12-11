package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.RevisionItem;
import com.mediq.content.entity.Revision;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/revisions} (API-SOC-17): edit history of a question, article or comment. */
@RestController
@RequestMapping("/revisions")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class RevisionController {

	private final RevisionService revisionService;

	public RevisionController(RevisionService revisionService) {
		this.revisionService = revisionService;
	}

	@GetMapping
	public PaginationResponse<RevisionItem> list(@RequestParam Revision.ContentType targetType,
			@RequestParam UUID targetId, @Valid PageQuery query) {
		return revisionService.list(targetType, targetId, query);
	}

}
