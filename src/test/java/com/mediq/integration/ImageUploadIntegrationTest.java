package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ImageProcessingService;
import com.mediq.content.ImageRepository;
import com.mediq.content.entity.Image;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionOperations;

@SpringBootTest
@AutoConfigureMockMvc
class ImageUploadIntegrationTest {

	@Autowired
	private MockMvc mvc;
	@Autowired
	private ImageRepository images;
	@Autowired
	private ImageProcessingService processing;
	@Autowired
	private StorageAdapter storage;
	@Autowired
	private TransactionOperations transactions;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private JsonMapper json;

	@Test
	void uploadsThreeVariantsAndGatesEveryReadByOwnerAndLifecycle() throws Exception {
		UUID uploader = createMember();
		UUID otherMember = createMember();
		String uploaderAuth = bearer(uploader);
		byte[] original = png();
		byte[] response = mvc.perform(multipart("/api/v1/images")
			.file(new MockMultipartFile("file", "large.png", "image/png", original))
			.header(HttpHeaders.AUTHORIZATION, uploaderAuth))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
		ImageInfo info = json.readValue(response, ImageInfo.class);
		UUID imageId = info.imageId();
		String prefix = "content/" + imageId + "/";
		String publicPath = "/media/" + prefix + "original.png";
		URI preview = URI.create(info.originalUrl());
		UUID questionId = UUID.randomUUID();
		try {
			Image pending = images.findById(imageId).orElseThrow();
			assertThat(pending.getStatus()).isEqualTo(Image.Status.PENDING);
			assertThat(pending.getOwnerType()).isNull();
			assertThat(pending.getOwnerId()).isNull();
			assertThat(pending.getOriginalKey()).isEqualTo(prefix + "original.png");
			assertThat(pending.getDisplayKey()).isEqualTo(prefix + "display.png");
			assertThat(pending.getThumbnailKey()).isEqualTo(prefix + "thumbnail.png");
			assertSize(pending.getDisplayKey(), 1920, 960);
			assertSize(pending.getThumbnailKey(), 400, 200);

			mvc.perform(get(publicPath)).andExpect(status().isNotFound());
			mvc.perform(get(preview)).andExpect(status().isUnauthorized());
			mvc.perform(get(preview).header(HttpHeaders.AUTHORIZATION, bearer(otherMember)))
				.andExpect(status().isNotFound());
			mvc.perform(get(URI.create(preview.toString().replace("/preview/original", "/preview/display")))
				.header(HttpHeaders.AUTHORIZATION, uploaderAuth)).andExpect(status().isNotFound());
			mvc.perform(get(preview).header(HttpHeaders.AUTHORIZATION, uploaderAuth))
				.andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().bytes(original));

			sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Question', 'Body')",
					questionId, uploader);
			assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
					processing.claimPending(otherMember, Image.OwnerType.QUESTION, questionId, List.of(imageId))))
				.isInstanceOf(AppException.class);
			transactions.executeWithoutResult(status ->
					processing.claimPending(uploader, Image.OwnerType.QUESTION, questionId, List.of(imageId)));
			mvc.perform(get(preview).header(HttpHeaders.AUTHORIZATION, uploaderAuth)).andExpect(status().isNotFound());
			mvc.perform(get(publicPath)).andExpect(status().isOk()).andExpect(content().bytes(original));
			mvc.perform(head(publicPath)).andExpect(status().isOk()).andExpect(content().bytes(new byte[0]));
			sql.update("""
					update questions set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED'
					where id = ?
					""", questionId);
			mvc.perform(get(publicPath)).andExpect(status().isNotFound());
		}
		finally {
			storage.deletePublicPrefix(prefix);
		}
	}

	@Test
	void concurrentUploadsCannotExceedThePendingQuota() throws Exception {
		UUID uploader = createMember();
		for (int i = 0; i < 19; i++) {
			String key = "fixture/" + UUID.randomUUID() + "/";
			images.saveAndFlush(new Image(uploader, key + "original.png", key + "display.png", key + "thumbnail.png",
					"image/png", 1));
		}
		byte[] original = png();
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> uploadWhenReleased(uploader, original, start));
			var second = executor.submit(() -> uploadWhenReleased(uploader, original, start));
			start.countDown();
			UUID firstId = first.get(20, TimeUnit.SECONDS);
			UUID secondId = second.get(20, TimeUnit.SECONDS);
			try {
				assertThat(firstId != null ^ secondId != null).isTrue();
				assertThat(images.countByUploaderIdAndStatus(uploader, Image.Status.PENDING)).isEqualTo(20);
			}
			finally {
				if (firstId != null) {
					storage.deletePublicPrefix("content/" + firstId + "/");
				}
				if (secondId != null) {
					storage.deletePublicPrefix("content/" + secondId + "/");
				}
			}
		}
		finally {
			sql.update("update images set status = 'ORPHANED' where uploader_id = ?", uploader);
			sql.update("delete from images where uploader_id = ?", uploader);
		}
	}

	private UUID uploadWhenReleased(UUID uploader, byte[] bytes, CountDownLatch start) throws InterruptedException {
		start.await();
		try {
			return processing.upload(uploader, bytes);
		}
		catch (AppException ex) {
			assertThat(ex.getErrors()).singleElement().satisfies(error ->
				assertThat(error.code()).isEqualTo(FieldErrorCode.TOO_MANY_PENDING_IMAGES));
			return null;
		}
	}

	private UUID createMember() {
		UUID member = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified)
				values (?, ?, ?, 'Media test user', 'unused-hash', true)
				""", member, member + "@example.test", "media." + member);
		return member;
	}

	private String bearer(UUID member) {
		return "Bearer " + tokens.issueAccessToken(member, Role.NORMAL_USER, "ACTIVE").token();
	}

	private static byte[] png() throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(2400, 1200, BufferedImage.TYPE_INT_ARGB), "png", output);
		return output.toByteArray();
	}

	private void assertSize(String key, int width, int height) throws IOException {
		try (var stream = storage.openPublic(key)) {
			BufferedImage image = ImageIO.read(stream);
			assertThat(image.getWidth()).isEqualTo(width);
			assertThat(image.getHeight()).isEqualTo(height);
		}
	}

}
