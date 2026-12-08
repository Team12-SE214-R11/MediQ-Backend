package com.mediq.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor.ImageType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class StaticImageFormatTest {

	// Two 2-by-2 frames, one red and one blue.
	private static final String ANIMATED_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAACGFjVEwAAAACAAAAAPON"
			+ "k3AAAAAaZmNUTAAAAAAAAAACAAAAAgAAAAAAAAAAAB4D6AAAsjd3cwAAABBJREFUeJxj/M8AAkxgkgEADR0BA4LJcf8AAAAaZmNUTAAAAAEA"
			+ "AAACAAAAAgAAAAAAAAAAAB4D6AAAKUSdpwAAABZmZEFUAAAAAnicY2Rg+M/AwMDEAAYACx8BAyVgX34AAAAASUVORK5CYII=";
	private static final String ANIMATED_WEBP = "UklGRoQAAABXRUJQVlA4WAoAAAACAAAAAQAAAQAAQU5JTQYAAAAAAAAAAABBTk1GKAAAA"
			+ "AAAAAAAAAEAAAEAAB4AAAJWUDhMDwAAAC8BQAAABxD9j/4HIqL/AQBBTk1GKAAAAAAAAAAAAAEAAAEAAB4AAABWUDhMDwAAAC8BQAAABxDR"
			+ "//4HIqL/AQA=";

	private static final String STILL_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAGmVYSWZNTQAqAAAACAABARIA"
			+ "AwAAAAEABgAAAAAAANZnS2kAAAAQSURBVHicY/zPAAJMYJIBAA0dAQOCyXH/AAAAAElFTkSuQmCC";
	private static final String STILL_WEBP = "UklGRlAAAABXRUJQVlA4WAoAAAAIAAAAAQAAAQAAVlA4TA8AAAAvAUAAAAcQ/Y/+ByKi/wEA"
			+ "RVhJRhoAAABNTQAqAAAACAABARIAAwAAAAEABgAAAAAAAA==";
	private static final byte[] EXIF = HexFormat.of().parseHex("4d4d002a00000008000101120003000000010006000000000000");

	@Test
	void rejectsAnimatedPngForContentAndAvatars() {
		byte[] image = Base64.getDecoder().decode(ANIMATED_PNG);

		assertUnsupported(() -> ImageVariantProcessor.processContent(image));
		assertUnsupported(() -> ImageVariantProcessor.process(image));
	}

	@Test
	void rejectsAnimatedWebpForContentAndAvatars() {
		byte[] image = Base64.getDecoder().decode(ANIMATED_WEBP);

		assertUnsupported(() -> ImageVariantProcessor.processContent(image));
		assertUnsupported(() -> ImageVariantProcessor.process(image));
	}

	@Test
	void rejectsWebpAnimationChunksEvenWithoutTheAnimationFlag() {
		byte[] image = Base64.getDecoder().decode(ANIMATED_WEBP);
		image[20] = 0; // First byte of the VP8X payload.

		assertUnsupported(() -> StaticImageFormat.requireNotAnimated(image, ImageType.WEBP));
	}

	@Test
	void readsExifFromStillPngAndFromWebpAfterAnOddLengthImageChunk() {
		assertThat(exifIn(STILL_PNG, ImageType.PNG)).isEqualTo(EXIF);
		assertThat(exifIn(STILL_WEBP, ImageType.WEBP)).isEqualTo(EXIF);
	}

	@Test
	void rejectsTruncatedContainers() {
		assertUnsupported(() -> StaticImageFormat.requireNotAnimated(withLastByteRemoved(STILL_PNG), ImageType.PNG));
		assertUnsupported(() -> StaticImageFormat.requireNotAnimated(withLastByteRemoved(STILL_WEBP), ImageType.WEBP));
	}

	@Test
	void rejectsChunkSizesThatWouldOverflowSignedArithmetic() {
		byte[] png = Base64.getDecoder().decode(STILL_PNG);
		byte[] webp = Base64.getDecoder().decode(STILL_WEBP);
		ByteBuffer.wrap(png).putInt(8, -1); // IHDR chunk size
		ByteBuffer.wrap(webp).putInt(16, -1); // VP8X chunk size

		assertUnsupported(() -> StaticImageFormat.requireNotAnimated(png, ImageType.PNG));
		assertUnsupported(() -> StaticImageFormat.requireNotAnimated(webp, ImageType.WEBP));
	}

	private static byte[] exifIn(String fixture, ImageType type) {
		ByteBuffer exif = StaticImageFormat.requireNotAnimated(Base64.getDecoder().decode(fixture), type);
		assertThat(exif).isNotNull();
		byte[] bytes = new byte[exif.remaining()];
		exif.get(bytes);
		return bytes;
	}

	private static byte[] withLastByteRemoved(String fixture) {
		byte[] image = Base64.getDecoder().decode(fixture);
		return Arrays.copyOf(image, image.length - 1);
	}

	private static void assertUnsupported(ThrowingCallable action) {
		assertThatThrownBy(action).isInstanceOfSatisfying(AppException.class, ex -> {
			assertThat(ex.getErrors()).hasSize(1);
			assertThat(ex.getErrors().getFirst().field()).isEqualTo("file");
			assertThat(ex.getErrors().getFirst().code()).isEqualTo(FieldErrorCode.UNSUPPORTED_FILE_TYPE);
		});
	}

}
