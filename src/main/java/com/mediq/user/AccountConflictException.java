package com.mediq.user;

/** Raised when registering an email or username already held by a non-deleted account . */
public class AccountConflictException extends RuntimeException {

	public enum ConflictField {
		EMAIL,
		USERNAME
	}

	private final ConflictField field;

	public AccountConflictException(ConflictField field) {
		super("Duplicate active account " + field);
		this.field = field;
	}

	public ConflictField getField() {
		return field;
	}

}
