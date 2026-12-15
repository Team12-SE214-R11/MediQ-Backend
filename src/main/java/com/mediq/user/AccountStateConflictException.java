package com.mediq.user;

/**
 * Thrown by {@link UserAccountService} when an account status transition violates its required precondition
 * (e.g., suspending an already suspended account or unsuspending an active account).
 */
public class AccountStateConflictException extends RuntimeException {

	private final ConflictKind kind;

	/** Creates an exception for the violated account state precondition. */
	public AccountStateConflictException(ConflictKind kind) {
		super("Account state conflict: " + kind);
		this.kind = kind;
	}

	/** Returns which state precondition failed. */
	public ConflictKind getKind() {
		return kind;
	}

	/** Account state conflict variants mapped by higher-layer moderation services. */
	public enum ConflictKind {
		ALREADY_SUSPENDED,
		NOT_SUSPENDED
	}

}
