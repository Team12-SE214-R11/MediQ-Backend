package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies against real PostgreSQL that ShedLock acquires, blocks concurrent holders, and releases locks in {@code shedlock}.
 */
@SpringBootTest
class ShedLockIntegrationTest {

	private static final String TEST_LOCK_NAME = "IT_SHEDLOCK_TEST";

	@Autowired
	private LockProvider lockProvider;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@AfterEach
	void cleanUpLockRow() {
		jdbcTemplate.update("DELETE FROM shedlock WHERE name = ?", TEST_LOCK_NAME);
	}

	@Test
	void lockProviderAcquiresBlocksConcurrentHoldersAndReleasesLock() {
		Instant now = Instant.now();
		LockConfiguration firstConfig = new LockConfiguration(
			now, TEST_LOCK_NAME, Duration.ofMinutes(5), Duration.ZERO);

		Optional<SimpleLock> firstLock = lockProvider.lock(firstConfig);
		assertThat(firstLock).isPresent();

		Integer rowCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM shedlock WHERE name = ?", Integer.class, TEST_LOCK_NAME);
		assertThat(rowCount).isEqualTo(1);

		LockConfiguration competingConfig = new LockConfiguration(
			Instant.now(), TEST_LOCK_NAME, Duration.ofMinutes(5), Duration.ZERO);
		Optional<SimpleLock> competingLock = lockProvider.lock(competingConfig);
		assertThat(competingLock).isEmpty();

		firstLock.get().unlock();

		Optional<SimpleLock> reacquiredLock = lockProvider.lock(
			new LockConfiguration(Instant.now(), TEST_LOCK_NAME, Duration.ofMinutes(5), Duration.ZERO));
		assertThat(reacquiredLock).isPresent();
		reacquiredLock.get().unlock();
	}

}
