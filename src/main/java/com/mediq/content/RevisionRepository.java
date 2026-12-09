package com.mediq.content;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mediq.content.entity.Revision;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RevisionRepository extends JpaRepository<Revision, UUID> {

	Page<Revision> findByContentTypeAndContentId(Revision.ContentType contentType, UUID contentId, Pageable pageable);

	/** Highest revision number of one content; 0 when it has none yet. */
	@Query("select coalesce(max(r.number), 0) from Revision r where r.contentType = :type and r.contentId = :id")
	int findMaxNumber(@Param("type") Revision.ContentType type, @Param("id") UUID id);

	/**
	 * The newest revision of each given content. Its number is the revision count, and its image ids hold the images
	 * currently attached, in the author's order.
	 */
	@Query("""
			select r from Revision r
			where r.contentType = :type and r.contentId in :ids
			  and r.number = (select max(r2.number) from Revision r2
			                  where r2.contentType = r.contentType and r2.contentId = r.contentId)
			""")
	List<Revision> findLatest(@Param("type") Revision.ContentType type, @Param("ids") Collection<UUID> ids);

}
