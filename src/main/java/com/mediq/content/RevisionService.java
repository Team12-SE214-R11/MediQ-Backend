package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.RevisionItem;
import com.mediq.content.entity.Revision;

/** Edit history of questions, articles and comments (API-SOC-17, BR-16). */
public interface RevisionService {

	/**
	 * Snapshots of one active content, newest first.
	 *
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} when the target is missing or deleted
	 */
	PaginationResponse<RevisionItem> list(Revision.ContentType targetType, UUID targetId, PageQuery query);

}
