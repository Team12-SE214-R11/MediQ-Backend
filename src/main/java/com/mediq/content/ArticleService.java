package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.dto.ArticleDetail;
import com.mediq.content.dto.ArticleSummary;
import com.mediq.content.dto.SaveArticleRequest;

/** Doctor articles (UC-SOC-005..008). Writing needs the VERIFIED_DOCTOR role at the moment of saving (BR-06). */
public interface ArticleService {

	/** Feed of active articles, newest first; {@code tagId} narrows it to one tag (API-SOC-09). */
	CursorPaginationResponse<ArticleSummary> list(UUID viewerId, UUID tagId, CursorQuery query);

	/**
	 * Active articles of one author, newest first, optionally narrowed by {@code tagId}. The caller has already
	 * checked that the author's Doctor Profile may be seen by the viewer; this does not.
	 */
	CursorPaginationResponse<ArticleSummary> listByAuthor(UUID viewerId, UUID authorId, UUID tagId, CursorQuery query);

	/** One active article; a missing or deleted one is {@code 404 NOT_FOUND} (API-SOC-10, BR-11). */
	ArticleDetail get(UUID viewerId, UUID articleId);

	/** API-SOC-06: {@code 403 ROLE_NOT_ALLOWED} unless the caller is a verified doctor right now. */
	ArticleDetail create(UUID authorId, SaveArticleRequest request);

	/** API-SOC-07: verified doctor ({@code ROLE_NOT_ALLOWED}); author-only is enforced at the controller by {@code hasPermission} ({@code NOT_OWNER}). */
	ArticleDetail edit(UUID editorId, UUID articleId, SaveArticleRequest request);

	/** API-SOC-08: verified doctor and author; soft delete, cascaded to comments and images by the database. */
	void delete(UUID requesterId, UUID articleId);

}
