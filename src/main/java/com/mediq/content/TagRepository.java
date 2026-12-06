package com.mediq.content;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Tag;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link Tag} catalog persistence with explicit soft-delete filtering.
 */
public interface TagRepository extends JpaRepository<Tag, UUID> {

	/** Checks whether an active (non-deleted) tag already exists with the same name, case-insensitively. */
	boolean existsByNameIgnoreCaseAndDeletedAtIsNull(String name);

	/** Loads an active (non-deleted) tag by UUID. */
	Optional<Tag> findByIdAndDeletedAtIsNull(UUID id);

}
