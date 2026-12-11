package com.mediq.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.minio.MinioClient;
import org.junit.jupiter.api.Test;

class MinioStorageAdapterTest {

	@Test
	void routesContentThroughTheGatewayEvenWhenAvatarsUseADifferentOrigin() {
		var storage = new MinioStorageAdapter(mock(MinioClient.class), "https://avatars.example.test/bucket",
				"https://api.example.test/media/");
		assertThat(storage.publicUrl("content/photo/display.png"))
			.isEqualTo("https://api.example.test/media/content/photo/display.png");
		assertThat(storage.publicUrl("avatars/photo/thumbnail.jpg"))
			.isEqualTo("https://avatars.example.test/bucket/avatars/photo/thumbnail.jpg");
	}

}
