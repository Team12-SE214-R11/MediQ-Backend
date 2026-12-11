package com.mediq.content;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor;
import com.mediq.common.storage.ImageVariantProcessor.ProcessedImage;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.entity.Image;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class ImageProcessingService {

	private static final Logger log = LoggerFactory.getLogger(ImageProcessingService.class);
	private static final int MAX_PENDING_IMAGES = 20;
	private static final String CONTENT_PREFIX = "content/";

	private final ImageRepository images;
	private final UserAccountService accounts;
	private final StorageAdapter storage;
	private final TransactionOperations transactions;

	public ImageProcessingService(ImageRepository images, UserAccountService accounts, StorageAdapter storage,
			TransactionOperations transactions) {
		this.images = images;
		this.accounts = accounts;
		this.storage = storage;
		this.transactions = transactions;
	}

	/** Uploads the variants before locking the account and committing the PENDING metadata. */
	public UUID upload(UUID uploaderId, byte[] content) {
		checkQuota(uploaderId);
		ProcessedImage image = ImageVariantProcessor.processContent(content);
		UUID id = UUID.randomUUID();
		String prefix = CONTENT_PREFIX + id + "/";
		String extension = "." + image.type().extension();
		String mime = image.type().contentType();
		String originalKey = prefix + "original" + extension;
		String displayKey = prefix + "display" + extension;
		String thumbnailKey = prefix + "thumbnail" + extension;
		try {
			storage.putPublic(originalKey, image.original(), mime);
			storage.putPublic(displayKey, image.display(), mime);
			storage.putPublic(thumbnailKey, image.thumbnail(), mime);
		}
		catch (RuntimeException ex) {
			deleteFailedUpload(prefix, ex);
			throw ex;
		}
		try {
			transactions.executeWithoutResult(status -> {
				AccountAuthView account = accounts.lockActiveOrSuspendedById(uploaderId)
					.orElseThrow(() -> new AppException(CommonErrorCode.ROLE_NOT_ALLOWED));
				if (!isActiveMember(account)) {
					throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
				}
				checkQuota(uploaderId);
				images.insertPending(id, uploaderId, originalKey, displayKey, thumbnailKey, mime, image.original().length);
			});
		}
		catch (RuntimeException ex) {
			if (ex instanceof AppException || metadataAbsent(id, ex)) {
				deleteFailedUpload(prefix, ex);
			}
			throw ex;
		}
		return id;
	}

	/** Call after persisting the owner, within the same content transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void claimPending(UUID uploaderId, Image.OwnerType ownerType, UUID ownerId, Collection<UUID> imageIds) {
		if (imageIds.isEmpty()) {
			return;
		}
		Set<UUID> ids = Set.copyOf(imageIds);
		List<Image> locked = images.lockAllByIdIn(ids);
		if (locked.size() != ids.size() || locked.stream().anyMatch(image ->
				!image.getUploaderId().equals(uploaderId) || image.getStatus() != Image.Status.PENDING)) {
			throw AppException.validation("imageIds", FieldErrorCode.INVALID_IMAGE_ID);
		}
		locked.forEach(image -> image.confirm(ownerType, ownerId));
		images.flush();
	}

	ImageVariant pendingVariant(UUID uploaderId, UUID imageId, String variant) {
		Image image = images.findByIdAndUploaderIdAndStatus(imageId, uploaderId, Image.Status.PENDING)
			.orElseThrow(AppException::notFound);
		String key = switch (variant) {
			case "original" -> image.getOriginalKey();
			case "display" -> image.getDisplayKey();
			case "thumbnail" -> image.getThumbnailKey();
			default -> throw AppException.notFound();
		};
		return new ImageVariant(key, image.getMimeType());
	}

	ImageVariant publicVariant(UUID imageId, String filename) {
		Image image = images.findPublicImage(imageId).orElseThrow(AppException::notFound);
		String key = CONTENT_PREFIX + imageId + "/" + filename;
		if (!List.of(image.getOriginalKey(), image.getDisplayKey(), image.getThumbnailKey()).contains(key)) {
			throw AppException.notFound();
		}
		return new ImageVariant(key, image.getMimeType());
	}

	private void checkQuota(UUID uploaderId) {
		if (images.countByUploaderIdAndStatus(uploaderId, Image.Status.PENDING) >= MAX_PENDING_IMAGES) {
			throw AppException.validation("file", FieldErrorCode.TOO_MANY_PENDING_IMAGES);
		}
	}

	private static boolean isActiveMember(AccountAuthView account) {
		return account.status() == AccountStatus.ACTIVE && switch (account.role()) {
			case NORMAL_USER, VERIFIED_DOCTOR -> true;
			case ADMIN -> false;
		};
	}

	private boolean metadataAbsent(UUID imageId, RuntimeException uploadFailure) {
		try {
			return !images.existsById(imageId);
		}
		catch (RuntimeException ex) {
			uploadFailure.addSuppressed(ex);
			log.warn("Could not reconcile upload metadata for image {}", imageId);
			return false;
		}
	}

	private void deleteFailedUpload(String prefix, RuntimeException uploadFailure) {
		try {
			storage.deletePublicPrefix(prefix);
		}
		catch (RuntimeException ex) {
			uploadFailure.addSuppressed(ex);
			log.warn("Could not remove objects after failed image upload at {}", prefix);
		}
	}

	record ImageVariant(String key, String mimeType) {
	}

}
