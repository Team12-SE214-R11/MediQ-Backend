package com.mediq.content;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Image;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ImageRepository extends JpaRepository<Image, UUID> {
	long countByUploaderIdAndStatus(UUID uploaderId, Image.Status status);

	Optional<Image> findByIdAndUploaderIdAndStatus(UUID id, UUID uploaderId, Image.Status status);

	@Modifying
	@Query(value = """
			insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes)
			values (:id, :uploaderId, :originalKey, :displayKey, :thumbnailKey, :mimeType, :sizeBytes)
			""", nativeQuery = true)
	void insertPending(@Param("id") UUID id, @Param("uploaderId") UUID uploaderId,
			@Param("originalKey") String originalKey, @Param("displayKey") String displayKey,
			@Param("thumbnailKey") String thumbnailKey, @Param("mimeType") String mimeType,
			@Param("sizeBytes") long sizeBytes);

	@Query(value = """
			select image.* from images image
			where image.id = :id and image.deleted_at is null
			  and (image.status = 'CONFIRMED' or (image.status = 'DETACHED' and exists (
			    select 1 from revisions r
			    where r.content_type = image.owner_type and r.content_id = image.owner_id
			      and image.id = any(r.image_ids))))
			  and (
			    (image.owner_type = 'QUESTION' and exists (
			      select 1 from questions q where q.id = image.owner_id and q.status = 'ACTIVE'))
			    or (image.owner_type = 'ARTICLE' and exists (
			      select 1 from articles a where a.id = image.owner_id and a.status = 'ACTIVE'))
			    or (image.owner_type = 'COMMENT' and exists (
			      select 1 from comments c
			      left join questions q on q.id = c.question_id
			      left join articles a on a.id = c.article_id
			      where c.id = image.owner_id and c.status = 'ACTIVE'
			        and (q.status = 'ACTIVE' or a.status = 'ACTIVE')))
			  )
			""", nativeQuery = true)
	Optional<Image> findPublicImage(@Param("id") UUID id);

	@Query("""
			select image from Image image
			where image.ownerType = :ownerType and image.ownerId = :ownerId
			  and image.deletedAt is null
			""")
	List<Image> findByOwnerTypeAndOwnerId(@Param("ownerType") Image.OwnerType ownerType, @Param("ownerId") UUID ownerId);

	@Query(value = """
			select i.* from images i
			left join lateral (
				select r.image_ids from revisions r
				where r.content_type = 'COMMENT' and r.content_id = i.owner_id
				order by r.number desc limit 1
			) revision on true
			where i.owner_type = 'COMMENT' and i.owner_id in (:commentIds)
			  and i.status = 'CONFIRMED' and i.deleted_at is null
			order by i.owner_id, array_position(revision.image_ids, i.id) nulls last, i.uploaded_at, i.id
			""", nativeQuery = true)
	List<Image> findConfirmedForComments(@Param("commentIds") Collection<UUID> commentIds);

	@Query("""
			select i.id as id, i.originalKey as originalKey, i.displayKey as displayKey, i.thumbnailKey as thumbnailKey
			from Image i where i.id in :ids and i.uploaderId = :uploaderId
			  and i.status = com.mediq.content.entity.Image.Status.PENDING and i.ownerId is null
			""")
	List<PendingKeys> findPendingKeys(@Param("uploaderId") UUID uploaderId, @Param("ids") Collection<UUID> ids);

	interface PendingKeys {
		UUID getId();
		String getOriginalKey();
		String getDisplayKey();
		String getThumbnailKey();
	}

	/** Lock in a consistent order even when concurrent requests list the same images in reverse (NFR-06.14). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select image from Image image where image.id in :ids order by image.id")
	List<Image> lockAllByIdIn(@Param("ids") Collection<UUID> ids);

	@Query("""
			select image from Image image
			where image.ownerType = :ownerType and image.ownerId = :ownerId and image.status = :status
			""")
	List<Image> findByOwnerAndStatus(@Param("ownerType") Image.OwnerType ownerType, @Param("ownerId") UUID ownerId,
			@Param("status") Image.Status status);

	@Query("select image from Image image where image.id in :ids and image.status in :statuses")
	List<Image> findAllByIdInAndStatusIn(@Param("ids") Collection<UUID> ids,
			@Param("statuses") Collection<Image.Status> statuses);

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
			UPDATE images i SET status = 'ORPHANED' FROM due WHERE i.id = due.id AND i.status = 'PENDING'
			""", nativeQuery = true)
	int markExpiredPendingAsOrphaned(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

	/** Keyset order lets a scan move past failed images. Locked rows are retried by the next run. */
	@Query(value = """
			SELECT id, uploaded_at AS "uploadedAt", original_key AS "originalKey",
			       display_key AS "displayKey", thumbnail_key AS "thumbnailKey"
			  FROM images
			 WHERE status = 'ORPHANED' AND uploaded_at <= :startedAt
			   AND (CAST(:afterTime AS timestamptz) IS NULL OR (uploaded_at, id) > (:afterTime, :afterId))
			 ORDER BY uploaded_at, id
			 LIMIT :batchSize FOR UPDATE SKIP LOCKED
			""", nativeQuery = true)
	List<OrphanedImageProjection> findOrphanedBatch(@Param("startedAt") Instant startedAt,
			@Param("afterTime") Instant afterTime, @Param("afterId") UUID afterId, @Param("batchSize") int batchSize);

	/** Removes metadata only after all three objects have been purged. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from Image i where i.id in :ids and i.status = com.mediq.content.entity.Image.Status.ORPHANED")
	int deleteOrphanedByIds(@Param("ids") Collection<UUID> ids);

	/** Projection of orphaned image keys needed to purge all three MinIO variants. */
	interface OrphanedImageProjection {

		UUID getId();

		Instant getUploadedAt();

		String getOriginalKey();

		String getDisplayKey();

		String getThumbnailKey();

	}

}
