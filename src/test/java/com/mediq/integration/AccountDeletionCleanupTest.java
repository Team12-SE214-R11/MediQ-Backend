package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import com.mediq.user.entity.Account;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Checks, on a real PostgreSQL 16 with the Flyway V1 schema, what {@link Account#markDeleted} sets in motion: the
 * {@code chk_accounts_deleted_scrubbed} constraint and the BR-27 trigger that cleans Content/Social data in the same
 * transaction. {@code AccountDeletionServiceImplTest} mocks the repository and cannot see either of them.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class AccountDeletionCleanupTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private AccountRepository accounts;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate sql;

	@Test
	void deletingAnAccountScrubsItAndCleansItsContentAndSocialData() {
		UUID victim = insertAccount(true);
		UUID other = insertAccount(false);
		UUID articleId = insertArticle(other);

		UUID victimVote = insertVote(victim, articleId);
		UUID otherVote = insertVote(other, articleId);
		insertBookmark(victim, articleId);
		insertBookmark(other, articleId);
		insertNotification(victim, other);
		insertNotification(other, victim);
		UUID pendingImage = insertImage(victim);
		UUID otherImage = insertImage(other);
		entityManager.clear();

		Account account = accounts.findById(victim).orElseThrow();
		account.markDeleted(Instant.now());
		accounts.saveAndFlush(account);
		entityManager.clear();

		Account deleted = accounts.findById(victim).orElseThrow();
		assertThat(deleted.getStatus()).isEqualTo(AccountStatus.DELETED);
		assertThat(deleted.getDeletedAt()).isNotNull();
		assertThat(deleted.getEmail()).isNull();
		assertThat(deleted.getPasswordHash()).isNull();
		assertThat(deleted.getBio()).isNull();
		assertThat(deleted.getAvatarKey()).isNull();
		assertThat(deleted.getDisplayName()).isEqualTo(Account.DELETED_DISPLAY_NAME);
		assertThat(deleted.getUsername()).isEqualTo(Account.DELETED_USERNAME);

		// The vote stays and keeps counting toward the score, but no longer points at the person.
		assertThat(count("select count(*) from votes where id = ? and account_id is null", victimVote)).isEqualTo(1);
		assertThat(count("select count(*) from votes where id = ? and account_id = ?", otherVote, other)).isEqualTo(1);
		assertThat(count("select count(*) from bookmarks where account_id = ?", victim)).isZero();
		assertThat(count("select count(*) from bookmarks where account_id = ?", other)).isEqualTo(1);
		assertThat(count("select count(*) from notifications where recipient_id = ?", victim)).isZero();
		assertThat(count("select count(*) from notifications where recipient_id = ?", other)).isEqualTo(1);
		assertThat(count("select count(*) from images where id = ? and status = 'ORPHANED'", pendingImage))
				.isEqualTo(1);
		assertThat(count("select count(*) from images where id = ? and status = 'PENDING'", otherImage))
				.isEqualTo(1);
	}

	private long count(String query, Object... args) {
		return sql.queryForObject(query, Long.class, args);
	}

	private UUID insertAccount(boolean withPersonalData) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, bio, avatar_key)
				values (?, ?, ?, 'Synthetic user', 'unused-hash', ?, ?)
				""", id, id + "@example.test", "fixture." + id, withPersonalData ? "A short bio" : null,
				withPersonalData ? "avatars/" + id + "/" : null);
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

	private UUID insertVote(UUID accountId, UUID articleId) {
		UUID id = UUID.randomUUID();
		sql.update("insert into votes (id, account_id, target_type, target_id, state) values (?, ?, 'ARTICLE', ?, 'UPVOTE')",
				id, accountId, articleId);
		return id;
	}

	private void insertBookmark(UUID accountId, UUID articleId) {
		sql.update("insert into bookmarks (account_id, target_type, target_id) values (?, 'ARTICLE', ?)", accountId,
				articleId);
	}

	private void insertNotification(UUID recipientId, UUID actorId) {
		sql.update("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary)
				values (?, ?, ?, 'REPLY_TO_COMMENT', 'Example title', 'Example summary')
				""", recipientId, actorId, UUID.randomUUID());
	}

	private UUID insertImage(UUID uploaderId) {
		UUID id = UUID.randomUUID();
		String key = "fixture/" + id;
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes)
				values (?, ?, ?, ?, ?, 'image/png', 128)
				""", id, uploaderId, key + "/original", key + "/display", key + "/thumbnail");
		return id;
	}

}
