package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.content.TagRepository;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end integration test for {@code /api/v1/admin/accounts} and {@code /api/v1/admin/tags} against real
 * PostgreSQL and Redis (including trigger-driven session revocation, Redis cache miss fallback, and audit logging).
 */
@SpringBootTest(properties = "mediq.scheduling.enabled=false")
@AutoConfigureMockMvc
class AdminAccountAndTagIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private TagRepository tagRepository;

	@Autowired
	private AuditLogService auditLogService;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JsonMapper jsonMapper;

	private final List<UUID> createdAccountIds = new ArrayList<>();
	private final List<UUID> createdTagIds = new ArrayList<>();
	private final List<String> createdRedisKeys = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		if (!createdRedisKeys.isEmpty()) {
			redisTemplate.delete(createdRedisKeys);
			createdRedisKeys.clear();
		}
		for (UUID tagId : createdTagIds) {
			jdbcTemplate.update("DELETE FROM tags WHERE id = ?", tagId);
		}
		createdTagIds.clear();
		for (UUID accountId : createdAccountIds) {
			jdbcTemplate.update("DELETE FROM refresh_tokens WHERE account_id = ?", accountId);
			jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ? AND status <> 'DELETED'",
					accountId);
		}
		createdAccountIds.clear();
	}

	@Test
	void suspendImmediatelyRevokesTokensEvenAfterRedisLossAndUnsuspendPreservesCutoff() throws Exception {
		Account admin = findOrCreateAdmin();
		Account target = createAccount("usr_" + suffix(), Role.NORMAL_USER);
		Account deleted = createAccount("del_" + suffix(), Role.NORMAL_USER);
		jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ?", deleted.getId());

		String adminToken = jwtTokenProvider.issueAccessToken(admin.getId(), Role.ADMIN, "ACTIVE").token();
		String targetToken = jwtTokenProvider.issueAccessToken(target.getId(), Role.NORMAL_USER, "ACTIVE").token();

		// 1. Admin lists accounts: includes ADMIN (across pages if DB has seed/leftover rows), excludes DELETED
		MvcResult page1Result = mvc.perform(get("/api/v1/admin/accounts").header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[?(@.id=='" + target.getId() + "')]").exists())
			.andExpect(jsonPath("$.items[?(@.id=='" + deleted.getId() + "')]").doesNotExist())
			.andReturn();
		JsonNode page1Json = jsonMapper.readTree(page1Result.getResponse().getContentAsString());
		boolean adminListed = containsAccountId(page1Json, admin.getId());
		int totalPages = page1Json.path("totalPages").asInt(1);
		for (int page = 2; !adminListed && page <= totalPages; page++) {
			MvcResult nextResult = mvc.perform(get("/api/v1/admin/accounts")
				.param("page", String.valueOf(page))
				.header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.id=='" + deleted.getId() + "')]").doesNotExist())
				.andReturn();
			adminListed = containsAccountId(jsonMapper.readTree(nextResult.getResponse().getContentAsString()),
					admin.getId());
		}
		assertThat(adminListed).isTrue();

		// 2. Deleted account detail returns 404 NOT_FOUND
		mvc.perform(get("/api/v1/admin/accounts/{id}", deleted.getId()).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		// 3. Admin cannot suspend self -> 403 CANNOT_SUSPEND_SELF (BR-02)
		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", admin.getId())
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("CANNOT_SUSPEND_SELF"));

		// 4. Target token works before suspension
		mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + targetToken))
			.andExpect(status().isOk());

		// 5. Admin suspends target for 7 days with reason
		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", target.getId())
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7,\"reason\":\"Posting unverified medical claims\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(target.getId().toString()))
			.andExpect(jsonPath("$.status").value("SUSPENDED"))
			.andExpect(jsonPath("$.suspendedUntil").isNotEmpty());

		// 6. Target's pre-existing token is immediately rejected with 401 TOKEN_REVOKED
		mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + targetToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// 7. Even after Redis loses its cached state (cache miss falls back to DB), token stays 401 TOKEN_REVOKED
		redisTemplate.delete("mediq:token_valid_after:" + target.getId());
		mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + targetToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// 8. Re-suspending already suspended account returns 409 ACCOUNT_ALREADY_SUSPENDED
		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", target.getId())
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":null}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ACCOUNT_ALREADY_SUSPENDED"));

		// 9. Admin detail exposes suspensionReason while SUSPENDED
		mvc.perform(get("/api/v1/admin/accounts/{id}", target.getId()).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUSPENDED"))
			.andExpect(jsonPath("$.suspensionReason").value("Posting unverified medical claims"));

		// 10. Manual unsuspend reactivates account, clears suspensionReason, and writes UNSUSPEND audit log
		mvc.perform(post("/api/v1/admin/accounts/{id}/unsuspend", target.getId())
			.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.suspendedUntil").isEmpty());

		// 11. Pre-suspension token MUST still be rejected after unsuspend (BR-22)
		mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + targetToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// 12. Re-unsuspending active account returns 409 ACCOUNT_NOT_SUSPENDED
		mvc.perform(post("/api/v1/admin/accounts/{id}/unsuspend", target.getId())
			.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ACCOUNT_NOT_SUSPENDED"));

		List<AuditLogSummary> history = auditLogService.findTargetHistory("ACCOUNT", target.getId());
		assertThat(history).extracting(AuditLogSummary::action).containsExactly("SUSPEND", "UNSUSPEND");
		assertThat(history.get(0).metadata()).containsEntry("days", 7)
			.containsEntry("reason", "Posting unverified medical claims");
	}

	@Test
	void createsSoftDeletesAndRecreatesTagWithNewUuidAndAuditTrail() throws Exception {
		Account admin = findOrCreateAdmin();
		String adminToken = jwtTokenProvider.issueAccessToken(admin.getId(), Role.ADMIN, "ACTIVE").token();
		String tagName = "Cardiology " + suffix();

		MvcResult created = mvc.perform(post("/api/v1/admin/tags")
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"  " + tagName + "  \"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value(tagName))
			.andReturn();
		UUID firstTagId = UUID.fromString(readJson(created).get("id").asString());
		createdTagIds.add(firstTagId);

		// Case-insensitive duplicate active tag -> 409 TAG_ALREADY_EXISTS
		mvc.perform(post("/api/v1/admin/tags")
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"" + tagName.toLowerCase() + "\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("TAG_ALREADY_EXISTS"));

		// Soft-delete -> 204
		mvc.perform(delete("/api/v1/admin/tags/{id}", firstTagId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isNoContent());

		// Deleting again -> 404 NOT_FOUND
		mvc.perform(delete("/api/v1/admin/tags/{id}", firstTagId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		// Recreating same name after soft-delete yields a new UUID (UC-ADM-012)
		MvcResult recreated = mvc.perform(post("/api/v1/admin/tags")
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"" + tagName + "\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		UUID secondTagId = UUID.fromString(readJson(recreated).get("id").asString());
		createdTagIds.add(secondTagId);
		assertThat(secondTagId).isNotEqualTo(firstTagId);

		List<AuditLogSummary> firstHistory = auditLogService.findTargetHistory("TAG", firstTagId);
		assertThat(firstHistory).extracting(AuditLogSummary::action).containsExactly("CREATE_TAG", "DELETE_TAG");
		assertThat(tagRepository.findByIdAndDeletedAtIsNull(firstTagId)).isEmpty();
		assertThat(tagRepository.findByIdAndDeletedAtIsNull(secondTagId)).isPresent();
	}

	private Account findOrCreateAdmin() {
		return accountRepository.findFirstByRoleAndDeletedAtIsNull(Role.ADMIN).orElseGet(() -> {
			String username = "admin_" + suffix();
			Account admin = Account.createNormalUser(username + "@example.test", username, "Admin " + username,
					passwordEncoder.encode("MediQ@1234"), Instant.now());
			admin.markEmailVerified();
			Account saved = accountRepository.saveAndFlush(admin);
			jdbcTemplate.update("UPDATE accounts SET role = 'ADMIN' WHERE id = ?", saved.getId());
			return accountRepository.findByIdAndDeletedAtIsNull(saved.getId()).orElseThrow();
		});
	}

	private Account createAccount(String username, Role role) {
		Account account = Account.createNormalUser(username + "@example.test", username, "User " + username,
				"$2a$10$hash", Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		if (role != Role.NORMAL_USER) {
			jdbcTemplate.update("UPDATE accounts SET role = ? WHERE id = ?", role.name(), saved.getId());
		}
		createdAccountIds.add(saved.getId());
		createdRedisKeys.add("mediq:token_valid_after:" + saved.getId());
		return accountRepository.findByIdAndDeletedAtIsNull(saved.getId()).orElseThrow();
	}

	private JsonNode readJson(MvcResult result) throws Exception {
		return jsonMapper.readTree(result.getResponse().getContentAsString());
	}

	private static boolean containsAccountId(JsonNode body, UUID accountId) {
		String expected = accountId.toString();
		for (JsonNode item : body.path("items")) {
			if (expected.equals(item.path("id").asText())) {
				return true;
			}
		}
		return false;
	}

	private static String suffix() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

}
