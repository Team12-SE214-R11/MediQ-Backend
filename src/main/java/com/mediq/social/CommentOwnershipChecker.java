package com.mediq.social;

import java.util.Optional;
import java.util.UUID;

import com.mediq.security.OwnershipChecker;
import org.springframework.stereotype.Component;

@Component
class CommentOwnershipChecker implements OwnershipChecker {

	private final CommentRepository comments;

	CommentOwnershipChecker(CommentRepository comments) {
		this.comments = comments;
	}

	@Override
	public boolean supports(String targetType) {
		return "COMMENT".equals(targetType);
	}

	@Override
	public Optional<UUID> findOwnerId(UUID resourceId) {
		return comments.findActivePlacement(resourceId).map(CommentRepository.Placement::getAuthorId);
	}

}
