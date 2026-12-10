package com.mediq.content;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Image;
import org.springframework.data.jpa.repository.JpaRepository;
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

	@Modifying(flushAutomatically = true)
	@Query(value = """
			update images set status = 'CONFIRMED', owner_type = :ownerType, owner_id = :ownerId
			where id = :id and uploader_id = :uploaderId and status = 'PENDING' and owner_id is null
			""", nativeQuery = true)
	int confirmPending(@Param("id") UUID id, @Param("uploaderId") UUID uploaderId,
			@Param("ownerType") String ownerType, @Param("ownerId") UUID ownerId);

	@Query(value = """
			select image.* from images image
			where image.id = :id and image.status = 'CONFIRMED' and image.deleted_at is null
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
}
