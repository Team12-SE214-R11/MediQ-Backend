package com.mediq.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.audit.entity.AuditLog;
import com.mediq.audit.internal.AuditLogServiceImpl;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

class AuditLogServiceImplTest {

	private static final Instant FIXED_NOW = Instant.parse("2026-12-06T03:00:00Z");

	private final AuditLogRepository repository = mock(AuditLogRepository.class);
	private final AuditActorLookup actorLookup = mock(AuditActorLookup.class);
	private final AuditLogServiceImpl service = new AuditLogServiceImpl(repository, actorLookup,
			Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

	@Test
	void recordStripsSensitiveMetadataAndPersistsUpperSnakeCaseEntry() {
		UUID actorId = UUID.randomUUID();
		UUID targetId = UUID.randomUUID();
		UUID persistedId = UUID.randomUUID();

		when(repository.saveAndFlush(any(AuditLog.class))).thenAnswer(invocation -> {
			AuditLog arg = invocation.getArgument(0);
			ReflectionTestUtils.setField(arg, "id", persistedId);
			return arg;
		});

		UUID id = service.record(actorId, "SUSPEND", "ACCOUNT", targetId,
				Map.of("days", 7, "reason", "Spam", "email", "secret@example.test", "token", "raw-jwt"),
				"127.0.0.1");

		assertThat(id).isEqualTo(persistedId);
		ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
		verify(repository).saveAndFlush(captor.capture());

		AuditLog saved = captor.getValue();
		assertThat(saved.getAction()).isEqualTo("SUSPEND");
		assertThat(saved.getTargetType()).isEqualTo("ACCOUNT");
		assertThat(saved.getCreatedAt()).isEqualTo(FIXED_NOW);
		assertThat(saved.getMetadata()).containsOnlyKeys("days", "reason");
	}

	@Test
	void recordRejectsInvalidActionOrTargetTypeFormat() {
		UUID targetId = UUID.randomUUID();

		assertThatThrownBy(() -> service.record(null, "suspend", "ACCOUNT", targetId, Map.of(), null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.record(null, "SUSPEND", "account-1", targetId, Map.of(), null))
			.isInstanceOf(IllegalArgumentException.class);
		verify(repository, never()).saveAndFlush(any());
	}

	@Test
	void listAuditLogsMasksDeletedAndSystemActorsAndPreservesNonNullMetadata() {
		UUID adminId = UUID.randomUUID();
		UUID deletedUserId = UUID.randomUUID();
		UUID targetId = UUID.randomUUID();

		AuditLog adminEntry = AuditLog.record(adminId, "SUSPEND", "ACCOUNT", targetId, Map.of("days", 7), "10.0.0.1",
				FIXED_NOW);
		ReflectionTestUtils.setField(adminEntry, "id", UUID.randomUUID());

		AuditLog deletedActorEntry = AuditLog.record(deletedUserId, "DELETE_ACCOUNT", "ACCOUNT", deletedUserId, null,
				null, FIXED_NOW.minusSeconds(10));
		ReflectionTestUtils.setField(deletedActorEntry, "id", UUID.randomUUID());

		AuditLog systemEntry = AuditLog.record(null, "CONTENT_REMOVED", "QUESTION", targetId, Map.of(), null,
				FIXED_NOW.minusSeconds(20));
		ReflectionTestUtils.setField(systemEntry, "id", UUID.randomUUID());

		when(repository.findAll(any(Pageable.class)))
			.thenReturn(new PageImpl<>(List.of(adminEntry, deletedActorEntry, systemEntry), PageRequest.of(0, 20), 3));
		when(actorLookup.findActiveUsernamesByIds(List.of(adminId, deletedUserId)))
			.thenReturn(Map.of(adminId, "admin"));

		PaginationResponse<AuditLogSummary> page = service.listAuditLogs(new PageQuery(1, 20));

		assertThat(page.page()).isEqualTo(1);
		assertThat(page.size()).isEqualTo(20);
		assertThat(page.items()).hasSize(3);
		assertThat(page.items().get(0).actorUsername()).isEqualTo("admin");
		assertThat(page.items().get(1).actorUsername()).isNull();
		assertThat(page.items().get(1).metadata()).isEmpty();
		assertThat(page.items().get(2).actorId()).isNull();
		assertThat(page.items().get(2).actorUsername()).isNull();
		verify(repository, never()).saveAndFlush(any());
	}

	@Test
	void findTargetHistoryReturnsChronologicalEvents() {
		UUID adminId = UUID.randomUUID();
		UUID reportId = UUID.randomUUID();
		AuditLog first = AuditLog.record(adminId, "REPORT_REVIEW_STARTED", "REPORT", reportId,
				Map.of("fromStatus", "PENDING", "toStatus", "REVIEWING"), null, FIXED_NOW.minusSeconds(5));
		ReflectionTestUtils.setField(first, "id", UUID.randomUUID());

		when(repository.findByTargetTypeAndTargetIdOrderByCreatedAtAscIdAsc("REPORT", reportId))
			.thenReturn(List.of(first));
		when(actorLookup.findActiveUsernamesByIds(List.of(adminId))).thenReturn(Map.of(adminId, "admin"));

		List<AuditLogSummary> history = service.findTargetHistory("REPORT", reportId);

		assertThat(history).hasSize(1);
		assertThat(history.get(0).action()).isEqualTo("REPORT_REVIEW_STARTED");
		assertThat(history.get(0).actorUsername()).isEqualTo("admin");
	}

}
