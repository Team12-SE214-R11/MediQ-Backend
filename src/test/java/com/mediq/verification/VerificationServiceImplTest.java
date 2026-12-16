package com.mediq.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.PageQuery;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.AuthorLookup;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.dto.SubmissionResult;
import com.mediq.verification.dto.UploadedFile;
import com.mediq.verification.dto.VerificationSubmission;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.VerificationHistoryEntry;
import com.mediq.verification.internal.LicenseFileViews;
import com.mediq.verification.internal.VerificationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class VerificationServiceImplTest {

	private static final UUID ACCOUNT = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

	@Mock
	private DoctorVerificationRepository verifications;
	@Mock
	private LicenseFileRepository licenseFiles;
	@Mock
	private VerificationHistoryRepository history;
	@Mock
	private LicenseStorage storage;
	@Mock
	private UserAccountService userAccounts;
	@Mock
	private AuthorLookup authorLookup;
	@Mock
	private LicenseFileViews fileViews;

	private VerificationServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new VerificationServiceImpl(verifications, licenseFiles, history, storage, userAccounts,
				authorLookup, TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC), fileViews,
				"v1.0");
	}

	private static byte[] png() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
		return out.toByteArray();
	}

	private static VerificationSubmission valid() throws IOException {
		return new VerificationSubmission("012345/CCHN-1234", "Tim mạch", "Bác sĩ chuyên khoa I",
				"Bệnh viện Đại học Y Dược TP.HCM", 2016, true, List.of(new UploadedFile("cchn.png", png())));
	}

	private void accountIs(Role role, AccountStatus status) {
		when(userAccounts.findActiveOrSuspendedById(ACCOUNT)).thenReturn(Optional
			.of(new AccountAuthView(ACCOUNT, "a@example.test", "user", "User", role, status, true, null, null)));
	}

	@Test
	void aFirstSubmissionStoresFilesWritesTheRequestAndTheInitialHistory() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(verifications.saveAndFlush(any(DoctorVerification.class))).thenAnswer(invocation -> {
			DoctorVerification saved = invocation.getArgument(0);
			ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
			ReflectionTestUtils.setField(saved, "submittedAt", NOW);
			return saved;
		});

		SubmissionResult result = service.submit(ACCOUNT, VerificationType.NEW, valid());

		assertThat(result.status()).isEqualTo(VerificationStatus.PENDING);
		assertThat(result.type()).isEqualTo(VerificationType.NEW);
		assertThat(result.consentedAt()).isEqualTo(NOW);
		assertThat(result.consentVersion()).isEqualTo("v1.0");
		verify(storage).put(anyString(), any(byte[].class), anyString());
		ArgumentCaptor<VerificationHistoryEntry> entry = ArgumentCaptor.forClass(VerificationHistoryEntry.class);
		verify(history).save(entry.capture());
		assertThat(entry.getValue().getAction()).isEqualTo(HistoryAction.SUBMITTED);
		assertThat(entry.getValue().getFromStatus()).isNull();
		assertThat(entry.getValue().getToStatus()).isEqualTo(VerificationStatus.PENDING);
	}

	@Test
	void inputIsValidatedBeforeAnyFileIsStored() {
		VerificationSubmission bad = new VerificationSubmission(" ", "Tim mạch", "BS", "BV", 3000, false, List.of());

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.NEW, bad))
			.isInstanceOfSatisfying(AppException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED);
				assertThat(ex.getErrors()).extracting(e -> e.field() + ":" + e.code())
					.containsExactlyInAnyOrder("licenseNumber:" + FieldErrorCode.BLANK,
							"practiceStartYear:" + FieldErrorCode.OUT_OF_RANGE,
							"consentAccepted:" + FieldErrorCode.INVALID_FORMAT,
							"certificateFiles:" + FieldErrorCode.REQUIRED);
			});
		verifyNoInteractions(storage, verifications);
	}

	@Test
	void aFileThatIsNotAnImageIsRefusedEvenWithAnImageName() throws IOException {
		VerificationSubmission fake = new VerificationSubmission("1", "Tim mạch", "BS", "BV", 2016, true,
				List.of(new UploadedFile("cchn.png", "not an image".getBytes())));

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.NEW, fake))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrors()).extracting(e -> e.field() + ":" + e.code())
						.containsExactly("certificateFiles[0]:" + FieldErrorCode.UNSUPPORTED_FILE_TYPE));
		verifyNoInteractions(storage);
	}

	@Test
	void aSecondFirstSubmissionIsAlreadySubmitted() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(verifications.existsByAccountId(ACCOUNT)).thenReturn(true);

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.NEW, valid()))
			.isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode())
				.isEqualTo(VerificationErrorCode.VERIFICATION_ALREADY_SUBMITTED));
		verifyNoInteractions(storage);
	}

	@Test
	void aPendingRequestBlocksAnyNewSubmission() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(verifications.existsByAccountIdAndStatus(ACCOUNT, VerificationStatus.PENDING)).thenReturn(true);

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.RESUBMISSION, valid()))
			.isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode())
				.isEqualTo(VerificationErrorCode.VERIFICATION_ALREADY_PENDING));
	}

	@Test
	void resubmissionNeedsARejectedOrRevokedRequest() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(verifications.existsByAccountIdAndStatusIn(ACCOUNT,
				EnumSet.of(VerificationStatus.REJECTED, VerificationStatus.REVOKED)))
			.thenReturn(false);

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.RESUBMISSION, valid()))
			.isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode())
				.isEqualTo(VerificationErrorCode.RESUBMISSION_NOT_ALLOWED));
	}

	@Test
	void anUpdateIsOnlyForAVerifiedDoctorAndANewRequestOnlyForANormalUser() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.UPDATE, valid()))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@Test
	void aSuspendedAccountCannotSubmit() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.SUSPENDED);

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.NEW, valid()))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@Test
	void aFailedDatabaseStepRemovesTheUploadedFiles() throws IOException {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(verifications.saveAndFlush(any(DoctorVerification.class))).thenThrow(new IllegalStateException("db down"));

		assertThatThrownBy(() -> service.submit(ACCOUNT, VerificationType.NEW, valid()))
			.isInstanceOf(IllegalStateException.class);

		verify(storage).put(anyString(), any(byte[].class), anyString());
		verify(storage).deleteQuietly(any());
		verify(history, never()).save(any());
	}

	@Test
	void aMemberCannotReadSomeoneElsesHistory() {
		assertThatThrownBy(() -> service.getHistory(ACCOUNT, Role.VERIFIED_DOCTOR, UUID.randomUUID(),
				new PageQuery(1, 20)))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_OWNER));
		verifyNoInteractions(history);
	}

	@Test
	void theLicenseNumberIsMaskedToItsLastFourCharacters() {
		assertThat(VerificationServiceImpl.mask("012345/CCHN-1234")).isEqualTo("************1234");
		assertThat(VerificationServiceImpl.mask("1234")).isEqualTo("****");
		assertThat(VerificationServiceImpl.mask(null)).isNull();
	}

}
