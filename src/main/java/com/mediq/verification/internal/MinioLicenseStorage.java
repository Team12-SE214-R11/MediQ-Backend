package com.mediq.verification.internal;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collection;

import com.mediq.common.storage.StorageException;
import com.mediq.verification.LicenseStorage;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/** {@link LicenseStorage} backed by the {@code mediq-private} MinIO bucket, which has no public-read policy. */
@Component
class MinioLicenseStorage implements LicenseStorage {

	static final String PRIVATE_BUCKET = "mediq-private";

	private static final Logger log = LoggerFactory.getLogger(MinioLicenseStorage.class);

	private final MinioClient minioClient;

	MinioLicenseStorage(MinioClient minioClient) {
		this.minioClient = minioClient;
	}

	@Override
	public void put(String key, byte[] content, String contentType) {
		try {
			minioClient.putObject(PutObjectArgs.builder()
				.bucket(PRIVATE_BUCKET)
				.object(key)
				.stream(new ByteArrayInputStream(content), (long) content.length, -1L)
				.contentType(contentType)
				.build());
		}
		catch (Exception ex) {
			throw new StorageException("Could not store license object", ex);
		}
	}

	@Override
	public byte[] get(String key) {
		try (InputStream in = minioClient.getObject(GetObjectArgs.builder().bucket(PRIVATE_BUCKET).object(key).build())) {
			return in.readAllBytes();
		}
		catch (Exception ex) {
			throw new StorageException("Could not read license object", ex);
		}
	}

	@Override
	public void deleteQuietly(Collection<String> keys) {
		for (String key : keys) {
			try {
				minioClient.removeObject(RemoveObjectArgs.builder().bucket(PRIVATE_BUCKET).object(key).build());
			}
			catch (Exception ex) {
				// The key is a random UUID path and identifies no person.
				log.warn("Could not delete license object {}", key, ex);
			}
		}
	}

}
