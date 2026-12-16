package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseFileService.Content;
import com.mediq.verification.LicenseStorage;
import com.mediq.verification.VerificationType;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.LicenseFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import org.springframework.test.util.ReflectionTestUtils;

/** The only read path of the private evidence (BR-33): every refusal looks the same, a 404. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LicenseFileServiceImplTest {

	private static final Instant NOW = Instant.parse("2026-12-16T03:00:00Z");

	private final UUID owner = UUID.randomUUID();
	private final UUID admin = UUID.randomUUID();
	private final UUID stranger = UUID.randomUUID();
	private final UUID fileId = UUID.randomUUID();
	private final UUID requestId = UUID.randomUUID();
	private final byte[] bytes = { 1, 2, 3 };

	@Mock
	private LicenseFileRepository licenseFiles;
	@Mock
	private DoctorVerificationRepository verifications;
	@Mock
	private UserAccountService userAccounts;
	@Mock
	private LicenseStorage storage;

	private LicenseUrlSigner signer;
	private LicenseFileServiceImpl service;
	private DoctorVerification request;
	private LicenseFile file;

	@BeforeEach
	void setUp() {
		Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
		signer = new LicenseUrlSigner(
				new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
				clock);
		service = new LicenseFileServiceImpl(licenseFiles, verifications, userAccounts, storage, signer,
				new LicenseFileViews(licenseFiles, signer, clock));

		request = new DoctorVerification(owner, VerificationType.NEW, "012345", "Tim mạch", "BS", "BV", (short) 2016,
				NOW, "v1.0");
		ReflectionTestUtils.setField(request, "id", requestId);
		file = new LicenseFile(requestId, "license/key.png", "cchn.png", "image/png", 3);
		ReflectionTestUtils.setField(file, "id", fileId);

		when(licenseFiles.findById(fileId)).thenReturn(Optional.of(file));
		when(verifications.findById(requestId)).thenReturn(Optional.of(request));
		when(storage.get("license/key.png")).thenReturn(bytes);
		accountIs(owner, Role.NORMAL_USER, AccountStatus.ACTIVE);
		accountIs(admin, Role.ADMIN, AccountStatus.ACTIVE);
		accountIs(stranger, Role.NORMAL_USER, AccountStatus.ACTIVE);
	}

	private void accountIs(UUID id, Role role, AccountStatus status) {
		when(userAccounts.findActiveOrSuspendedById(id)).thenReturn(Optional.of(
				new AccountAuthView(id, id + "@example.test", "u" + id.toString().substring(0, 8), "User", role, status,
						true, null, null)));
	}

	private long expires() {
		return NOW.getEpochSecond() + 300;
	}

	private Content read(UUID viewer, Role role) {
		return service.read(viewer, role, fileId, expires(), signer.sign(viewer, fileId, expires()));
	}

	private void assertNotFound(Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void theOwnerReadsTheFile() {
		Content content = read(owner, Role.NORMAL_USER);

		assertThat(content.bytes()).isEqualTo(bytes);
		assertThat(content.mimeType()).isEqualTo("image/png");
	}

	@Test
	void anAdminReadsAnyFile() {
		assertThat(read(admin, Role.ADMIN).bytes()).isEqualTo(bytes);
	}

	@Test
	void anotherMemberIsRefusedEvenWithAValidSignature() {
		assertNotFound(() -> read(stranger, Role.NORMAL_USER));
		verify(storage, never()).get(org.mockito.ArgumentMatchers.anyString());
	}

	@Test
	void aClaimedAdminRoleOfAnotherMemberIsNotEnoughWhenTheAddressWasMadeForSomeoneElse() {
		String signatureOfTheOwner = signer.sign(owner, fileId, expires());
		assertNotFound(() -> service.read(stranger, Role.ADMIN, fileId, expires(), signatureOfTheOwner));
	}

	@Test
	void aBadSignatureIsRefusedBeforeAnythingIsLoaded() {
		assertNotFound(() -> service.read(owner, Role.NORMAL_USER, fileId, expires(), "forged"));
		verifyNoInteractions(licenseFiles, verifications, storage);
	}

	@Test
	void anExpiredAddressIsRefused() {
		long past = NOW.getEpochSecond() - 1;
		assertNotFound(() -> service.read(owner, Role.NORMAL_USER, fileId, past, signer.sign(owner, fileId, past)));
		verifyNoInteractions(storage);
	}

	@Test
	void anUnknownFileOrRequestIsNotFound() {
		UUID other = UUID.randomUUID();
		when(licenseFiles.findById(other)).thenReturn(Optional.empty());
		assertNotFound(() -> service.read(owner, Role.NORMAL_USER, other, expires(), signer.sign(owner, other, expires())));

		when(verifications.findById(requestId)).thenReturn(Optional.empty());
		assertNotFound(() -> read(owner, Role.NORMAL_USER));
		verifyNoInteractions(storage);
	}

	@Test
	void aPurgedFileCannotBeRead() {
		ReflectionTestUtils.setField(file, "purgedAt", NOW.minusSeconds(60));
		assertNotFound(() -> read(owner, Role.NORMAL_USER));
		assertNotFound(() -> read(admin, Role.ADMIN));
		verifyNoInteractions(storage);
	}

	@Test
	void evidenceOfAnErasedIdentityOrPastItsRetentionDateCannotBeRead() {
		ReflectionTestUtils.setField(request, "licenseFilesPurgeAt", NOW.minusSeconds(1));
		assertNotFound(() -> read(admin, Role.ADMIN));

		ReflectionTestUtils.setField(request, "licenseFilesPurgeAt", null);
		ReflectionTestUtils.setField(request, "licenseFilesPurgeStartedAt", NOW.minusSeconds(1));
		assertNotFound(() -> read(admin, Role.ADMIN));

		ReflectionTestUtils.setField(request, "licenseFilesPurgeStartedAt", null);
		ReflectionTestUtils.setField(request, "identityPurgedAt", NOW.minusSeconds(1));
		assertNotFound(() -> read(owner, Role.NORMAL_USER));
		verifyNoInteractions(storage);
	}

	@Test
	void aSuspendedOrMissingViewerIsRefused() {
		accountIs(owner, Role.NORMAL_USER, AccountStatus.SUSPENDED);
		assertNotFound(() -> read(owner, Role.NORMAL_USER));

		when(userAccounts.findActiveOrSuspendedById(admin)).thenReturn(Optional.empty());
		assertNotFound(() -> read(admin, Role.ADMIN));
		verifyNoInteractions(storage);
	}

}
