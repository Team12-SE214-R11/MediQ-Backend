package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.content.ImageRepository;
import com.mediq.content.entity.Image;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.notification.entity.Notification;
import com.mediq.social.BookmarkRepository;
import com.mediq.social.CommentRepository;
import com.mediq.social.VoteRepository;
import com.mediq.social.entity.Bookmark;
import com.mediq.social.entity.Comment;
import com.mediq.social.entity.Vote;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class MediaSocialRepositoryTest {

	private static final Instant TIE_TIME = Instant.parse("2026-11-28T10:00:00.123456Z");
	private static final Instant EARLIER = TIE_TIME.minusSeconds(1);
	private static final Instant LATER = TIE_TIME.plusSeconds(1);
	// PostgreSQL orders UUIDs by unsigned byte value.
	private static final UUID LOW_ID = UUID.fromString("10000000-0000-4000-8000-000000000001");
	private static final UUID HIGH_ID = UUID.fromString("f0000000-0000-4000-8000-000000000001");
	private static final UUID LOW_REPLY_ID = UUID.fromString("10000000-0000-4000-8000-000000000002");
	private static final UUID HIGH_REPLY_ID = UUID.fromString("f0000000-0000-4000-8000-000000000002");

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private ImageRepository images;

	@Autowired
	private CommentRepository comments;

	@Autowired
	private VoteRepository votes;

	@Autowired
	private BookmarkRepository bookmarks;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate sql;

	@Test
	void findsLiveImagesByOwnerTypeAndId() {
		UUID uploaderId = insertAccount();
		UUID articleId = insertArticle(uploaderId);
		// Reuse the UUID to isolate the owner-type predicate from the owner-ID predicate.
		insertQuestion(articleId, uploaderId);
		Image confirmed = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		Image detached = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		Image deleted = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		confirmImage(uploaderId, Image.OwnerType.QUESTION, articleId);
		confirmImage(uploaderId, Image.OwnerType.ARTICLE, insertArticle(uploaderId));

		Instant transitionAt = transactionTime();
		detached.detach(transitionAt);
		deleted.softDelete(transitionAt);
		entityManager.flush();
		entityManager.clear();

		assertThat(images.findByOwnerTypeAndOwnerId(Image.OwnerType.ARTICLE, articleId))
				.extracting(Image::getId).containsExactlyInAnyOrder(confirmed.getId(), detached.getId());
		assertThat(images.findById(detached.getId())).get().satisfies(image -> {
			assertThat(image.getStatus()).isEqualTo(Image.Status.DETACHED);
			assertThat(image.getDetachedAt()).isEqualTo(transitionAt);
			assertThat(image.getUploadedAt()).isNotNull();
			assertThat(image.getOriginalKey()).isEqualTo(detached.getOriginalKey());
			assertThat(image.getSizeBytes()).isEqualTo(128L);
		});
		assertThat(images.findById(deleted.getId())).get().satisfies(image -> {
			assertThat(image.getStatus()).isEqualTo(Image.Status.SOFT_DELETED);
			assertThat(image.getDeletedAt()).isEqualTo(transitionAt);
		});
	}

	@Test
	void pagesLiveQuestionAndArticleRootsAndDirectRepliesOldestFirst() {
		UUID authorId = insertAccount();
		UUID articleId = insertArticle(authorId);
		insertQuestion(articleId, authorId);
		insertComment(LOW_ID, authorId, null, articleId, null, TIE_TIME);
		insertComment(HIGH_ID, authorId, null, articleId, null, TIE_TIME);
		UUID olderRoot = insertComment(UUID.randomUUID(), authorId, null, articleId, null, EARLIER);
		softDeleteComment(insertComment(UUID.randomUUID(), authorId, null, articleId, null, LATER));
		UUID questionRoot = insertComment(UUID.randomUUID(), authorId, articleId, null, null, LATER);
		insertComment(UUID.randomUUID(), authorId, null, insertArticle(authorId), null, LATER);

		insertComment(LOW_REPLY_ID, authorId, null, articleId, HIGH_ID, TIE_TIME);
		insertComment(HIGH_REPLY_ID, authorId, null, articleId, HIGH_ID, TIE_TIME);
		UUID earlierReply = insertComment(UUID.randomUUID(), authorId, null, articleId, HIGH_ID, EARLIER);
		softDeleteComment(insertComment(UUID.randomUUID(), authorId, null, articleId, HIGH_ID, LATER));
		insertComment(UUID.randomUUID(), authorId, null, articleId, LOW_ID, LATER);
		Comment nestedReply = comments.saveAndFlush(Comment.onArticle(authorId, articleId, LOW_REPLY_ID, "Nested reply"));
		assertThat(nestedReply.getRootType()).isEqualTo(Comment.RootType.ARTICLE);
		assertThat(nestedReply.getRootId()).isEqualTo(articleId);
		assertThat(nestedReply.getCreatedAt()).isNotNull();
		entityManager.clear();

		assertThat(comments.findRootCommentsByArticleId(articleId, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(olderRoot, LOW_ID, HIGH_ID);
		assertThat(comments.findRootCommentsByArticleId(articleId, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(olderRoot);
		assertThat(comments.findRootCommentsByQuestionId(articleId, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(questionRoot);
		assertThat(comments.findRootCommentsAfter(Comment.RootType.ARTICLE, articleId, EARLIER, olderRoot, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(LOW_ID);
		assertThat(comments.findRootCommentsAfter(Comment.RootType.ARTICLE, articleId, TIE_TIME, LOW_ID, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(HIGH_ID);
		assertThat(comments.findRootCommentsAfter(Comment.RootType.QUESTION, articleId, TIE_TIME, LOW_ID, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(questionRoot);
		assertThat(comments.findRepliesByParentCommentId(HIGH_ID, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(earlierReply, LOW_REPLY_ID, HIGH_REPLY_ID);
		assertThat(comments.findRepliesByParentCommentId(HIGH_ID, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(earlierReply);
		assertThat(comments.findRepliesByParentCommentIdAfter(HIGH_ID, EARLIER, earlierReply, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(LOW_REPLY_ID);
		assertThat(comments.findRepliesByParentCommentIdAfter(HIGH_ID, TIE_TIME, LOW_REPLY_ID, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(HIGH_REPLY_ID);
	}

	@Test
	void preservesCommentEditTimeOnScoreUpdatesAndRefreshesItOnContentEdits() {
		UUID authorId = insertAccount();
		UUID articleId = insertArticle(authorId);
		Comment comment = comments.saveAndFlush(Comment.onArticle(authorId, articleId, null, "Original text"));
		UUID commentId = comment.getId();
		assertThat(comment.getUpdatedAt()).isNull();

		assertThat(comments.incrementScore(commentId, 1)).isEqualTo(1);
		entityManager.refresh(comment);
		assertThat(comment.getScore()).isEqualTo(1);
		assertThat(comment.getUpdatedAt()).isNull();

		// now() is fixed within a PostgreSQL transaction, so seed an earlier timestamp for this assertion.
		sql.update("update comments set updated_at = ? where id = ?", utc(EARLIER), commentId);
		entityManager.refresh(comment);
		assertThat(comments.incrementScore(commentId, 2)).isEqualTo(1);
		entityManager.clear();
		comment = comments.findById(commentId).orElseThrow();
		assertThat(comment.getScore()).isEqualTo(3);
		assertThat(comment.getUpdatedAt()).isEqualTo(EARLIER);

		comment.setContent("Edited text");
		entityManager.flush();
		assertThat(comment.getUpdatedAt()).isEqualTo(transactionTime());
		entityManager.clear();
		Comment edited = comments.findById(commentId).orElseThrow();
		assertThat(edited.getContent()).isEqualTo("Edited text");
		assertThat(edited.getUpdatedAt()).isEqualTo(transactionTime());
	}

	@Test
	void softDeleteKeepsEditTimeBlocksEditsAndCascadesReasonsInDatabase() {
		UUID authorId = insertAccount();
		UUID articleId = insertArticle(authorId);
		UUID parent = insertComment(UUID.randomUUID(), authorId, null, articleId, null, EARLIER);
		UUID child = insertComment(UUID.randomUUID(), authorId, null, articleId, parent, EARLIER);
		UUID grandchild = insertComment(UUID.randomUUID(), authorId, null, articleId, child, EARLIER);
		UUID sibling = insertComment(UUID.randomUUID(), authorId, null, articleId, null, EARLIER);
		sql.update("update comments set updated_at = ? where id = ?", utc(EARLIER), parent);
		entityManager.clear();

		Instant deletedAt = transactionTime();
		comments.findById(parent).orElseThrow().softDelete(Comment.DeleteReason.USER_DELETED, deletedAt);
		entityManager.flush();
		entityManager.clear();

		Comment deletedParent = comments.findById(parent).orElseThrow();
		assertThat(deletedParent.getStatus()).isEqualTo(Comment.Status.DELETED);
		assertThat(deletedParent.getDeleteReason()).isEqualTo(Comment.DeleteReason.USER_DELETED);
		assertThat(deletedParent.getDeletedAt()).isEqualTo(deletedAt);
		assertThat(deletedParent.getUpdatedAt()).isEqualTo(EARLIER);
		for (UUID descendant : List.of(child, grandchild)) {
			Comment cascaded = comments.findById(descendant).orElseThrow();
			assertThat(cascaded.getStatus()).isEqualTo(Comment.Status.DELETED);
			assertThat(cascaded.getDeleteReason()).isEqualTo(Comment.DeleteReason.CASCADE_FROM_PARENT);
			assertThat(cascaded.getDeletedAt()).isEqualTo(deletedAt);
		}
		assertThat(comments.findById(sibling).orElseThrow().getStatus()).isEqualTo(Comment.Status.ACTIVE);
		assertThatThrownBy(() -> deletedParent.setContent("Edited after delete"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void rootDeletionCascadesDeleteReasonToCommentsInDatabase() {
		UUID authorId = insertAccount();
		UUID articleId = insertArticle(authorId);
		UUID root = insertComment(UUID.randomUUID(), authorId, null, articleId, null, EARLIER);
		UUID reply = insertComment(UUID.randomUUID(), authorId, null, articleId, root, EARLIER);
		UUID otherArticleComment = insertComment(UUID.randomUUID(), authorId, null, insertArticle(authorId), null,
				EARLIER);

		sql.update("update articles set status = 'DELETED', delete_reason = 'USER_DELETED', deleted_at = now() "
				+ "where id = ?", articleId);
		entityManager.clear();

		for (UUID id : List.of(root, reply)) {
			Comment cascaded = comments.findById(id).orElseThrow();
			assertThat(cascaded.getStatus()).isEqualTo(Comment.Status.DELETED);
			assertThat(cascaded.getDeleteReason()).isEqualTo(Comment.DeleteReason.CASCADE_FROM_ROOT);
			assertThat(cascaded.getDeletedAt()).isNotNull();
		}
		assertThat(comments.findById(otherArticleComment).orElseThrow().getStatus())
				.isEqualTo(Comment.Status.ACTIVE);
		assertThat(comments.findRootCommentsByArticleId(articleId, Limit.of(10))).isEmpty();
	}

	@Test
	void findsVoteByAccountTypeAndTargetAndIgnoresAnonymizedVotes() {
		UUID accountId = insertAccount();
		UUID anotherAccountId = insertAccount();
		UUID articleId = insertArticle(accountId);
		insertComment(articleId, accountId, null, articleId, null, TIE_TIME);
		UUID anotherArticleId = insertArticle(accountId);

		Vote articleVote = new Vote(accountId, Vote.TargetType.ARTICLE, articleId);
		articleVote.setState(Vote.State.UPVOTE);
		votes.save(articleVote);
		votes.save(new Vote(accountId, Vote.TargetType.COMMENT, articleId));
		votes.save(new Vote(anotherAccountId, Vote.TargetType.ARTICLE, articleId));
		votes.save(new Vote(accountId, Vote.TargetType.ARTICLE, anotherArticleId));
		votes.saveAndFlush(new Vote(null, Vote.TargetType.ARTICLE, articleId));
		entityManager.clear();

		assertThat(votes.findByAccountIdAndTargetTypeAndTargetId(accountId, Vote.TargetType.ARTICLE, articleId))
				.get().satisfies(vote -> {
					assertThat(vote.getId()).isEqualTo(articleVote.getId());
					assertThat(vote.getState()).isEqualTo(Vote.State.UPVOTE);
					assertThat(vote.getCreatedAt()).isNotNull();
				});
		assertThat(votes.findByAccountIdAndTargetTypeAndTargetId(accountId, Vote.TargetType.COMMENT, articleId))
				.get().extracting(Vote::getState).isEqualTo(Vote.State.NONE);
		assertThat(votes.findByAccountIdAndTargetTypeAndTargetId(anotherAccountId, Vote.TargetType.COMMENT, articleId))
				.isEmpty();
		assertThat(votes.findByAccountIdAndTargetTypeAndTargetId(null, Vote.TargetType.ARTICLE, articleId)).isEmpty();
	}

	@Test
	void refreshesVoteTimestampWhenStateChanges() {
		UUID accountId = insertAccount();
		UUID articleId = insertArticle(accountId);
		Vote vote = votes.saveAndFlush(new Vote(accountId, Vote.TargetType.ARTICLE, articleId));
		UUID voteId = vote.getId();
		assertThat(vote.getUpdatedAt()).isNull();
		sql.update("update votes set updated_at = ? where id = ?", utc(EARLIER), voteId);
		entityManager.refresh(vote);

		vote.setState(Vote.State.UPVOTE);
		entityManager.flush();
		assertThat(vote.getUpdatedAt()).isEqualTo(transactionTime());
		entityManager.clear();
		Vote stored = votes.findById(voteId).orElseThrow();
		assertThat(stored.getState()).isEqualTo(Vote.State.UPVOTE);
		assertThat(stored.getUpdatedAt()).isEqualTo(transactionTime());
	}

	@Test
	void pagesBookmarksWithStrictTimestampAndUuidCursor() {
		UUID accountId = insertAccount();
		UUID anotherAccountId = insertAccount();
		UUID articleId = insertArticle(accountId);
		insertQuestion(articleId, accountId);
		insertBookmark(LOW_ID, accountId, Bookmark.TargetType.ARTICLE, articleId, TIE_TIME);
		insertBookmark(HIGH_ID, accountId, Bookmark.TargetType.QUESTION, articleId, TIE_TIME);
		insertBookmark(UUID.randomUUID(), anotherAccountId, Bookmark.TargetType.ARTICLE, articleId, LATER);
		insertBookmark(UUID.randomUUID(), anotherAccountId, Bookmark.TargetType.QUESTION, articleId, EARLIER);
		Bookmark older = bookmarks.saveAndFlush(
				new Bookmark(accountId, Bookmark.TargetType.ARTICLE, insertArticle(accountId)));
		assertThat(older.getCreatedAt()).isNotNull();
		sql.update("update bookmarks set created_at = ? where id = ?", utc(EARLIER), older.getId());
		entityManager.clear();

		assertThat(bookmarks.findByAccountIdOrderByCreatedAtDescIdDesc(accountId, Limit.of(10)))
				.extracting(Bookmark::getId).containsExactly(HIGH_ID, LOW_ID, older.getId());
		List<Bookmark> firstPage = bookmarks.findByAccountIdOrderByCreatedAtDescIdDesc(accountId, Limit.of(1));
		assertThat(firstPage).hasSize(1);
		Bookmark first = firstPage.getFirst();
		assertThat(first.getId()).isEqualTo(HIGH_ID);
		assertThat(first.getCreatedAt()).isEqualTo(TIE_TIME);
		assertThat(bookmarks.findByAccountIdAfter(accountId, first.getCreatedAt(), first.getId(), Limit.of(1)))
				.extracting(Bookmark::getId).containsExactly(LOW_ID);
		assertThat(bookmarks.findByAccountIdAfter(accountId, TIE_TIME, LOW_ID, Limit.of(10)))
				.extracting(Bookmark::getId).containsExactly(older.getId());
		assertThat(bookmarks.findByAccountIdAfter(accountId, EARLIER, older.getId(), Limit.of(10))).isEmpty();
		assertThat(bookmarks.existsByAccountIdAndTargetTypeAndTargetId(accountId, Bookmark.TargetType.ARTICLE, articleId))
				.isTrue();
		assertThat(bookmarks.existsByAccountIdAndTargetTypeAndTargetId(anotherAccountId, Bookmark.TargetType.ARTICLE,
				older.getTargetId())).isFalse();
	}

	@Test
	void persistsNotificationAndPreservesFirstReadTime() {
		UUID recipientId = insertAccount();
		UUID actorId = insertAccount();
		UUID articleId = insertArticle(recipientId);
		UUID eventId = UUID.randomUUID();
		Notification notification = new Notification(recipientId, actorId, eventId,
				NotificationType.COMMENT_ON_ARTICLE, "Article reply", "A reader commented",
				NotificationRelatedType.ARTICLE, articleId);
		entityManager.persist(notification);
		entityManager.flush();
		assertThat(notification.getId()).isNotNull();
		entityManager.clear();

		Notification stored = entityManager.find(Notification.class, notification.getId());
		assertThat(stored.getRecipientId()).isEqualTo(recipientId);
		assertThat(stored.getActorId()).isEqualTo(actorId);
		assertThat(stored.getEventId()).isEqualTo(eventId);
		assertThat(stored.getType()).isEqualTo(NotificationType.COMMENT_ON_ARTICLE);
		assertThat(stored.getRelatedId()).isEqualTo(articleId);
		assertThat(stored.getRelatedType()).isEqualTo(NotificationRelatedType.ARTICLE);
		assertThat(stored.getStatus()).isEqualTo(Notification.Status.UNREAD);
		assertThat(stored.getCreatedAt()).isNotNull();
		assertThat(stored.getReadAt()).isNull();

		Instant firstReadAt = stored.getCreatedAt().plusSeconds(1);
		stored.markRead(firstReadAt);
		entityManager.flush();
		entityManager.clear();
		stored = entityManager.find(Notification.class, notification.getId());
		assertThat(stored.getStatus()).isEqualTo(Notification.Status.READ);
		assertThat(stored.getReadAt()).isEqualTo(firstReadAt);

		stored.markRead(firstReadAt.plusSeconds(1));
		entityManager.flush();
		entityManager.clear();
		assertThat(entityManager.find(Notification.class, notification.getId()).getReadAt()).isEqualTo(firstReadAt);
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "fixture." + id);
		return id;
	}

	private UUID insertArticle(UUID authorId) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into articles (id, author_id, title, body)
				values (?, ?, 'Example article', 'Example article text')
				""", id, authorId);
		return id;
	}

	private void insertQuestion(UUID id, UUID authorId) {
		sql.update("""
				insert into questions (id, author_id, title, body)
				values (?, ?, 'Example question', 'Example question text')
				""", id, authorId);
	}

	private Image confirmImage(UUID uploaderId, Image.OwnerType ownerType, UUID ownerId) {
		String key = "fixture/" + UUID.randomUUID();
		Image image = images.saveAndFlush(
				new Image(uploaderId, key + "/original", key + "/display", key + "/thumbnail", "image/png", 128L));
		assertThat(image.getStatus()).isEqualTo(Image.Status.PENDING);
		image.confirm(ownerType, ownerId);
		entityManager.flush();
		return image;
	}

	private UUID insertComment(UUID id, UUID authorId, UUID questionId, UUID articleId, UUID parentId, Instant timestamp) {
		sql.update("""
				insert into comments (id, author_id, question_id, article_id, parent_comment_id, content, created_at)
				values (?, ?, ?, ?, ?, 'Example comment', ?)
				""", id, authorId, questionId, articleId, parentId, utc(timestamp));
		return id;
	}

	private void softDeleteComment(UUID id) {
		Comment comment = comments.findById(id).orElseThrow();
		comment.softDelete(Comment.DeleteReason.USER_DELETED, transactionTime());
		entityManager.flush();
	}

	private void insertBookmark(UUID id, UUID accountId, Bookmark.TargetType targetType, UUID targetId,
			Instant timestamp) {
		sql.update("insert into bookmarks (id, account_id, target_type, target_id, created_at) values (?, ?, ?, ?, ?)",
				id, accountId, targetType.name(), targetId, utc(timestamp));
	}

	private static OffsetDateTime utc(Instant timestamp) {
		return timestamp.atOffset(ZoneOffset.UTC);
	}

	private Instant transactionTime() {
		return sql.queryForObject("select transaction_timestamp()", OffsetDateTime.class).toInstant();
	}
}
