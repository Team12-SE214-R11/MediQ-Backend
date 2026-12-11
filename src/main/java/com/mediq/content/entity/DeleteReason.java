package com.mediq.content.entity;

/** Why a question or article was soft-deleted. Only these two values exist for a root content row. */
public enum DeleteReason {
	USER_DELETED,
	ADMIN_REMOVED
}
