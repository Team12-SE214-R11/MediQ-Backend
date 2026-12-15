package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import com.mediq.content.ImageCleanupService;
import com.mediq.content.ImageProcessingService;
import com.mediq.content.entity.Image;
import com.mediq.content.internal.ImageCleanupServiceImpl;
import com.mediq.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(properties = "mediq.scheduling.enabled=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Import({ ImageCleanupServiceImpl.class, ImageProcessingService.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class OrphanImageCleanupIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
	private static final Duration MAX_AGE = Duration.ofHours(1);

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private ImageCleanupService cleanup;
	@Autowired
	private ImageProcessingService processing;
	@Autowired
	private TransactionOperations transactions;
	@Autowired
	private JdbcTemplate sql;
	@MockitoBean
	private StorageAdapter storage;
	@MockitoBean
	private Clock clock;
	@MockitoBean
	private UserAccountService accounts;

	private UUID uploader;

	@BeforeEach
	void setUp() {
		when(clock.instant()).thenReturn(NOW);
		uploader = insertAccount();
	}

	@Test
	void expiresOnlyImagesOlderThanTheCutoffAndPurgesFreshOrphansOfDeletedAccounts() {
		Instant cutoff = NOW.minus(MAX_AGE);
		UUID expired = pending(uploader, cutoff.minusNanos(1_000));
		UUID atCutoff = pending(uploader, cutoff);
		UUID recent = pending(uploader, cutoff.plusNanos(1_000));
		UUID deletedAccount = insertAccount();
		UUID freshOrphan = pending(deletedAccount, NOW);
		sql.update("update accounts set status = 'DELETED' where id = ?", deletedAccount);
		assertThat(statuses(freshOrphan)).containsExactly("ORPHANED");

		assertThat(cleanup.cleanupOrphanedImages(MAX_AGE, 10)).isEqualTo(2);

		assertThat(statuses(expired)).isEmpty();
		assertThat(statuses(freshOrphan)).isEmpty();
		assertThat(statuses(atCutoff)).containsExactly("PENDING");
		assertThat(statuses(recent)).containsExactly("PENDING");
		verify(storage).deletePublicObjects(keys(expired));
		verify(storage).deletePublicObjects(keys(freshOrphan));
		verifyNoMoreInteractions(storage);
	}

	@Test
	void skipsAnInFlightClaimAndALockedOrphanWhilePurgingOtherRows() {
		UUID question = sql.queryForObject("""
				insert into questions (author_id, title, body) values (?, 'Question', 'Question body') returning id
				""", UUID.class, uploader);
		UUID claimed = pending(uploader, NOW.minusSeconds(7_200));
		UUID lockedOrphan = pending(uploader, NOW.minusSeconds(6_000));
		UUID available = pending(uploader, NOW.minusSeconds(5_000));
		sql.update("update images set status = 'ORPHANED' where id in (?, ?)", lockedOrphan, available);

		try (var worker = Executors.newSingleThreadExecutor()) {
			transactions.executeWithoutResult(status -> {
				processing.claimPending(uploader, Image.OwnerType.QUESTION, question, List.of(claimed));
				sql.queryForObject("select id from images where id = ? for update", UUID.class, lockedOrphan);
				var run = CompletableFuture.supplyAsync(() -> cleanup.cleanupOrphanedImages(MAX_AGE, 1), worker);
				assertThat(run.orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo(1);
				verify(storage, never()).deletePublicObjects(keys(claimed));
				verify(storage, never()).deletePublicObjects(keys(lockedOrphan));
			});
		}

		assertThat(statuses(available)).isEmpty();
		assertThat(statuses(claimed)).containsExactly("CONFIRMED");
		assertThat(statuses(lockedOrphan)).containsExactly("ORPHANED");
		assertThat(cleanup.cleanupOrphanedImages(MAX_AGE, 1)).isEqualTo(1);
		assertThat(statuses(lockedOrphan)).isEmpty();
		verify(storage).deletePublicObjects(keys(available));
		verify(storage).deletePublicObjects(keys(lockedOrphan));
		verifyNoMoreInteractions(storage);
	}

	@Test
	void continuesPastAFailedPageAndRetriesOnlyTheRemainingOrphan() {
		UUID first = pending(uploader, NOW.minusSeconds(7_200));
		UUID next = pending(uploader, NOW.minusSeconds(6_000));
		sql.update("update images set status = 'ORPHANED' where id in (?, ?)", first, next);
		doThrow(new StorageException("Synthetic storage failure", null)).doNothing()
			.when(storage).deletePublicObjects(keys(first));

		assertThat(cleanup.cleanupOrphanedImages(MAX_AGE, 1)).isEqualTo(1);
		assertThat(statuses(first)).containsExactly("ORPHANED");
		assertThat(statuses(next)).isEmpty();
		verify(storage).deletePublicObjects(keys(first));
		verify(storage).deletePublicObjects(keys(next));

		assertThat(cleanup.cleanupOrphanedImages(MAX_AGE, 1)).isEqualTo(1);
		assertThat(statuses(first)).isEmpty();
		verify(storage, times(2)).deletePublicObjects(keys(first));
		verifyNoMoreInteractions(storage);
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "purge." + id);
		return id;
	}

	private UUID pending(UUID account, Instant uploadedAt) {
		UUID id = UUID.randomUUID();
		var variants = keys(id);
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes, uploaded_at)
				values (?, ?, ?, ?, ?, 'image/png', 10, ?)
				""", id, account, variants.get(0), variants.get(1), variants.get(2), Timestamp.from(uploadedAt));
		return id;
	}

	private List<String> keys(UUID id) {
		String prefix = "content/" + id + "/";
		return List.of(prefix + "original.png", prefix + "display.png", prefix + "thumbnail.png");
	}

	private List<String> statuses(UUID id) {
		return sql.queryForList("select status from images where id = ?", String.class, id);
	}
}
