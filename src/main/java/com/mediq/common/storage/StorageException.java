package com.mediq.common.storage;

/** The object store failed. Unchecked so a surrounding transaction rolls back; the handler reports a 500. */
public class StorageException extends RuntimeException {

	public StorageException(String message, Throwable cause) {
		super(message, cause);
	}

}
