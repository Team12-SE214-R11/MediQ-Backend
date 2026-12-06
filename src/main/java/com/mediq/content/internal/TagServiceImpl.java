package com.mediq.content.internal;

import java.time.Clock;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.content.TagAlreadyExistsException;
import com.mediq.content.TagRepository;
import com.mediq.content.TagService;
import com.mediq.content.entity.Tag;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link TagService} managing immutable specialty tag creation and soft deletion.
 */
@Service
public class TagServiceImpl implements TagService {

	private static final String ACTIVE_NAME_UNIQUE_INDEX = "uq_tags_name_active";

	private final TagRepository tagRepository;
	private final Clock clock;

	/** Creates the service backed by {@link TagRepository} and a UTC {@link Clock}. */
	public TagServiceImpl(TagRepository tagRepository, Clock clock) {
		this.tagRepository = tagRepository;
		this.clock = clock;
	}

	/** Creates and flushes a new active tag, translating concurrent unique index violations. */
	@Override
	@Transactional
	public TagView createTag(String name) {
		if (tagRepository.existsByNameIgnoreCaseAndDeletedAtIsNull(name)) {
			throw new TagAlreadyExistsException(name);
		}
		try {
			Tag saved = tagRepository.saveAndFlush(Tag.create(name, clock.instant()));
			return new TagView(saved.getId(), saved.getName());
		}
		catch (DataIntegrityViolationException ex) {
			if (isUniqueNameViolation(ex)) {
				throw new TagAlreadyExistsException(name);
			}
			throw ex;
		}
	}

	/** Soft-deletes an active tag, or throws 404 {@code NOT_FOUND} if absent or already deleted. */
	@Override
	@Transactional
	public void deleteTag(UUID tagId) {
		Tag tag = tagRepository.findByIdAndDeletedAtIsNull(tagId).orElseThrow(AppException::notFound);
		tag.markDeleted(clock.instant());
		tagRepository.saveAndFlush(tag);
	}

	private static boolean isUniqueNameViolation(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException cve && cve.getConstraintName() != null
					&& cve.getConstraintName().toLowerCase().contains(ACTIVE_NAME_UNIQUE_INDEX)) {
				return true;
			}
			if (cause.getMessage() != null && cause.getMessage().toLowerCase().contains(ACTIVE_NAME_UNIQUE_INDEX)) {
				return true;
			}
		}
		return false;
	}

}
