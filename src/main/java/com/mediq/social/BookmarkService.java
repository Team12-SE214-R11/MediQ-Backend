package com.mediq.social;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ContentRootService;
import com.mediq.content.ContentRootService.Root;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.social.dto.BookmarkItem;
import com.mediq.social.dto.BookmarkRequest;
import com.mediq.social.dto.BookmarkState;
import com.mediq.social.entity.Bookmark;
import com.mediq.user.UserProfileService;
import com.mediq.user.dto.AuthorSummary;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookmarkService {

	private static final String DELETED_TITLE = "[Nội dung đã bị xoá]";

	private final BookmarkRepository bookmarks;
	private final ContentRootService roots;
	private final SocialActorAccess actors;
	private final UserProfileService profiles;

	public BookmarkService(BookmarkRepository bookmarks, ContentRootService roots, SocialActorAccess actors,
			UserProfileService profiles) {
		this.bookmarks = bookmarks;
		this.roots = roots;
		this.actors = actors;
		this.profiles = profiles;
	}

	@Transactional
	public BookmarkState setBookmark(UUID accountId, BookmarkRequest request) {
		actors.lockMember(accountId);
		RootType rootType = request.targetType();
		UUID targetId = request.targetId();
		Bookmark.TargetType targetType = Bookmark.TargetType.valueOf(rootType.name());
		if (request.bookmarked()) {
			roots.lockActive(rootType, targetId);
			bookmarks.insertIfAbsent(accountId, targetType.name(), targetId);
			Instant bookmarkedAt = bookmarks.findBookmarkedAt(accountId, targetType, targetId).orElseThrow();
			return new BookmarkState(rootType, targetId, true, bookmarkedAt);
		}
		if (bookmarks.deleteForTarget(accountId, targetType, targetId) == 0 && !roots.exists(rootType, targetId)) {
			throw AppException.notFound();
		}
		return new BookmarkState(rootType, targetId, false, null);
	}

	@Transactional(readOnly = true)
	public CursorPaginationResponse<BookmarkItem> listMyBookmarks(UUID accountId, CursorQuery query) {
		Limit limit = Limit.of(query.fetchSize());
		List<Bookmark> rows = query.after()
			.map(cursor -> bookmarks.findByAccountIdAfter(accountId, cursor.createdAt(), cursor.id(), limit))
			.orElseGet(() -> bookmarks.findByAccountIdOrderByCreatedAtDescIdDesc(accountId, limit));
		Map<RootType, Map<UUID, Root>> available = loadTargets(rows, query.size());
		List<UUID> authorIds = available.values().stream()
			.flatMap(targets -> targets.values().stream())
			.map(Root::authorId)
			.distinct()
			.toList();
		Map<UUID, AuthorSummary> authors = profiles.getAuthorSummaries(authorIds);
		return CursorPaginationResponse.of(rows, query, bookmark -> toItem(bookmark, available, authors),
				bookmark -> new Cursor(bookmark.getCreatedAt(), bookmark.getId()));
	}

	private Map<RootType, Map<UUID, Root>> loadTargets(List<Bookmark> bookmarks, int pageSize) {
		Map<RootType, List<UUID>> targetIds = bookmarks.stream().limit(pageSize)
			.collect(Collectors.groupingBy(BookmarkService::rootType,
					Collectors.mapping(Bookmark::getTargetId, Collectors.toList())));
		Map<RootType, Map<UUID, Root>> targets = new EnumMap<>(RootType.class);
		targetIds.forEach((type, ids) -> targets.put(type, roots.findActive(type, ids)));
		return targets;
	}

	private static BookmarkItem toItem(Bookmark bookmark, Map<RootType, Map<UUID, Root>> available,
			Map<UUID, AuthorSummary> authors) {
		RootType type = rootType(bookmark);
		UUID targetId = bookmark.getTargetId();
		Root root = available.get(type).get(targetId);
		if (root == null) {
			return new BookmarkItem(type, targetId, false, DELETED_TITLE, null, bookmark.getCreatedAt());
		}
		return new BookmarkItem(type, targetId, true, root.title(), authors.get(root.authorId()), bookmark.getCreatedAt());
	}

	private static RootType rootType(Bookmark bookmark) {
		return RootType.valueOf(bookmark.getTargetType().name());
	}

}
