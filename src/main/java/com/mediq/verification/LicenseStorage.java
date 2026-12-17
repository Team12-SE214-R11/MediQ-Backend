package com.mediq.verification;

import java.util.Collection;

/**
 * Private bucket for license evidence (NFR-04.12, BR-33). Unlike avatars and content images, these objects have no
 * public address: no URL, key or bucket name is ever returned to a client.
 */
public interface LicenseStorage {

	/** Stores one object, replacing any object with the same key. */
	void put(String key, byte[] content, String contentType);

	/** Reads one object, for the authenticated download path only. */
	byte[] get(String key);

	/** Removes the objects, logging instead of throwing: used to undo an upload after a failed database step. */
	void deleteQuietly(Collection<String> keys);

}
