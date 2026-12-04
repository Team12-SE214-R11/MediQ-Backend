package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.content.ImageRepository;
import com.mediq.content.entity.Image;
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
		insertQuestion(articleId, uploaderId);
		Image confirmed = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		Image detached = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		Image deleted = confirmImage(uploaderId, Image.OwnerType.ARTICLE, articleId);
		confirmImage(uploaderId, Image.OwnerType.QUESTION, articleId);
		confirmImage(uploaderId, Image.OwnerType.ARTICLE, insertArticle(uploaderId));

		sql.update("update images set status = 'DETACHED', detached_at = now() where id = ?", detached.getId());
		sql.update("update images set status = 'SOFT_DELETED', deleted_at = now() where id = ?", deleted.getId());
		entityManager.clear();

		assertThat(images.findByOwnerTypeAndOwnerId(Image.OwnerType.ARTICLE, articleId))
				.extracting(Image::getId).containsExactlyInAnyOrder(confirmed.getId(), detached.getId());
		assertThat(images.findById(detached.getId())).get().satisfies(image -> {
			assertThat(image.getStatus()).isEqualTo(Image.Status.DETACHED);
			assertThat(image.getDetachedAt()).isNotNull();
			assertThat(image.getUploadedAt()).isNotNull();
			assertThat(image.getOriginalKey()).isEqualTo(detached.getOriginalKey());
			assertThat(image.getSizeBytes()).isEqualTo(128L);
		});
	}

	@Test
	void findsLiveArticleRootsAndDirectRepliesInDescendingOrder() {
		UUID authorId = insertAccount();
		UUID articleId = insertArticle(authorId);
		insertQuestion(articleId, authorId);
		insertComment(LOW_ID, authorId, null, articleId, null, TIE_TIME);
		insertComment(HIGH_ID, authorId, null, articleId, null, TIE_TIME);
		UUID olderRoot = insertComment(UUID.randomUUID(), authorId, null, articleId, null, EARLIER);
		softDeleteComment(insertComment(UUID.randomUUID(), authorId, null, articleId, null, LATER));
		insertComment(UUID.randomUUID(), authorId, articleId, null, null, LATER);
		insertComment(UUID.randomUUID(), authorId, null, insertArticle(authorId), null, LATER);

		UUID firstReply = insertComment(UUID.randomUUID(), authorId, null, articleId, HIGH_ID, LATER);
		UUID earlierReply = insertComment(UUID.randomUUID(), authorId, null, articleId, HIGH_ID, EARLIER);
		softDeleteComment(insertComment(UUID.randomUUID(), authorId, null, articleId, HIGH_ID, LATER));
		insertComment(UUID.randomUUID(), authorId, null, articleId, LOW_ID, LATER);
		Comment nestedReply = comments.saveAndFlush(new Comment(authorId, null, articleId, firstReply, "Nested reply"));
		assertThat(nestedReply.getRootType()).isEqualTo(Comment.RootType.ARTICLE);
		assertThat(nestedReply.getRootId()).isEqualTo(articleId);
		assertThat(nestedReply.getCreatedAt()).isNotNull();
		entityManager.clear();

		assertThat(comments.findRootCommentsByArticleId(articleId, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(HIGH_ID, LOW_ID, olderRoot);
		assertThat(comments.findRootCommentsByArticleId(articleId, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(HIGH_ID);
		assertThat(comments.findRepliesByParentCommentId(HIGH_ID, Limit.of(10)))
				.extracting(Comment::getId).containsExactly(firstReply, earlierReply);
		assertThat(comments.findRepliesByParentCommentId(HIGH_ID, Limit.of(1)))
				.extracting(Comment::getId).containsExactly(firstReply);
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
	}

	@Test
	void persistsNotificationWithDatabaseGeneratedFields() {
		UUID recipientId = insertAccount();
		UUID actorId = insertAccount();
		UUID articleId = insertArticle(recipientId);
		UUID eventId = UUID.randomUUID();
		Notification notification = new Notification(recipientId, actorId, eventId,
				Notification.Type.COMMENT_ON_ARTICLE, "Article reply", "A reader commented",
				Notification.RelatedType.ARTICLE, articleId);
		entityManager.persist(notification);
		entityManager.flush();
		assertThat(notification.getId()).isNotNull();
		entityManager.clear();

		Notification stored = entityManager.find(Notification.class, notification.getId());
		assertThat(stored.getRecipientId()).isEqualTo(recipientId);
		assertThat(stored.getActorId()).isEqualTo(actorId);
		assertThat(stored.getEventId()).isEqualTo(eventId);
		assertThat(stored.getType()).isEqualTo(Notification.Type.COMMENT_ON_ARTICLE);
		assertThat(stored.getRelatedId()).isEqualTo(articleId);
		assertThat(stored.getRelatedType()).isEqualTo(Notification.RelatedType.ARTICLE);
		assertThat(stored.getStatus()).isEqualTo(Notification.Status.UNREAD);
		assertThat(stored.getCreatedAt()).isNotNull();
		assertThat(stored.getReadAt()).isNull();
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
		sql.update("update images set owner_type = ?, owner_id = ?, status = 'CONFIRMED' where id = ?",
				ownerType.name(), ownerId, image.getId());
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
		sql.update("""
				update comments set status = 'DELETED', delete_reason = 'USER_DELETED', deleted_at = now()
				where id = ?
				""", id);
	}

	private void insertBookmark(UUID id, UUID accountId, Bookmark.TargetType targetType, UUID targetId,
			Instant timestamp) {
		sql.update("insert into bookmarks (id, account_id, target_type, target_id, created_at) values (?, ?, ?, ?, ?)",
				id, accountId, targetType.name(), targetId, utc(timestamp));
	}

	private static OffsetDateTime utc(Instant timestamp) {
		return timestamp.atOffset(ZoneOffset.UTC);
	}
}
