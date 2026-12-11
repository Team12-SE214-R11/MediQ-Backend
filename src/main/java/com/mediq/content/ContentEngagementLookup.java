package com.mediq.content;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Per-viewer counters of questions and articles that live in {@code social} (comments, votes, bookmarks). {@code
 * content} sits below {@code social}, so it defines this interface and {@code social} implements it (code_conventions
 * 1, rule 3).
 */
public interface ContentEngagementLookup {

	enum Kind {
		QUESTION,
		ARTICLE
	}

	/**
	 * @param viewerId the caller; decides {@code myVote} and {@code bookmarked}
	 * @return one entry per requested id; an id without activity still has an entry with zeros
	 */
	Map<UUID, Engagement> engagementOf(Kind kind, Collection<UUID> contentIds, UUID viewerId);

	record Engagement(int commentCount, int upvoteCount, int downvoteCount, MyVote myVote, boolean bookmarked) {

		public static final Engagement NONE = new Engagement(0, 0, 0, MyVote.NONE, false);

		public int score() {
			return upvoteCount - downvoteCount;
		}

	}

}
