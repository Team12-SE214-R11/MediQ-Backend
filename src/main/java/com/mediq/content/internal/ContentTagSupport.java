package com.mediq.content.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
import com.mediq.content.TagRepository;
import com.mediq.content.entity.Tag;

import org.springframework.stereotype.Component;

/** Checks the tags of a question or article (BR-17). */
@Component
class ContentTagSupport {

	private final TagRepository tags;

	ContentTagSupport(TagRepository tags) {
		this.tags = tags;
	}

	/**
	 * Rejects a list that repeats an id; the contract declares {@code uniqueItems} for tags and images.
	 *
	 * @return the same ids, in order
	 */
	static List<UUID> requireDistinct(String field, List<UUID> ids) {
		Set<UUID> seen = new HashSet<>();
		for (int i = 0; i < ids.size(); i++) {
			if (!seen.add(ids.get(i))) {
				throw AppException.validation(field + "[" + i + "]", FieldErrorCode.INVALID_FORMAT,
						"Danh sách không được chứa phần tử trùng lặp.");
			}
		}
		return ids;
	}

	/**
	 * A tag must exist and be active, unless the content already carries it: a tag that an Admin deleted stays on the
	 * old content while the author keeps it, but cannot be added anew (BR-17).
	 *
	 * @throws AppException 422 {@code INVALID_TAG_ID} on {@code tagIds[i]}
	 */
	void requireAttachable(List<UUID> requested, Collection<UUID> alreadyAttached) {
		Map<UUID, Tag> found = tags.findAllById(new LinkedHashSet<>(requested))
			.stream()
			.collect(Collectors.toMap(Tag::getId, Function.identity()));
		List<FieldErrorItem> errors = new ArrayList<>();
		for (int i = 0; i < requested.size(); i++) {
			UUID id = requested.get(i);
			Tag tag = found.get(id);
			boolean kept = alreadyAttached.contains(id) && tag != null;
			if (tag == null || (!tag.isActive() && !kept)) {
				errors.add(FieldErrorItem.of("tagIds[" + i + "]", FieldErrorCode.INVALID_TAG_ID));
			}
		}
		if (!errors.isEmpty()) {
			throw AppException.validation(errors);
		}
	}

}
