package com.mediq.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

import javax.imageio.ImageIO;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import org.junit.jupiter.api.Test;

class ImageMetadataTest {

	private static final String SECRET = "GPS-10.87,106.80";

	@Test
	void removesJpegMetadataAndTrailingDataButKeepsPixelsAndOrientation() throws IOException {
		byte[] jpeg = encode("jpeg");
		byte[] upload = join(slice(jpeg, 0, 2), jpegSegment(0xe1, "Exif\0\0" + SECRET), jpegSegment(0xe1, SECRET),
				jpegSegment(0xed, SECRET), jpegSegment(0xfe, SECRET), jpegSegment(0xe2, "MPF\0" + SECRET),
				slice(jpeg, 2, jpeg.length), ascii(SECRET));

		byte[] stripped = ImageMetadata.strip(upload, ImageVariantProcessor.ImageType.JPEG, 6);

		assertClean(stripped, jpeg);
		assertThat(ExifOrientation.read(stripped, ImageVariantProcessor.ImageType.JPEG, null)).isEqualTo(6);
		assertThat(ImageMetadata.strip(upload, ImageVariantProcessor.ImageType.JPEG, 1)).isEqualTo(jpeg);
	}

	@Test
	void removesPngTextAndTrailingData() throws IOException {
		byte[] png = encode("png");
		byte[] upload = join(slice(png, 0, 33), pngChunk("tEXt", ascii(SECRET)), pngChunk("eXIf", ascii(SECRET)),
				slice(png, 33, png.length), ascii(SECRET));

		assertThat(ImageMetadata.strip(upload, ImageVariantProcessor.ImageType.PNG, 1)).isEqualTo(png);
		var oriented = ImageVariantProcessor.processContent(join(slice(png, 0, 33),
				pngChunk("eXIf", ByteBuffer.allocate(26).putShort((short) 0x4d4d).putShort((short) 42).putInt(8)
					.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6)
					.array()),
				slice(png, 33, png.length)));
		assertThat(ImageIO.read(new ByteArrayInputStream(oriented.original()))).isNotNull();
		assertThat(ImageIO.read(new ByteArrayInputStream(oriented.display())).getWidth()).isEqualTo(20);
	}

	@Test
	void removesWebpExifAndXmp() throws IOException {
		byte[] webp = encode("webp");
		byte[] header = { 0x0c, 0, 0, 0, 39, 0, 0, 19, 0, 0 };
		byte[] body = join(ascii("WEBP"), webpChunk("VP8X", header), slice(webp, 12, webp.length),
				webpChunk("EXIF", ascii(SECRET)), webpChunk("XMP ", ascii(SECRET)));
		byte[] upload = join(ascii("RIFF"), littleEndian(body.length), body, ascii(SECRET));

		byte[] stripped = ImageMetadata.strip(upload, ImageVariantProcessor.ImageType.WEBP, 1);

		assertThat(text(stripped)).doesNotContain(SECRET);
		assertThat(stripped[20]).isZero();
		assertThat(ImageIO.read(new ByteArrayInputStream(stripped)).getWidth()).isEqualTo(40);
	}

	@Test
	void removesGifCommentsAndTrailingData() throws IOException {
		byte[] gif = encode("gif");
		int firstBlock = 13 + ((gif[10] & 0x80) == 0 ? 0 : 3 << ((gif[10] & 7) + 1));
		byte[] comment = join(new byte[] { 0x21, (byte) 0xfe, (byte) SECRET.length() }, ascii(SECRET), new byte[1]);
		byte[] upload = join(slice(gif, 0, firstBlock), comment, slice(gif, firstBlock, gif.length), ascii(SECRET));

		assertClean(ImageMetadata.strip(upload, ImageVariantProcessor.ImageType.GIF, 1), gif);
	}

	@Test
	void pngVariantsKeepTheColorProfileEvenWithTrailingData() throws IOException {
		byte[] png = encode("png");
		ByteArrayOutputStream profile = new ByteArrayOutputStream();
		try (var deflater = new DeflaterOutputStream(profile)) {
			deflater.write(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData());
		}
		byte[] chunk = pngChunk("iCCP", join(ascii("p\0\0"), profile.toByteArray()));

		var processed = ImageVariantProcessor
			.processContent(join(slice(png, 0, 33), chunk, slice(png, 33, png.length), ascii("00ff00ff00ff00f4 trailing bytes")));

		for (byte[] variant : new byte[][] { processed.original(), processed.display(), processed.thumbnail() }) {
			assertThat(text(variant)).contains(text(chunk));
			assertThat(ImageIO.read(new ByteArrayInputStream(variant))).isNotNull();
		}
	}

	@Test
	void answersTooManyRequestsWhenTheProcessingSlotStaysBusy() {
		ImageVariantProcessor.PROCESSING_SLOT.acquireUninterruptibly();
		try {
			assertThatThrownBy(() -> ImageVariantProcessor.acquireSlot(Duration.ofMillis(10)))
				.isInstanceOfSatisfying(AppException.class,
						ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS));
		}
		finally {
			ImageVariantProcessor.PROCESSING_SLOT.release();
		}
	}

	private static void assertClean(byte[] stripped, byte[] clean) throws IOException {
		assertThat(text(stripped)).doesNotContain(SECRET);
		BufferedImage actual = ImageIO.read(new ByteArrayInputStream(stripped));
		BufferedImage expected = ImageIO.read(new ByteArrayInputStream(clean));
		assertThat(actual.getRGB(0, 0, 40, 20, null, 0, 40)).isEqualTo(expected.getRGB(0, 0, 40, 20, null, 0, 40));
	}

	private static byte[] encode(String format) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		assertThat(ImageIO.write(new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), format, bytes)).isTrue();
		return bytes.toByteArray();
	}

	private static byte[] jpegSegment(int marker, String payload) {
		return join(new byte[] { -1, (byte) marker, 0, (byte) (payload.length() + 2) }, ascii(payload));
	}

	private static byte[] pngChunk(String name, byte[] data) {
		byte[] body = join(ascii(name), data);
		CRC32 crc = new CRC32();
		crc.update(body);
		return join(ByteBuffer.allocate(4).putInt(data.length).array(), body,
				ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
	}

	private static byte[] webpChunk(String name, byte[] data) {
		return join(ascii(name), littleEndian(data.length), data, new byte[data.length & 1]);
	}

	private static byte[] littleEndian(int value) {
		return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
	}

	private static byte[] ascii(String value) {
		return value.getBytes(StandardCharsets.ISO_8859_1);
	}

	private static String text(byte[] value) {
		return new String(value, StandardCharsets.ISO_8859_1);
	}

	private static byte[] slice(byte[] source, int from, int to) {
		return java.util.Arrays.copyOfRange(source, from, to);
	}

	private static byte[] join(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			out.writeBytes(part);
		}
		return out.toByteArray();
	}

}
