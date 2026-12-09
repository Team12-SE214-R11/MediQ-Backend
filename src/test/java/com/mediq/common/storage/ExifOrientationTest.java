package com.mediq.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExifOrientationTest {

	private static final byte[] EXIF_IDENTIFIER = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);

	@ParameterizedTest
	@CsvSource({ "1, RGBY", "2, GRYB", "3, YBGR", "4, BYRG", "5, RBGY", "6, BRYG", "7, YGBR", "8, GYRB" })
	void appliesAllJpegExifOrientationsToContentVariants(int orientation, String corners) throws IOException {
		byte[] upload = jpegWithExif(encode(quadrants(80, 48), "jpeg"), tiff(orientation, ByteOrder.LITTLE_ENDIAN));

		var processed = ImageVariantProcessor.processContent(upload);

		assertThat(ExifOrientation.read(processed.original(), ImageVariantProcessor.ImageType.JPEG, null))
			.isEqualTo(orientation);
		int width = orientation >= 5 ? 48 : 80;
		int height = orientation >= 5 ? 80 : 48;
		assertVariant(processed.display(), width, height, corners);
		assertVariant(processed.thumbnail(), width, height, corners);
	}

	@Test
	void resizesAvatarBeforeRotatingVariantsAndKeepsOriginalJpeg() throws IOException {
		byte[] upload = jpegWithExif(encode(quadrants(2500, 1000), "jpeg"), tiff(6, ByteOrder.BIG_ENDIAN));

		var processed = ImageVariantProcessor.process(upload);

		assertThat(ExifOrientation.read(processed.original(), ImageVariantProcessor.ImageType.JPEG, null))
			.isEqualTo(6);
		assertVariant(processed.display(), 768, 1920, "BRYG");
		assertVariant(processed.thumbnail(), 160, 400, "BRYG");
	}

	@Test
	void ignoresAnInvalidExifOffsetWhileStillDecodingTheImage() throws IOException {
		byte[] malformed = tiff(6, ByteOrder.BIG_ENDIAN);
		ByteBuffer.wrap(malformed).putInt(4, Integer.MAX_VALUE);
		byte[] upload = jpegWithExif(encode(quadrants(80, 48), "jpeg"), malformed);

		var processed = ImageVariantProcessor.processContent(upload);

		assertVariant(processed.thumbnail(), 80, 48, "RGBY");
	}

	@Test
	void appliesPngExifWithoutChangingVariantFormat() throws IOException {
		byte[] upload = pngWithExif(encode(quadrants(80, 48), "png"), tiff(7, ByteOrder.BIG_ENDIAN));

		var processed = ImageVariantProcessor.processContent(upload);

		assertThat(ImageVariantProcessor.detect(processed.display())).isEqualTo(ImageVariantProcessor.ImageType.PNG);
		assertVariant(processed.display(), 48, 80, "YGBR");
	}

	@Test
	void appliesWebpExifWithoutChangingVariantFormat() throws IOException {
		byte[] upload = webpWithExif(encode(quadrants(80, 48), "webp"), tiff(8, ByteOrder.LITTLE_ENDIAN), 80, 48);

		var processed = ImageVariantProcessor.processContent(upload);

		assertThat(ImageVariantProcessor.detect(processed.thumbnail())).isEqualTo(ImageVariantProcessor.ImageType.WEBP);
		assertVariant(processed.thumbnail(), 48, 80, "GYRB");
	}

	private static byte[] tiff(int orientation, ByteOrder order) {
		return ByteBuffer.allocate(26).order(order)
			.putShort((short) (order == ByteOrder.LITTLE_ENDIAN ? 0x4949 : 0x4d4d)).putShort((short) 42).putInt(8)
			.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation)
			.putShort((short) 0).putInt(0).array();
	}

	private static byte[] jpegWithExif(byte[] jpeg, byte[] tiff) {
		int segmentSize = EXIF_IDENTIFIER.length + tiff.length + Short.BYTES;
		return ByteBuffer.allocate(jpeg.length + segmentSize + Short.BYTES)
			.put(jpeg, 0, 2).putShort((short) 0xffe1).putShort((short) segmentSize)
			.put(EXIF_IDENTIFIER).put(tiff).put(jpeg, 2, jpeg.length - 2).array();
	}

	private static byte[] pngWithExif(byte[] png, byte[] tiff) {
		int ihdrEnd = 33; // Signature and IHDR chunk
		byte[] type = "eXIf".getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(type);
		crc.update(tiff);
		return ByteBuffer.allocate(png.length + 12 + tiff.length)
			.put(png, 0, ihdrEnd).putInt(tiff.length).put(type).put(tiff).putInt((int) crc.getValue())
			.put(png, ihdrEnd, png.length - ihdrEnd).array();
	}

	private static byte[] webpWithExif(byte[] webp, byte[] tiff, int width, int height) {
		// The extended header enables EXIF while keeping the existing pixels in their original VP8/VP8L chunk.
		int length = webp.length + 18 + 8 + tiff.length;
		ByteBuffer data = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
		data.put(webp, 0, 4).putInt(length - 8).put(webp, 8, 4);
		data.put("VP8X".getBytes(StandardCharsets.US_ASCII)).putInt(10).putInt(0x08);
		putUint24(data, width - 1);
		putUint24(data, height - 1);
		return data.put(webp, 12, webp.length - 12)
			.put("EXIF".getBytes(StandardCharsets.US_ASCII)).putInt(tiff.length).put(tiff).array();
	}

	private static void putUint24(ByteBuffer data, int value) {
		data.put((byte) value).put((byte) (value >>> 8)).put((byte) (value >>> 16));
	}

	private static BufferedImage quadrants(int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		int halfWidth = width / 2;
		int halfHeight = height / 2;
		try {
			for (int i = 0; i < 4; i++) {
				graphics.setColor(color("RGBY".charAt(i)));
				graphics.fillRect(i % 2 * halfWidth, i / 2 * halfHeight, halfWidth, halfHeight);
			}
		}
		finally {
			graphics.dispose();
		}
		return image;
	}

	private static byte[] encode(BufferedImage image, String format) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		assertThat(ImageIO.write(image, format, bytes)).isTrue();
		return bytes.toByteArray();
	}

	private static void assertVariant(byte[] bytes, int width, int height, String corners) throws IOException {
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
		assertThat(image.getWidth()).isEqualTo(width);
		assertThat(image.getHeight()).isEqualTo(height);
		for (int i = 0; i < 4; i++) {
			int x = (i % 2 * 2 + 1) * width / 4;
			int y = (i / 2 * 2 + 1) * height / 4;
			Color actual = new Color(image.getRGB(x, y));
			Color expected = color(corners.charAt(i));
			assertThat(actual.getRed()).isCloseTo(expected.getRed(), within(24));
			assertThat(actual.getGreen()).isCloseTo(expected.getGreen(), within(24));
			assertThat(actual.getBlue()).isCloseTo(expected.getBlue(), within(24));
		}
	}

	private static Color color(char code) {
		return switch (code) {
			case 'R' -> Color.RED;
			case 'G' -> Color.GREEN;
			case 'B' -> Color.BLUE;
			case 'Y' -> Color.YELLOW;
			default -> throw new IllegalArgumentException("Unknown color " + code);
		};
	}

}
