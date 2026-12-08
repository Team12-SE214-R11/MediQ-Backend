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
import java.util.stream.Stream;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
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
		String prefix = imagePrefix(imageId);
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

			insertRoot(Image.OwnerType.QUESTION, questionId, uploader);
			assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
					processing.claimPending(otherMember, Image.OwnerType.QUESTION, questionId, List.of(imageId))))
				.isInstanceOf(AppException.class);
			transactions.executeWithoutResult(status ->
					processing.claimPending(uploader, Image.OwnerType.QUESTION, questionId, List.of(imageId)));
			mvc.perform(get(preview).header(HttpHeaders.AUTHORIZATION, uploaderAuth)).andExpect(status().isNotFound());
			mvc.perform(get(publicPath)).andExpect(status().isOk()).andExpect(content().bytes(original));
			mvc.perform(head(publicPath)).andExpect(status().isOk()).andExpect(content().bytes(new byte[0]));
			softDeleteContent(Image.OwnerType.QUESTION, questionId);
			mvc.perform(get(publicPath)).andExpect(status().isNotFound());
		}
		finally {
			storage.deletePublicPrefix(prefix);
		}
	}

	@Test
	@Transactional
	void servesConfirmedArticleImageUntilArticleIsDeleted() throws Exception {
		UUID doctor = createMember(Role.VERIFIED_DOCTOR);
		UUID article = UUID.randomUUID();
		insertRoot(Image.OwnerType.ARTICLE, article, doctor);
		UUID image = UUID.randomUUID();
		byte[] original = png();
		String prefix = imagePrefix(image);
		String key = prefix + "original.png";
		insertPendingImage(image, doctor, original.length);
		processing.claimPending(doctor, Image.OwnerType.ARTICLE, article, List.of(image));

		try {
			storage.putPublic(key, original, "image/png");
			mvc.perform(get("/media/" + key)).andExpect(status().isOk()).andExpect(content().bytes(original));

			softDeleteContent(Image.OwnerType.ARTICLE, article);
			mvc.perform(get("/media/" + key)).andExpect(status().isNotFound());
		}
		finally {
			storage.deletePublicPrefix(prefix);
		}
	}

	@ParameterizedTest
	@EnumSource(value = Image.OwnerType.class, names = { "QUESTION", "ARTICLE" })
	@Transactional
	void servesConfirmedCommentImagesUntilCommentOrRootIsDeleted(Image.OwnerType rootType) throws Exception {
		UUID author = createMember(rootType == Image.OwnerType.ARTICLE ? Role.VERIFIED_DOCTOR : Role.NORMAL_USER);
		UUID root = UUID.randomUUID();
		insertRoot(rootType, root, author);
		UUID firstComment = createComment(rootType, root, author);
		UUID secondComment = createComment(rootType, root, author);
		UUID firstImage = UUID.randomUUID();
		UUID secondImage = UUID.randomUUID();
		byte[] original = png();
		String firstPrefix = imagePrefix(firstImage);
		String secondPrefix = imagePrefix(secondImage);
		String firstKey = firstPrefix + "original.png";
		String secondKey = secondPrefix + "original.png";
		insertPendingImage(firstImage, author, original.length);
		insertPendingImage(secondImage, author, original.length);
		processing.claimPending(author, Image.OwnerType.COMMENT, firstComment, List.of(firstImage));
		processing.claimPending(author, Image.OwnerType.COMMENT, secondComment, List.of(secondImage));

		try {
			storage.putPublic(firstKey, original, "image/png");
			storage.putPublic(secondKey, original, "image/png");
			mvc.perform(get("/media/" + firstKey)).andExpect(status().isOk()).andExpect(content().bytes(original));
			mvc.perform(get("/media/" + secondKey)).andExpect(status().isOk()).andExpect(content().bytes(original));

			softDeleteContent(Image.OwnerType.COMMENT, firstComment);
			mvc.perform(get("/media/" + firstKey)).andExpect(status().isNotFound());
			mvc.perform(get("/media/" + secondKey)).andExpect(status().isOk());

			softDeleteContent(rootType, root);
			mvc.perform(get("/media/" + secondKey)).andExpect(status().isNotFound());
		}
		finally {
			try {
				storage.deletePublicPrefix(firstPrefix);
			}
			finally {
				storage.deletePublicPrefix(secondPrefix);
			}
		}
	}

	@Test
	void rollsBackEarlierClaimAndContentInsertWhenLaterImageIsInvalid() {
		UUID uploader = createMember();
		List<UUID> claimIds = Stream.of(UUID.randomUUID(), UUID.randomUUID()).sorted().toList();
		// The first ID is confirmed before the missing second ID fails.
		UUID pendingId = claimIds.getFirst();
		UUID question = UUID.randomUUID();
		try {
			insertPendingImage(pendingId, uploader, 1);

			assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
				insertRoot(Image.OwnerType.QUESTION, question, uploader);
				processing.claimPending(uploader, Image.OwnerType.QUESTION, question, claimIds);
			})).isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrors()).singleElement()
				.satisfies(error -> {
					assertThat(error.field()).isEqualTo("imageIds");
					assertThat(error.code()).isEqualTo(FieldErrorCode.INVALID_IMAGE_ID);
				}));

			assertThat(images.findById(pendingId)).hasValueSatisfying(image -> {
				assertThat(image.getStatus()).isEqualTo(Image.Status.PENDING);
				assertThat(image.getOwnerType()).isNull();
				assertThat(image.getOwnerId()).isNull();
			});
			assertThat(sql.queryForObject("select count(*) from questions where id = ?", Long.class, question)).isZero();
		}
		finally {
			transactions.executeWithoutResult(status -> {
				softDeleteContent(Image.OwnerType.QUESTION, question);
				sql.update("update accounts set status = 'DELETED' where id = ?", uploader);
				sql.update("delete from images where id = ? and status = 'ORPHANED'", pendingId);
			});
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
					storage.deletePublicPrefix(imagePrefix(firstId));
				}
				if (secondId != null) {
					storage.deletePublicPrefix(imagePrefix(secondId));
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
		return createMember(Role.NORMAL_USER);
	}

	private UUID createMember(Role role) {
		UUID member = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Media test user', 'unused-hash', true, ?)
				""", member, member + "@example.test", "media." + member, role.name());
		return member;
	}

	private void insertPendingImage(UUID imageId, UUID uploaderId, int size) {
		String prefix = imagePrefix(imageId);
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes)
				values (?, ?, ?, ?, ?, 'image/png', ?)
				""", imageId, uploaderId, prefix + "original.png", prefix + "display.png", prefix + "thumbnail.png",
				size);
	}

	private void insertRoot(Image.OwnerType type, UUID id, UUID author) {
		sql.update("insert into " + contentTable(type) + " (id, author_id, title, body) values (?, ?, 'Title', 'Body')",
				id, author);
	}

	private UUID createComment(Image.OwnerType rootType, UUID rootId, UUID author) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into comments (id, author_id, question_id, article_id, content)
				values (?, ?, ?, ?, 'Comment')
				""", id, author, rootType == Image.OwnerType.QUESTION ? rootId : null,
				rootType == Image.OwnerType.ARTICLE ? rootId : null);
		return id;
	}

	private void softDeleteContent(Image.OwnerType type, UUID id) {
		sql.update("""
				update %s set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED'
				where id = ? and deleted_at is null
				""".formatted(contentTable(type)), id);
	}

	private static String contentTable(Image.OwnerType type) {
		return switch (type) {
			case QUESTION -> "questions";
			case ARTICLE -> "articles";
			case COMMENT -> "comments";
		};
	}

	private static String imagePrefix(UUID imageId) {
		return "content/" + imageId + "/";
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
