package com.mediq.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor.ImageType;
import com.mediq.common.storage.ImageVariantProcessor.ProcessedImage;
import org.junit.jupiter.api.Test;

class ImageVariantProcessorTest {

	@Test
	void originalOnlyKeepsTheImageAndBuildsNoVariants() throws IOException {
		byte[] png = encode(solid(4000, 3000, BufferedImage.TYPE_INT_RGB), "png");

		ProcessedImage result = ImageVariantProcessor.processOriginalOnly(png);

		assertThat(result.type()).isEqualTo(ImageType.PNG);
		assertThat(result.original()).isEqualTo(png);
		assertThat(result.display()).isNull();
		assertThat(result.thumbnail()).isNull();
	}

	@Test
	void originalOnlyStillRefusesAFileThatIsNotAnImage() {
		assertThatThrownBy(() -> ImageVariantProcessor.processOriginalOnly("not an image".getBytes()))
			.isInstanceOf(AppException.class);
	}

	@Test
	void largeImageIsScaledToDisplayAndThumbnailKeepingAspectRatio() throws IOException {
		byte[] png = encode(solid(4000, 3000, BufferedImage.TYPE_INT_RGB), "png");

		ProcessedImage result = ImageVariantProcessor.process(png);

		assertThat(result.type()).isEqualTo(ImageType.PNG);
		assertThat(result.original()).isEqualTo(png);
		assertThat(size(result.display())).containsExactly(1920, 1440);
		assertThat(size(result.thumbnail())).containsExactly(400, 300);
	}

	@Test
	void portraitImageIsLimitedOnItsLongestSide() throws IOException {
		ProcessedImage result = ImageVariantProcessor.process(encode(solid(1000, 2500, BufferedImage.TYPE_INT_RGB), "jpg"));

		assertThat(result.type()).isEqualTo(ImageType.JPEG);
		assertThat(size(result.display())).containsExactly(768, 1920);
		assertThat(size(result.thumbnail())).containsExactly(160, 400);
	}

	@Test
	void smallImageIsNeverEnlargedAndTransparencyBecomesWhite() throws IOException {
		ProcessedImage result = ImageVariantProcessor.process(encode(new BufferedImage(100, 50, BufferedImage.TYPE_INT_ARGB), "png"));

		BufferedImage display = ImageIO.read(new ByteArrayInputStream(result.display()));
		assertThat(display.getWidth()).isEqualTo(100);
		assertThat(display.getHeight()).isEqualTo(50);
		assertThat(display.getRGB(0, 0) & 0xFFFFFF).isGreaterThan(0xF0F0F0);
	}

	@Test
	void staticGifIsAccepted() throws IOException {
		ProcessedImage result = ImageVariantProcessor.process(encode(solid(64, 64, BufferedImage.TYPE_INT_RGB), "gif"));

		assertThat(result.type()).isEqualTo(ImageType.GIF);
	}

	@Test
	void animatedGifIsRejected() throws IOException {
		BufferedImage frame = solid(32, 32, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
		try (ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
			writer.setOutput(output);
			writer.prepareWriteSequence(null);
			writer.writeToSequence(new IIOImage(frame, null, null), null);
			writer.writeToSequence(new IIOImage(frame, null, null), null);
			writer.endWriteSequence();
		}
		finally {
			writer.dispose();
		}

		assertRejected(bytes.toByteArray(), FieldErrorCode.UNSUPPORTED_FILE_TYPE);
	}

	@Test
	void missingOrEmptyFileIsRequired() {
		assertRejected(null, FieldErrorCode.REQUIRED);
		assertRejected(new byte[0], FieldErrorCode.REQUIRED);
	}

	@Test
	void fileOverTenMegabytesIsTooLarge() {
		assertRejected(new byte[ImageVariantProcessor.MAX_BYTES + 1], FieldErrorCode.FILE_TOO_LARGE);
	}

	@Test
	void typeComesFromMagicBytesNotFromContent() throws IOException {
		assertRejected("<html>not an image</html>".getBytes(), FieldErrorCode.UNSUPPORTED_FILE_TYPE);

		byte[] brokenSignature = encode(solid(32, 32, BufferedImage.TYPE_INT_RGB), "png");
		brokenSignature[0] = 0;
		assertRejected(brokenSignature, FieldErrorCode.UNSUPPORTED_FILE_TYPE);
	}

	@Test
	void truncatedImageIsRejected() throws IOException {
		byte[] png = encode(solid(800, 800, BufferedImage.TYPE_INT_RGB), "png");

		assertRejected(Arrays.copyOf(png, 300), FieldErrorCode.UNSUPPORTED_FILE_TYPE);
	}

	@Test
	void detectRecognisesTheFourAcceptedSignatures() {
		assertThat(ImageVariantProcessor.detect(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0 })).isEqualTo(ImageType.JPEG);
		assertThat(ImageVariantProcessor.detect("GIF89a....".getBytes())).isEqualTo(ImageType.GIF);
		assertThat(ImageVariantProcessor.detect("GIF87a....".getBytes())).isEqualTo(ImageType.GIF);
		assertThat(ImageVariantProcessor.detect("RIFF\0\0\0\0WEBPVP8 ".getBytes())).isEqualTo(ImageType.WEBP);
		assertThat(ImageVariantProcessor.detect("RIFF\0\0\0\0WAVEfmt ".getBytes())).isNull();
	}

	private static void assertRejected(byte[] content, FieldErrorCode expected) {
		assertThatThrownBy(() -> ImageVariantProcessor.process(content)).isInstanceOfSatisfying(AppException.class, ex -> {
			assertThat(ex.getErrors()).hasSize(1);
			assertThat(ex.getErrors().get(0).field()).isEqualTo("file");
			assertThat(ex.getErrors().get(0).code()).isEqualTo(expected);
		});
	}

	private static BufferedImage solid(int width, int height, int type) {
		BufferedImage image = new BufferedImage(width, height, type);
		Graphics2D graphics = image.createGraphics();
		graphics.setColor(Color.RED);
		graphics.fillRect(0, 0, width, height);
		graphics.dispose();
		return image;
	}

	private static byte[] encode(BufferedImage image, String format) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ImageIO.write(image, format, bytes);
		return bytes.toByteArray();
	}

	private static int[] size(byte[] jpeg) throws IOException {
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
		return new int[] { image.getWidth(), image.getHeight() };
	}

}
