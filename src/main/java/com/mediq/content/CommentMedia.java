package com.mediq.content;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.entity.Image;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Manages the images owned by a comment in the comment's write transaction. */
@Service
public class CommentMedia {
	private final ImageRepository images;
	private final ImageProcessingService processing;
	private final Clock clock;
	private final String mediaBase;

	public CommentMedia(ImageRepository images, ImageProcessingService processing, Clock clock,
			@Value("${mediq.storage.content-base-url}") String mediaBase) {
		this.images = images;
		this.processing = processing;
		this.clock = clock;
		this.mediaBase = mediaBase.endsWith("/") ? mediaBase : mediaBase + "/";
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void attach(UUID actorId, UUID commentId, List<UUID> imageIds) {
		processing.claimPending(actorId, Image.OwnerType.COMMENT, commentId, imageIds);
	}

	/** Obtains the final URLs before the comment insert. The later claim still verifies current state. */
	public List<ImageInfo> pending(UUID actorId, List<UUID> imageIds) {
		if (imageIds.isEmpty()) {
			return List.of();
		}
		Map<UUID, ImageInfo> byId = images.findPendingKeys(actorId, imageIds).stream().collect(Collectors.toMap(
				ImageRepository.PendingKeys::getId, image -> toImageInfo(image.getId(), image.getOriginalKey(),
						image.getDisplayKey(), image.getThumbnailKey())));
		return inRequestOrder(imageIds, byId);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public List<ImageInfo> edit(UUID actorId, UUID commentId, List<UUID> imageIds) {
		List<Image> previous = images.findConfirmedForComments(List.of(commentId));
		Set<UUID> keep = Set.copyOf(imageIds);
		Set<UUID> attached = previous.stream().map(Image::getId).collect(Collectors.toSet());
		List<UUID> added = imageIds.stream().filter(id -> !attached.contains(id)).toList();
		processing.claimPending(actorId, Image.OwnerType.COMMENT, commentId, added);
		var detachedAt = clock.instant();
		previous.stream().filter(image -> !keep.contains(image.getId())).forEach(image -> image.detach(detachedAt));
		if (imageIds.isEmpty()) {
			return List.of();
		}
		Map<UUID, ImageInfo> byId = list(commentId).stream()
			.collect(Collectors.toMap(ImageInfo::imageId, Function.identity()));
		return inRequestOrder(imageIds, byId);
	}

	public List<ImageInfo> list(UUID commentId) {
		return list(List.of(commentId)).getOrDefault(commentId, List.of());
	}

	public Map<UUID, List<ImageInfo>> list(Collection<UUID> commentIds) {
		if (commentIds.isEmpty()) {
			return Map.of();
		}
		return images.findConfirmedForComments(commentIds).stream().collect(
				Collectors.groupingBy(Image::getOwnerId, Collectors.mapping(this::toImageInfo, Collectors.toList())));
	}

	private static List<ImageInfo> inRequestOrder(List<UUID> imageIds, Map<UUID, ImageInfo> byId) {
		return imageIds.stream().map(id -> {
			ImageInfo info = byId.get(id);
			if (info == null) {
				throw AppException.validation("imageIds", FieldErrorCode.INVALID_IMAGE_ID);
			}
			return info;
		}).toList();
	}

	private ImageInfo toImageInfo(Image image) {
		return toImageInfo(image.getId(), image.getOriginalKey(), image.getDisplayKey(), image.getThumbnailKey());
	}

	private ImageInfo toImageInfo(UUID id, String original, String display, String thumbnail) {
		return new ImageInfo(id, mediaBase + original, mediaBase + display, mediaBase + thumbnail);
	}
}
