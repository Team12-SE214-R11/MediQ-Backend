package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.dto.QuestionDetail;
import com.mediq.content.dto.QuestionSummary;
import com.mediq.content.dto.SaveQuestionRequest;

/** Questions (UC-SOC-001..004). */
public interface QuestionService {

	/** Feed of active questions, newest first; {@code tagId} narrows it to one tag (API-SOC-04). */
	CursorPaginationResponse<QuestionSummary> list(UUID viewerId, UUID tagId, CursorQuery query);

	/** One active question; a missing or deleted one is {@code 404 NOT_FOUND} (API-SOC-05, BR-11). */
	QuestionDetail get(UUID viewerId, UUID questionId);

	/** API-SOC-01: the question, its tags, revision 1 and the claimed images in one transaction. */
	QuestionDetail create(UUID authorId, SaveQuestionRequest request);

	/** API-SOC-02: author only, enforced at the controller by {@code hasPermission} ({@code NOT_OWNER}); writes a new revision and syncs tags and images. */
	QuestionDetail edit(UUID editorId, UUID questionId, SaveQuestionRequest request);

	/** API-SOC-03: author only; soft delete, cascaded to comments and images by the database. */
	void delete(UUID requesterId, UUID questionId);

}
