package com.mediq;

import static org.assertj.core.api.Assertions.assertThat;

import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MediqBackendApplicationTests {

	@Autowired
	private MinioClient minioClient;

	@Value("${minio.endpoint}")
	private String minioEndpoint;

	@Test
	void initializesMinioBucketsWithPublicReadOnlyAccess() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			checkAnonymousAccess(http, "mediq-public", 200);
			checkAnonymousAccess(http, "mediq-private", 403);
		}
	}

	private void checkAnonymousAccess(HttpClient http, String bucket, int expectedReadStatus)
			throws Exception {
		String key = "startup-test/" + UUID.randomUUID();
		URI uri = URI.create(minioEndpoint).resolve("/" + bucket + "/" + key);
		byte[] data = {1};
		minioClient.putObject(PutObjectArgs.builder()
				.bucket(bucket)
				.object(key)
				.stream(new ByteArrayInputStream(data), (long) data.length, -1L)
				.build());
		try {
			assertThat(send(http, uri, "GET", HttpRequest.BodyPublishers.noBody())).isEqualTo(expectedReadStatus);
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
