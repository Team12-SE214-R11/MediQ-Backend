package com.mediq.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import com.mediq.security.Role;
import com.mediq.user.DoctorBadgeLookup.DoctorBadge;
import com.mediq.user.dto.PublicProfile;
import com.mediq.user.entity.Account;
import com.mediq.user.internal.UserProfileServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class UserProfileServiceImplTest {

	private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
	private static final String MEDIA = "https://media.test/";

	@Mock
	private AccountRepository accountRepository;

	@Mock
	private StorageAdapter storage;

	@Mock
	private DoctorBadgeLookup doctorBadgeLookup;

	private UserProfileServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new UserProfileServiceImpl(accountRepository, storage, doctorBadgeLookup,
				TransactionOperations.withoutTransaction());
	}

	private void stubStorageUrls() {
		when(storage.publicUrl(anyString())).thenAnswer(call -> MEDIA + call.getArgument(0));
	}

	private Account member(Role role) {
		Account account = Account.createNormalUser("u@example.test", "nguyen_duy", "Nguyễn Duy", "hash", NOW);
		ReflectionTestUtils.setField(account, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(account, "role", role);
		return account;
	}

	private void found(Account account) {
		when(accountRepository.findByIdAndDeletedAtIsNull(account.getId())).thenReturn(Optional.of(account));
	}

	@Test
	void ownProfileHasNoAvatarAndNoBadgeForNormalUser() {
		Account account = member(Role.NORMAL_USER);
		found(account);
		when(doctorBadgeLookup.badgeOf(account.getId(), Role.NORMAL_USER)).thenReturn(new DoctorBadge(false, null));

		PublicProfile profile = service.getOwnProfile(account.getId());

		assertThat(profile.id()).isEqualTo(account.getId());
		assertThat(profile.username()).isEqualTo("nguyen_duy");
		assertThat(profile.displayName()).isEqualTo("Nguyễn Duy");
		assertThat(profile.avatarUrl()).isNull();
		assertThat(profile.bio()).isNull();
		assertThat(profile.verifiedDoctor()).isFalse();
		assertThat(profile.status()).isEqualTo(AccountStatus.ACTIVE);
		assertThat(profile.doctorProfileUrl()).isNull();
	}

	@Test
	void profileAvatarUrlIsTheThumbnailOfTheStoredPrefixAndBadgeComesFromTheLookup() {
		Account account = member(Role.VERIFIED_DOCTOR);
		account.replaceAvatarKey("avatars/264c9ae7-72d8-47ec-9c89-e28384963041/");
		found(account);
		stubStorageUrls();
		when(doctorBadgeLookup.badgeOf(account.getId(), Role.VERIFIED_DOCTOR))
			.thenReturn(new DoctorBadge(true, "/doctors/" + account.getId()));

		PublicProfile profile = service.getPublicProfile(account.getId());

		assertThat(profile.avatarUrl())
			.isEqualTo(MEDIA + "avatars/264c9ae7-72d8-47ec-9c89-e28384963041/thumbnail.jpg");
		assertThat(profile.verifiedDoctor()).isTrue();
		assertThat(profile.doctorProfileUrl()).isEqualTo("/doctors/" + account.getId());
	}

	@Test
	void suspendedMemberStillHasAPublicProfile() {
		Account account = member(Role.NORMAL_USER);
		account.suspend(null, "reason", NOW);
		found(account);
		when(doctorBadgeLookup.badgeOf(any(), any())).thenReturn(new DoctorBadge(false, null));

		assertThat(service.getPublicProfile(account.getId()).status()).isEqualTo(AccountStatus.SUSPENDED);
	}

	@Test
	void missingDeletedOrAdminTargetIsNotFound() {
		UUID unknown = UUID.randomUUID();
		when(accountRepository.findByIdAndDeletedAtIsNull(unknown)).thenReturn(Optional.empty());
		Account admin = member(Role.ADMIN);
		found(admin);

		for (UUID id : new UUID[] { unknown, admin.getId() }) {
			assertThatThrownBy(() -> service.getPublicProfile(id)).isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		}
	}

	@Test
	void adminProfileIsOnlyForAnAdminAndCarriesNoEmail() {
		Account admin = member(Role.ADMIN);
		Account user = member(Role.NORMAL_USER);
		found(admin);
		found(user);

		var profile = service.getAdminProfile(admin.getId());
		assertThat(profile.id()).isEqualTo(admin.getId());
		assertThat(profile.displayName()).isEqualTo("Nguyễn Duy");
		assertThatThrownBy(() -> service.getAdminProfile(user.getId())).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void updateChangesDisplayNameAndKeepsBioWhenBioIsNull() {
		Account account = member(Role.NORMAL_USER);
		account.changeBio("Giữ nguyên");
		found(account);
		when(accountRepository.save(account)).thenReturn(account);
		when(doctorBadgeLookup.badgeOf(any(), any())).thenReturn(new DoctorBadge(false, null));

		PublicProfile profile = service.updateOwnProfile(account.getId(), "Tên Mới", null);

		assertThat(profile.displayName()).isEqualTo("Tên Mới");
		assertThat(profile.bio()).isEqualTo("Giữ nguyên");
		assertThat(account.getUsername()).isEqualTo("nguyen_duy");
	}

	@Test
	void updateWithEmptyBioClearsIt() {
		Account account = member(Role.NORMAL_USER);
		account.changeBio("Cũ");
		found(account);
		when(accountRepository.save(account)).thenReturn(account);
		when(doctorBadgeLookup.badgeOf(any(), any())).thenReturn(new DoctorBadge(false, null));

		assertThat(service.updateOwnProfile(account.getId(), "Nguyễn Duy", "").bio()).isEmpty();
	}

	@Test
	void updateAvatarStoresThreeVariantsSwitchesTheKeyThenPurgesTheOldOnes() throws IOException {
		Account account = member(Role.NORMAL_USER);
		String oldPrefix = "avatars/" + UUID.randomUUID() + "/";
		account.replaceAvatarKey(oldPrefix);
		found(account);
		when(accountRepository.save(account)).thenReturn(account);
		stubStorageUrls();

		ImageInfo info = service.updateAvatar(account.getId(), png(800, 600));

		String newPrefix = "avatars/" + info.imageId() + "/";
		assertThat(account.getAvatarKey()).isEqualTo(newPrefix);
		assertThat(info.originalUrl()).isEqualTo(MEDIA + newPrefix + "original.png");
		assertThat(info.displayUrl()).isEqualTo(MEDIA + newPrefix + "display.jpg");
		assertThat(info.thumbnailUrl()).isEqualTo(MEDIA + newPrefix + "thumbnail.jpg");
		InOrder order = inOrder(storage, accountRepository);
		order.verify(storage).putPublic(eq(newPrefix + "original.png"), any(), eq("image/png"));
		order.verify(storage).putPublic(eq(newPrefix + "display.jpg"), any(), eq("image/jpeg"));
		order.verify(storage).putPublic(eq(newPrefix + "thumbnail.jpg"), any(), eq("image/jpeg"));
		order.verify(accountRepository).save(account);
		order.verify(storage).deletePublicPrefix(oldPrefix);
	}

	@Test
	void invalidImageChangesNothing() {
		assertThatThrownBy(() -> service.updateAvatar(UUID.randomUUID(), "not an image".getBytes()))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrors().get(0).code()).isEqualTo(FieldErrorCode.UNSUPPORTED_FILE_TYPE));

		verifyNoInteractions(storage, accountRepository);
	}

	@Test
	void failedDatabaseStepRemovesTheNewObjectsAndKeepsTheOldAvatar() throws IOException {
		Account account = member(Role.NORMAL_USER);
		String oldPrefix = "avatars/" + UUID.randomUUID() + "/";
		account.replaceAvatarKey(oldPrefix);
		found(account);
		when(accountRepository.save(account)).thenThrow(new IllegalStateException("db down"));

		assertThatThrownBy(() -> service.updateAvatar(account.getId(), png(100, 100)))
			.isInstanceOf(IllegalStateException.class);

		verify(storage).deletePublicPrefix(startsWith("avatars/"));
		verify(storage, never()).deletePublicPrefix(oldPrefix);
	}

	@Test
	void failedUploadRemovesWhatWasWrittenAndNeverTouchesTheAccount() throws IOException {
		doThrow(new StorageException("minio down", null)).when(storage).putPublic(anyString(), any(), anyString());

		assertThatThrownBy(() -> service.updateAvatar(UUID.randomUUID(), png(100, 100)))
			.isInstanceOf(StorageException.class);

		verify(storage).deletePublicPrefix(startsWith("avatars/"));
		verifyNoInteractions(accountRepository);
	}

	@Test
	void failedPurgeOfTheOldAvatarDoesNotFailTheRequest() throws IOException {
		Account account = member(Role.NORMAL_USER);
		account.replaceAvatarKey("avatars/" + UUID.randomUUID() + "/");
		found(account);
		when(accountRepository.save(account)).thenReturn(account);
		stubStorageUrls();
		doThrow(new StorageException("minio down", null)).when(storage).deletePublicPrefix(anyString());

		assertThat(service.updateAvatar(account.getId(), png(100, 100)).imageId()).isNotNull();
	}

	@Test
	void deleteAvatarClearsTheKeyAndPurgesTheOldObjects() {
		Account account = member(Role.NORMAL_USER);
		String prefix = "avatars/" + UUID.randomUUID() + "/";
		account.replaceAvatarKey(prefix);
		found(account);

		service.deleteAvatar(account.getId());

		assertThat(account.getAvatarKey()).isNull();
		verify(accountRepository).save(account);
		verify(storage).deletePublicPrefix(prefix);
	}

	@Test
	void deleteAvatarWithoutAvatarIsANoOp() {
		Account account = member(Role.NORMAL_USER);
		found(account);

		service.deleteAvatar(account.getId());

		verify(accountRepository, never()).save(any());
		verifyNoInteractions(storage);
	}

	private static byte[] png(int width, int height) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", bytes);
		return bytes.toByteArray();
	}

}
