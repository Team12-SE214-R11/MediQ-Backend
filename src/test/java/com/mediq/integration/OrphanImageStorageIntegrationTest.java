package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.job.OrphanImageCleanupJob;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.Result;
import io.minio.messages.Item;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = "mediq.scheduling.enabled=false")
@Testcontainers
@DirtiesContext
class OrphanImageStorageIntegrationTest {

	// Job 1 scans the whole images table. Keep its database separate from other tests and dev services.
	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private OrphanImageCleanupJob job;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private StorageAdapter storage;
	@Autowired
	private MinioClient minio;

	@Test
	void scheduledJobDeletesExactVariantsAndFinishesAPartiallyPurgedImage() throws Exception {
		UUID uploader = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified)
				values (?, ?, ?, 'Cleanup test', 'unused-hash', true)
				""", uploader, uploader + "@example.test", "media." + uploader);
		UUID stale = insertImage(uploader);
		UUID retry = insertImage(uploader);
		sql.update("update images set status = 'ORPHANED' where id = ?", retry);
		List<String> variants = List.of("original.png", "display.png", "thumbnail.png");
		String extra = "unrelated.png";
		try {
			for (String variant : variants) {
				store(stale, variant);
				store(retry, variant);
			}
			store(stale, extra);
			// A previous attempt removed the first object before losing its connection.
			storage.deletePublicObjects(List.of(prefix(retry) + variants.getFirst()));
			assertThat(objects(retry)).containsExactlyInAnyOrder("display.png", "thumbnail.png");

			job.run();

			assertThat(objects(stale)).containsExactly(extra);
			assertThat(objects(retry)).isEmpty();
			assertThat(sql.queryForList("select id from images where id in (?, ?)", UUID.class, stale, retry))
				.isEmpty();
			assertThat(sql.queryForList("""
					select processed_count from job_runs
					where job_name = 'ORPHAN_IMAGE_CLEANUP' and status = 'SUCCESS' and finished_at is not null
					""", Integer.class)).containsExactly(2);
		}
		finally {
			storage.deletePublicPrefix(prefix(stale));
			storage.deletePublicPrefix(prefix(retry));
		}
	}

	private UUID insertImage(UUID uploader) {
		UUID id = UUID.randomUUID();
		String prefix = prefix(id);
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes, uploaded_at)
				values (?, ?, ?, ?, ?, 'image/png', 1, now() - interval '2 hours')
				""", id, uploader, prefix + "original.png", prefix + "display.png", prefix + "thumbnail.png");
		return id;
	}

	private static String prefix(UUID id) {
		return "content/" + id + "/";
	}

	private void store(UUID id, String name) {
		storage.putPublic(prefix(id) + name, new byte[] { 1 }, "image/png");
	}

	private List<String> objects(UUID id) throws Exception {
		String prefix = prefix(id);
		List<String> names = new ArrayList<>();
		for (Result<Item> result : minio.listObjects(ListObjectsArgs.builder()
			.bucket("mediq-public").prefix(prefix).recursive(true).build())) {
			names.add(result.get().objectName().substring(prefix.length()));
		}
		return names;
	}
}
