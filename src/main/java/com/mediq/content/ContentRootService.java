package com.mediq.content;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.AppException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Content metadata and locks used by interactions on Questions and Articles. */
@Service
public class ContentRootService {

	private final ContentRootRepository roots;

	public ContentRootService(ContentRootRepository roots) {
		this.roots = roots;
	}

	public Root requireActive(RootType type, UUID id) {
		return roots.findActive(type, id).orElseThrow(AppException::notFound);
	}

	public Map<UUID, Root> findActive(RootType type, Collection<UUID> ids) {
		return ids.isEmpty() ? Map.of() : roots.findActive(type, ids);
	}

	/** Includes deleted roots, which still identify a bookmark the caller can remove. */
	public boolean exists(RootType type, UUID id) {
		return roots.exists(type, id);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Root lockActive(RootType type, UUID id) {
		return roots.lockActive(type, id).orElseThrow(AppException::notFound);
	}

	/** Call after locking the active Article in the same vote transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void incrementArticleScore(UUID id, int delta) {
		if (roots.incrementArticleScore(id, delta) != 1) {
			throw AppException.notFound();
		}
	}

	public enum RootType {
		QUESTION, ARTICLE
	}

	public record Root(UUID id, UUID authorId, String title) {
	}

}
