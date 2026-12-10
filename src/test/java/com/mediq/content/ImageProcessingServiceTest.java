package com.mediq.content;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.transaction.support.TransactionOperations;

class ImageProcessingServiceTest {

	private final ImageRepository images = mock(ImageRepository.class);
	private final UserAccountService accounts = mock(UserAccountService.class);
	private final StorageAdapter storage = mock(StorageAdapter.class);
	private final UUID uploaderId = UUID.randomUUID();
	private final ImageProcessingService service = new ImageProcessingService(images, accounts, storage,
			TransactionOperations.withoutTransaction());
	private byte[] original;

	@BeforeEach
	void setUp() throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB), "png", output);
		original = output.toByteArray();
	}

	@Test
	void removesPartiallyUploadedObjectsWhenMinioFails() {
		RuntimeException failure = new IllegalStateException("upload failed");
		doThrow(failure).when(storage).putPublic(endsWith("/display.png"), any(byte[].class), eq("image/png"));

		assertThatThrownBy(() -> service.upload(uploaderId, original)).isSameAs(failure);
		verify(storage).deletePublicPrefix(startsWith("content/"));
		verify(accounts, never()).lockActiveOrSuspendedById(uploaderId);
	}

	@Test
	void keepsObjectsIfMetadataExistsAfterAnAmbiguousWriteFailure() {
		RuntimeException failure = new IllegalStateException("database connection lost");
		when(accounts.lockActiveOrSuspendedById(uploaderId)).thenReturn(Optional.of(new AccountAuthView(uploaderId,
				"media@example.test", "media-test", "Media Test", Role.NORMAL_USER, AccountStatus.ACTIVE, true, null, null)));
		doThrow(failure).when(images).insertPending(any(), eq(uploaderId), anyString(), anyString(), anyString(),
				eq("image/png"), anyLong());
		when(images.existsById(any())).thenReturn(true);

		assertThatThrownBy(() -> service.upload(uploaderId, original)).isSameAs(failure);
		verify(images).existsById(any());
		verify(storage, never()).deletePublicPrefix(anyString());
	}

}
