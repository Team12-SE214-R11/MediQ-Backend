package com.mediq.content.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.FieldErrorItem;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ImageRepository;
import com.mediq.content.entity.Image;

import org.springframework.stereotype.Component;

/** Attaches and detaches the images of a question, article or comment (BR-10, BR-21, NFR-06.14). */
@Component
class ContentImageSupport {

	private final ImageRepository images;
	private final StorageAdapter storage;

	ContentImageSupport(ImageRepository images, StorageAdapter storage) {
		this.images = images;
		this.storage = storage;
	}

	/**
	 * Makes {@code requested} the final image list of one content, in the caller's transaction. Images already attached
	 * stay; new ones must be the caller's {@code PENDING} images and become {@code CONFIRMED}; attached images missing
	 * from the list become {@code DETACHED} and stay available to the revision history.
	 *
	 * @param ownerId a persisted content id: the image row needs it as owner
	 * @throws AppException 422 {@code INVALID_IMAGE_ID} on {@code imageIds[i]} for an id that is unknown, someone
	 *         else's, or not {@code PENDING}
	 */
	void sync(Image.OwnerType ownerType, UUID ownerId, UUID actorId, List<UUID> requested) {
		List<Image> attached = images.findByOwnerAndStatus(ownerType, ownerId, Image.Status.CONFIRMED);
		Set<UUID> attachedIds = attached.stream().map(Image::getId).collect(Collectors.toSet());

		Set<UUID> toLock = new LinkedHashSet<>(requested);
		toLock.addAll(attachedIds);
		Map<UUID, Image> locked = toLock.isEmpty() ? Map.of()
				: images.lockAllByIdIn(toLock).stream().collect(Collectors.toMap(Image::getId, Function.identity()));

		List<FieldErrorItem> errors = new ArrayList<>();
		for (int i = 0; i < requested.size(); i++) {
			UUID id = requested.get(i);
			if (attachedIds.contains(id)) {
				continue;
			}
			Image image = locked.get(id);
			if (image == null || !image.getUploaderId().equals(actorId) || image.getStatus() != Image.Status.PENDING) {
				errors.add(FieldErrorItem.of("imageIds[" + i + "]", FieldErrorCode.INVALID_IMAGE_ID));
			}
		}
		if (!errors.isEmpty()) {
			throw AppException.validation(errors);
		}

		for (UUID id : requested) {
			if (!attachedIds.contains(id)) {
				locked.get(id).confirm(ownerType, ownerId);
			}
		}
		// Flush the confirmations first: Image.detach expects its row to be written already.
		images.flush();
		Instant now = Instant.now();
		for (Image image : attached) {
			if (!requested.contains(image.getId())) {
				image.detach(now);
			}
		}
		images.flush();
	}

	/** Public addresses of one image; the storage keys never leave the server (NFR-04.12). */
	ImageInfo toInfo(Image image) {
		return new ImageInfo(image.getId(), storage.publicUrl(image.getOriginalKey()),
				storage.publicUrl(image.getDisplayKey()), storage.publicUrl(image.getThumbnailKey()));
	}

}
