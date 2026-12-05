package com.mediq.common.mail;

import com.mediq.common.mail.entity.EmailOutbox;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mail.MailSendException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class EmailOutboxServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");

	@Mock
	private EmailOutboxRepository repository;

	@Mock
	private MailAdapter mailAdapter;

	@Mock
	private ApplicationEventPublisher eventPublisher;

	@Mock
	private PlatformTransactionManager transactionManager;

	private EmailOutboxService service;

	@BeforeEach
	void setUp() {
		Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
		MailProperties properties = new MailProperties("no-reply@mediq.health", "https://mediq.test",
				new MailProperties.Outbox(Duration.ofSeconds(5), 20));
		service = new EmailOutboxService(repository, mailAdapter, properties, new EmailTemplateRenderer(),
				eventPublisher, clock, transactionManager);
	}

	@Test
	void enqueueVerificationEmailPersistsOutboxAndPublishesAfterCommitEvent() {
		UUID accountId = UUID.randomUUID();
		Instant expiresAt = NOW.plus(Duration.ofHours(24));
		when(repository.save(any(EmailOutbox.class))).thenAnswer(inv -> {
			EmailOutbox entity = inv.getArgument(0);
			ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
			return entity;
		});

		UUID outboxId = service.enqueueVerificationEmail(accountId, "duy@example.test", "Nguyễn <Duy>", "tok+1",
				expiresAt);

		ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
		verify(repository).save(captor.capture());
		EmailOutbox saved = captor.getValue();
		assertThat(saved.getStatus()).isEqualTo(EmailOutboxStatus.PENDING);
		assertThat(saved.getTemplate()).isEqualTo(MailTemplate.EMAIL_VERIFICATION);
		assertThat(saved.getPayload().get("verificationUrl"))
			.isEqualTo("https://mediq.test/verify-email?token=tok%2B1&email=duy%40example.test");
		verify(eventPublisher).publishEvent(new EmailEnqueuedEvent(outboxId));
	}

	@Test
	void dispatchSingleSendsEmailAndClearsPayloadOnSuccess() {
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		UUID outboxId = UUID.randomUUID();
		EmailOutbox entry = EmailOutbox.pending(UUID.randomUUID(), "duy@example.test", MailTemplate.EMAIL_VERIFICATION,
				Map.of("displayName", "Nguyễn <Duy>", "verificationUrl", "https://mediq.test/verify-email?token=abc",
						"token", "abc"),
				NOW, NOW.plus(Duration.ofHours(24)));
		ReflectionTestUtils.setField(entry, "id", outboxId);
		when(repository.claimPendingDispatch(eq(outboxId), eq(NOW), eq(NOW.plus(Duration.ofMinutes(2))))).thenReturn(1);
		when(repository.findById(outboxId)).thenReturn(Optional.of(entry));

		boolean sent = service.dispatchSingle(outboxId);

		assertThat(sent).isTrue();
		ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
		verify(mailAdapter).send(eq("duy@example.test"), eq("[MediQ] Xác minh địa chỉ email của bạn"),
				htmlCaptor.capture(), anyString());
		assertThat(htmlCaptor.getValue())
			.contains("Nguyễn &lt;Duy&gt;")
			.contains("Xác minh địa chỉ email")
			.doesNotContain("{{displayName}}")
			.doesNotContain("{{actionUrl}}")
			.doesNotContain("{{token}}");
		assertThat(entry.getStatus()).isEqualTo(EmailOutboxStatus.SENT);
		assertThat(entry.getSentAt()).isEqualTo(NOW);
		assertThat(entry.getPayload()).isEmpty();
	}

	@Test
	void dispatchSingleMarksExpiredWithoutSendingEmail() {
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		UUID outboxId = UUID.randomUUID();
		EmailOutbox entry = EmailOutbox.pending(UUID.randomUUID(), "duy@example.test", MailTemplate.EMAIL_VERIFICATION,
				Map.of("displayName", "Duy", "verificationUrl", "https://mediq.test/verify-email?token=abc", "token",
						"abc"),
				NOW.minus(Duration.ofHours(25)), NOW);
		ReflectionTestUtils.setField(entry, "id", outboxId);
		when(repository.claimPendingDispatch(eq(outboxId), eq(NOW), eq(NOW.plus(Duration.ofMinutes(2))))).thenReturn(1);
		when(repository.findById(outboxId)).thenReturn(Optional.of(entry));

		boolean sent = service.dispatchSingle(outboxId);

		assertThat(sent).isFalse();
		verify(mailAdapter, never()).send(anyString(), anyString(), anyString(), anyString());
		assertThat(entry.getStatus()).isEqualTo(EmailOutboxStatus.FAILED);
		assertThat(entry.getPayload()).isEmpty();
	}

	@Test
	void dispatchSingleSkipsWhenAnotherDispatcherAlreadyClaimedRow() {
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		UUID outboxId = UUID.randomUUID();
		when(repository.claimPendingDispatch(eq(outboxId), eq(NOW), eq(NOW.plus(Duration.ofMinutes(2))))).thenReturn(0);

		boolean sent = service.dispatchSingle(outboxId);

		assertThat(sent).isFalse();
		verify(repository, never()).findById(any());
		verify(mailAdapter, never()).send(anyString(), anyString(), anyString(), anyString());
	}

	@Test
	void dispatchSingleSchedulesRetryAndMarksFailedAtMaxAttempts() {
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		UUID outboxId = UUID.randomUUID();
		EmailOutbox entry = EmailOutbox.pending(UUID.randomUUID(), "duy@example.test", MailTemplate.EMAIL_VERIFICATION,
				Map.of("displayName", "Duy", "verificationUrl", "https://mediq.test/verify-email?token=abc", "token",
						"abc"),
				NOW, NOW.plus(Duration.ofHours(24)));
		ReflectionTestUtils.setField(entry, "id", outboxId);
		when(repository.claimPendingDispatch(eq(outboxId), eq(NOW), eq(NOW.plus(Duration.ofMinutes(2))))).thenReturn(1);
		when(repository.findById(outboxId)).thenReturn(Optional.of(entry));
		doThrow(new MailSendException("SMTP down")).when(mailAdapter).send(anyString(), anyString(), anyString(),
				anyString());

		for (int attempt = 1; attempt <= 4; attempt++) {
			assertThat(service.dispatchSingle(outboxId)).isFalse();
			assertThat(entry.getStatus()).isEqualTo(EmailOutboxStatus.PENDING);
			assertThat(entry.getAttempts()).isEqualTo((short) attempt);
			assertThat(entry.getNextAttemptAt()).isAfter(NOW);
		}

		assertThat(service.dispatchSingle(outboxId)).isFalse();
		assertThat(entry.getStatus()).isEqualTo(EmailOutboxStatus.FAILED);
		assertThat(entry.getAttempts()).isEqualTo((short) 5);
		assertThat(entry.getPayload()).isEmpty();
	}

	@Test
	void rendersPasswordResetHtmlTemplateWithoutUnreplacedPlaceholders() {
		EmailTemplateRenderer renderer = new EmailTemplateRenderer();
		EmailOutbox entry = EmailOutbox.pending(UUID.randomUUID(), "duy@example.test", MailTemplate.PASSWORD_RESET,
				Map.of("displayName", "Nguyễn Duy", "resetUrl", "https://mediq.test/reset-password?token=xyz",
						"token", "xyz"),
				NOW, NOW.plus(Duration.ofMinutes(10)));

		EmailTemplateRenderer.RenderedEmail rendered = renderer.render(entry);

		assertThat(rendered.subject()).isEqualTo("[MediQ] Đặt lại mật khẩu tài khoản");
		assertThat(rendered.htmlBody())
			.contains("Nguyễn Duy")
			.contains("https://mediq.test/reset-password?token=xyz")
			.contains("xyz")
			.doesNotContain("{{displayName}}")
			.doesNotContain("{{actionUrl}}")
			.doesNotContain("{{token}}");
	}

}
