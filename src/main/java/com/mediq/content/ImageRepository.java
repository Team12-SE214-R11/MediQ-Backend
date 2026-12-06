package com.mediq.content;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mediq.content.entity.Image;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ImageRepository extends JpaRepository<Image, UUID> {

	@Query("""
			select image from Image image
			where image.ownerType = :ownerType and image.ownerId = :ownerId
			  and image.deletedAt is null
			""")
	List<Image> findByOwnerTypeAndOwnerId(@Param("ownerType") Image.OwnerType ownerType, @Param("ownerId") UUID ownerId);

	/** Lists images in a given lifecycle status attached to a specific content owner, oldest-first. */
	List<Image> findByOwnerTypeAndOwnerIdAndStatusOrderByUploadedAtAscIdAsc(Image.OwnerType ownerType, UUID ownerId,
			Image.Status status);

	/** Marks expired {@code PENDING} images as {@code ORPHANED} using {@code FOR UPDATE SKIP LOCKED}. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(value = """
			WITH due AS (
			    SELECT id FROM images
			     WHERE status = 'PENDING' AND uploaded_at < :cutoff
			     ORDER BY uploaded_at, id
			     LIMIT :batchSize FOR UPDATE SKIP LOCKED
			)
			UPDATE images i SET status = 'ORPHANED' FROM due WHERE i.id = due.id
			""", nativeQuery = true)
	int markExpiredPendingAsOrphaned(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

	/** Fetches a batch of {@code ORPHANED} image object keys for MinIO purge. */
	@Query(value = """
			SELECT id AS id, original_key AS originalKey, display_key AS displayKey, thumbnail_key AS thumbnailKey
			  FROM images
			 WHERE status = 'ORPHANED'
			 ORDER BY uploaded_at, id
			 LIMIT :batchSize
			""", nativeQuery = true)
	List<OrphanedImageProjection> findOrphanedBatch(@Param("batchSize") int batchSize);

	/** Physically deletes {@code ORPHANED} image rows after their MinIO objects have been removed. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from Image i where i.id in :ids and i.status = com.mediq.content.entity.Image.Status.ORPHANED")
	int deleteOrphanedByIds(@Param("ids") Collection<UUID> ids);

	/** Projection of orphaned image keys needed to purge all three MinIO variants. */
	interface OrphanedImageProjection {

		UUID getId();

		String getOriginalKey();

		String getDisplayKey();

		String getThumbnailKey();

	}

}
