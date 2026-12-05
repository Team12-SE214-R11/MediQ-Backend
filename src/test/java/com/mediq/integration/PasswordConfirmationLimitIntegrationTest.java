package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.user.AccountDeletionService;
import com.mediq.user.UserErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Real PostgreSQL and Redis: the sixth password attempt on {@code DELETE /users/me} is refused with 429 once five
 * wrong passwords were entered, while the sign-in lock columns stay untouched (issue #38).
 */
@SpringBootTest
class PasswordConfirmationLimitIntegrationTest {

	private static final String PASSWORD = "MediQ!Example2026";

	@Autowired
	private AccountDeletionService deletionService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate sql;

	@Autowired
	private StringRedisTemplate redis;

	private final List<UUID> accountIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		for (UUID id : accountIds) {
			redis.delete("mediq:rate:password-confirm:" + id);
		}
		sql.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
		try {
			for (UUID id : accountIds) {
				sql.update("DELETE FROM accounts WHERE id = ?", id);
			}
		}
		finally {
			sql.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
		}
	}

	@Test
	void sixthAttemptIsRefusedEvenWithTheRightPasswordAndSignInIsNotLocked() {
		UUID account = insertAccount();

		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> deletionService.deleteOwnAccount(account, "wrong-password"))
				.isInstanceOfSatisfying(AppException.class,
						ex -> assertThat(ex.getErrorCode()).isEqualTo(UserErrorCode.INVALID_PASSWORD));
		}

		assertThatThrownBy(() -> deletionService.deleteOwnAccount(account, PASSWORD))
			.isInstanceOfSatisfying(AppException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS);
				assertThat(((Number) ex.getDetails().get("retryAfterSeconds")).longValue()).isBetween(1L, 900L);
			});

		assertThat(sql.queryForObject("select status from accounts where id = ?", String.class, account))
			.isEqualTo("ACTIVE");
		assertThat(sql.queryForObject("select failed_login_count from accounts where id = ?", Integer.class, account))
			.isZero();
		assertThat(sql.queryForObject("select locked_until is null from accounts where id = ?", Boolean.class, account))
			.isTrue();
		assertThat(redis.getExpire("mediq:rate:password-confirm:" + account)).isBetween(1L, 900L);
	}

	@Test
	void anotherAccountIsNotAffected() {
		UUID blocked = insertAccount();
		UUID other = insertAccount();
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> deletionService.deleteOwnAccount(blocked, "wrong-password"))
				.isInstanceOf(AppException.class);
		}

		assertThatThrownBy(() -> deletionService.deleteOwnAccount(other, "wrong-password"))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(UserErrorCode.INVALID_PASSWORD));
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', ?)
				""", id, id + "@example.test", "limit." + id, passwordEncoder.encode(PASSWORD));
		accountIds.add(id);
		return id;
	}

}
