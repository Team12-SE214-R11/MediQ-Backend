package com.mediq.common.storage;

import java.io.InputStream;
import java.util.Collection;

/**
 * Object storage used by feature modules (ADR-001, Component Diagram). Only the public bucket is exposed here:
 * avatars and content images. License images use a separate private-bucket adapter in the verification module.
 */
public interface StorageAdapter {

	/** Stores one object in the public bucket, replacing any object with the same key. */
	void putPublic(String key, byte[] content, String contentType);

	/** Opens an object using the backend's storage credentials. The caller must close the stream. */
	InputStream openPublic(String key);

	/** Removes every public object whose key starts with {@code prefix}. A prefix without objects is not an error. */
	void deletePublicPrefix(String prefix);

	/** Removes the specified public object keys; missing objects are treated as already deleted. */
	void deletePublicObjects(Collection<String> keys);

	/** Removes one object from the private bucket; missing objects are treated as already deleted (BR-33). */
	void deletePrivateObject(String key);

	/** Absolute URL of a public object, served through the media gateway (never the MinIO address, NFR-04.12). */
	String publicUrl(String key);

}
