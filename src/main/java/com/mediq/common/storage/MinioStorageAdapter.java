package com.mediq.common.storage;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.messages.Item;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** {@link StorageAdapter} backed by the {@code mediq-public} MinIO bucket. */
@Component
public class MinioStorageAdapter implements StorageAdapter {

	static final String PUBLIC_BUCKET = "mediq-public";
	static final String PRIVATE_BUCKET = "mediq-private";

	private final MinioClient minioClient;
	private final String publicBaseUrl;
	private final String contentBaseUrl;

	/**
	 * @param publicBaseUrl browser-facing base for avatars
	 * @param contentBaseUrl media gateway that checks the owner and lifecycle of content images
	 */
	public MinioStorageAdapter(MinioClient minioClient,
			@Value("${mediq.storage.public-base-url}") String publicBaseUrl,
			@Value("${mediq.storage.content-base-url}") String contentBaseUrl) {
		this.minioClient = minioClient;
		this.publicBaseUrl = withTrailingSlash(publicBaseUrl);
		this.contentBaseUrl = withTrailingSlash(contentBaseUrl);
	}

	private static String withTrailingSlash(String url) {
		return url.endsWith("/") ? url : url + "/";
	}

	@Override
	public void putPublic(String key, byte[] content, String contentType) {
		try {
			minioClient.putObject(PutObjectArgs.builder()
				.bucket(PUBLIC_BUCKET)
				.object(key)
				.stream(new ByteArrayInputStream(content), (long) content.length, -1L)
				.contentType(contentType)
				.build());
		}
		catch (Exception ex) {
			throw new StorageException("Could not store object " + key, ex);
		}
	}

	@Override
	public InputStream openPublic(String key) {
		try {
			return minioClient.getObject(GetObjectArgs.builder().bucket(PUBLIC_BUCKET).object(key).build());
		}
		catch (Exception ex) {
			throw new StorageException("Could not read object " + key, ex);
		}
	}

	@Override
	public void deletePublicPrefix(String prefix) {
		try {
			// Collect the names first so nothing is deleted while the listing is still being read.
			List<String> names = new ArrayList<>();
			for (Result<Item> result : minioClient.listObjects(
					ListObjectsArgs.builder().bucket(PUBLIC_BUCKET).prefix(prefix).recursive(true).build())) {
				names.add(result.get().objectName());
			}
			// A prefix holds at most a few objects (the variants of one image), so one call per object is enough.
			for (String name : names) {
				minioClient.removeObject(RemoveObjectArgs.builder().bucket(PUBLIC_BUCKET).object(name).build());
			}
		}
		catch (Exception ex) {
			throw new StorageException("Could not delete objects under " + prefix, ex);
		}
	}

	/** Removes exact object keys from the public bucket; absent keys succeed idempotently in MinIO. */
	@Override
	public void deletePublicObjects(Collection<String> keys) {
		if (keys == null || keys.isEmpty()) {
			return;
		}
		for (String key : keys) {
			removeObject(PUBLIC_BUCKET, key);
		}
	}

	/** Removes one object from the private bucket; absent keys succeed idempotently in MinIO (BR-33). */
	@Override
	public void deletePrivateObject(String key) {
		removeObject(PRIVATE_BUCKET, key);
	}

	private void removeObject(String bucket, String key) {
		if (key == null || key.isBlank()) {
			return;
		}
		try {
			minioClient.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
		}
		catch (Exception ex) {
			throw new StorageException("Could not delete object " + key + " from bucket " + bucket, ex);
		}
	}

	@Override
	public String publicUrl(String key) {
		return (key.startsWith("content/") ? contentBaseUrl : publicBaseUrl) + key;
	}

}
