package com.mediq;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MediqBackendApplicationTests {

	@Autowired
	private MinioClient minioClient;

	@Autowired
	private StorageAdapter storage;

	@Value("${minio.endpoint}")
	private String minioEndpoint;

	@Test
	void allowsAnonymousAvatarReadsAndRequiresCredentialsForContentAndLicenses() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			checkAnonymousAccess(http, "mediq-public", "avatars", 200);
			checkAnonymousAccess(http, "mediq-public", "content", 403);
			checkAnonymousAccess(http, "mediq-private", "licenses", 403);
		}
	}

	@Test
	void readsContentWithBackendStorageCredentials() throws Exception {
		String prefix = "content/" + UUID.randomUUID() + "/";
		String key = prefix + "original.png";
		byte[] data = {1, 2, 3};
		storage.putPublic(key, data, "image/png");
		try (InputStream stream = storage.openPublic(key)) {
			assertThat(stream.readAllBytes()).isEqualTo(data);
		} finally {
			storage.deletePublicPrefix(prefix);
		}
	}

	private void checkAnonymousAccess(HttpClient http, String bucket, String prefix, int expectedReadStatus)
			throws Exception {
		String key = prefix + "/" + UUID.randomUUID() + "/original.png";
		URI uri = URI.create(minioEndpoint).resolve("/" + bucket + "/" + key);
		byte[] data = {1};
		minioClient.putObject(PutObjectArgs.builder()
				.bucket(bucket)
				.object(key)
				.stream(new ByteArrayInputStream(data), (long) data.length, -1L)
				.build());
		try {
			assertThat(send(http, uri, "GET", HttpRequest.BodyPublishers.noBody())).isEqualTo(expectedReadStatus);
			assertThat(send(http, uri, "HEAD", HttpRequest.BodyPublishers.noBody())).isEqualTo(expectedReadStatus);
			assertThat(send(http, uri, "PUT", HttpRequest.BodyPublishers.ofByteArray(data))).isEqualTo(403);
			assertThat(send(http, uri, "DELETE", HttpRequest.BodyPublishers.noBody())).isEqualTo(403);
		} finally {
			minioClient.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
		}
	}

	private int send(HttpClient http, URI uri, String method, HttpRequest.BodyPublisher body)
			throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(5))
				.method(method, body)
				.build();
		return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

}
