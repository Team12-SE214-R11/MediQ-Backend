package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor;
import org.apache.tika.Tika;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;

class MediaValidationServiceTest {

	private final MediaValidationService service = new MediaValidationService();
	private final Tika tika = new Tika();

	@ParameterizedTest
	@CsvSource({ "jpg, image/jpeg", "png, image/png", "webp, image/webp", "gif, image/gif" })
	void validatesActualFormatAndPreservesItInAllVariants(String format, String mime) throws IOException {
		byte[] input = encode(new BufferedImage(960, 2400, BufferedImage.TYPE_INT_RGB), format);

		byte[] validated = service.validate(new MockMultipartFile("file", "image.txt", mime, input));
		var processed = ImageVariantProcessor.processContent(validated);

		assertThat(processed.type().contentType()).isEqualTo(mime);
		assertThat(processed.original()).isEqualTo(input);
		assertVariant(processed.display(), mime, 768, 1920);
		assertVariant(processed.thumbnail(), mime, 160, 400);
	}

	@ParameterizedTest
	@CsvSource({ "png, image/png", "webp, image/webp", "gif, image/gif" })
	void keepsTransparencyWithoutUpscaling(String format, String mime) throws IOException {
		byte[] input = encode(new BufferedImage(50, 25, BufferedImage.TYPE_INT_ARGB), format);
		var processed = ImageVariantProcessor.processContent(
				service.validate(new MockMultipartFile("file", "image." + format, mime, input)));

		assertVariant(processed.display(), mime, 50, 25);
		assertVariant(processed.thumbnail(), mime, 50, 25);
		assertThat(ImageIO.read(new ByteArrayInputStream(processed.thumbnail())).getRGB(0, 0) >>> 24).isZero();
	}

	@Test
	void rejectsSpoofedType() {
		byte[] html = "<html>not an image</html>".getBytes(StandardCharsets.UTF_8);
		assertRejected(new MockMultipartFile("file", "image.png", "image/png", html),
				FieldErrorCode.UNSUPPORTED_FILE_TYPE);
	}

	@Test
	void rejectsAnImageWhenTheSubmittedMimeDiffersFromItsBytes() throws IOException {
		byte[] png = encode(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png");
		assertRejected(new MockMultipartFile("file", "image.jpg", "image/jpeg", png),
				FieldErrorCode.UNSUPPORTED_FILE_TYPE);
		assertRejected(new MockMultipartFile("file", png), FieldErrorCode.UNSUPPORTED_FILE_TYPE);
	}

	@Test
	void rejectsEmptyAndOversizePartsAndAcceptsExactlyTenMiB() throws IOException {
		assertRejected(new MockMultipartFile("file", new byte[0]), FieldErrorCode.REQUIRED);
		byte[] png = encode(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png");
		byte[] atLimit = Arrays.copyOf(png, ImageVariantProcessor.MAX_BYTES);
		assertThat(service.validate(new MockMultipartFile("file", "image.png", "image/png", atLimit))).isEqualTo(atLimit);
		assertRejected(new MockMultipartFile("file", Arrays.copyOf(atLimit, ImageVariantProcessor.MAX_BYTES + 1)),
				FieldErrorCode.FILE_TOO_LARGE);
	}

	private void assertRejected(MockMultipartFile file, FieldErrorCode expected) {
		assertThatThrownBy(() -> service.validate(file)).isInstanceOfSatisfying(AppException.class, ex -> {
			assertThat(ex.getErrors()).singleElement().satisfies(error -> {
				assertThat(error.field()).isEqualTo("file");
				assertThat(error.code()).isEqualTo(expected);
			});
		});
	}

	private void assertVariant(byte[] variant, String mime, int width, int height) throws IOException {
		assertThat(tika.detect(new ByteArrayInputStream(variant))).isEqualTo(mime);
		try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(variant))) {
			ImageReader reader = ImageIO.getImageReaders(stream).next();
			try {
				reader.setInput(stream);
				assertThat(reader.getWidth(0)).isEqualTo(width);
				assertThat(reader.getHeight(0)).isEqualTo(height);
			}
			finally {
				reader.dispose();
			}
		}
	}

	private static byte[] encode(BufferedImage source, String format) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		assertThat(ImageIO.write(source, format, bytes)).isTrue();
		return bytes.toByteArray();
	}

}
