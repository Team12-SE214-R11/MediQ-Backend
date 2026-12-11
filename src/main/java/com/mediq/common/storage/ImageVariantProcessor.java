package com.mediq.common.storage;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;

/**
 * Validates an uploaded image and produces its three variants (CI-05): the file as uploaded, {@code display} (longest
 * side at most 1920 px) and {@code thumbnail} (at most 400 px), both keeping the aspect ratio.
 *
 * <p>The file type comes from the magic bytes, never from the file name or the declared Content-Type (NFR-04.11).
 * Variants apply EXIF orientation. Avatar variants are JPEG with transparency flattened onto white. Content variants
 * keep the input format.
 */
public final class ImageVariantProcessor {

	public static final int MAX_BYTES = 10 * 1024 * 1024;
	public static final int DISPLAY_MAX_SIDE = 1920;
	public static final int THUMBNAIL_MAX_SIDE = 400;
	/** Guards against decompression bombs: a small file can declare a huge canvas. */
	static final long MAX_PIXELS = 40_000_000L;

	private static final float JPEG_QUALITY = 0.85f;
	private static final String FIELD = "file";
	// One decoded full-size raster at a time, shared by content and avatar uploads.
	static final Semaphore PROCESSING_SLOT = new Semaphore(1, true);
	/** Stays well under the proxy's 60 s read timeout, so a waiting client gets an answer. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(30);

	/** Formats accepted for upload, detected from the leading bytes. */
	public enum ImageType {

		JPEG("image/jpeg", "jpg"), PNG("image/png", "png"), GIF("image/gif", "gif"), WEBP("image/webp", "webp");

		private final String contentType;
		private final String extension;

		ImageType(String contentType, String extension) {
			this.contentType = contentType;
			this.extension = extension;
		}

		public String contentType() {
			return contentType;
		}

		public String extension() {
			return extension;
		}

	}

	/**
	 * {@code type} is the upload's format and {@code original} is the upload without private metadata. {@code display}
	 * and {@code thumbnail} are {@code null} when only the original was asked for ({@link #processOriginalOnly}).
	 */
	public record ProcessedImage(ImageType type, byte[] original, byte[] display, byte[] thumbnail) {
	}

	private ImageVariantProcessor() {
	}

	/**
	 * @throws AppException 422 {@code VALIDATION_FAILED} on {@code file}: REQUIRED, FILE_TOO_LARGE or
	 *         UNSUPPORTED_FILE_TYPE
	 */
	public static ProcessedImage process(byte[] content) {
		return process(content, true, "Vui lòng chọn ảnh đại diện.", true);
	}

	/**
	 * Validates an upload exactly like {@link #processContent} (type by magic bytes, not animated, decodable, size
	 * limits) and returns it without private metadata, but builds no display or thumbnail variant. For private files
	 * that are stored as they are, such as license evidence.
	 */
	public static ProcessedImage processOriginalOnly(byte[] content) {
		return process(content, false, "Vui lòng chọn ảnh.", false);
	}

	/** Produces content variants without changing the format or enlarging the source image. */
	public static ProcessedImage processContent(byte[] content) {
		return process(content, false, "Vui lòng chọn ảnh.", true);
	}

	private static ProcessedImage process(byte[] content, boolean avatar, String missingMessage,
			boolean withVariants) {
		ImageType type = requireType(content, missingMessage);
		ByteBuffer containerExif = StaticImageFormat.requireNotAnimated(content, type);
		int orientation = ExifOrientation.read(content, type, containerExif);
		acquireSlot(MAX_WAIT);
		try {
			BufferedImage image = decode(content, type);
			if (!withVariants) {
				return new ProcessedImage(type, ImageMetadata.strip(content, type, orientation), null, null);
			}
			ImageType variantType = avatar ? ImageType.JPEG : type;
			byte[] display = variant(image, DISPLAY_MAX_SIDE, orientation, variantType);
			byte[] thumbnail = variant(image, THUMBNAIL_MAX_SIDE, orientation, variantType);
			// Everything after this reads the cleaned bytes, which end at the image's own end marker.
			byte[] original = ImageMetadata.strip(content, type, orientation);
			if (variantType == ImageType.PNG) {
				display = ImageMetadata.copyPngColor(original, display);
				thumbnail = ImageMetadata.copyPngColor(original, thumbnail);
			}
			return new ProcessedImage(type, original, display, thumbnail);
		}
		finally {
			PROCESSING_SLOT.release();
		}
	}

	/** 429 instead of an unbounded queue when other uploads keep the slot busy. */
	static void acquireSlot(Duration maxWait) {
		try {
			if (PROCESSING_SLOT.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS)) {
				return;
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		throw AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS, Map.of("retryAfterSeconds", 10));
	}

	private static byte[] variant(BufferedImage source, int maxSide, int orientation, ImageType type) {
		// The longest side is unchanged by rotation. Resize first so orientation never copies the full source raster.
		BufferedImage resized = fit(source, maxSide);
		return encode(ExifOrientation.apply(resized, orientation, type == ImageType.JPEG), type);
	}

	private static ImageType requireType(byte[] content, String missingMessage) {
		if (content == null || content.length == 0) {
			throw AppException.validation(FIELD, FieldErrorCode.REQUIRED, missingMessage);
		}
		if (content.length > MAX_BYTES) {
			throw AppException.validation(FIELD, FieldErrorCode.FILE_TOO_LARGE);
		}
		ImageType type = detect(content);
		if (type == null) {
			throw unsupported();
		}
		return type;
	}

	/** Returns the type whose signature starts {@code content}, or null when it is none of the accepted ones. */
	static ImageType detect(byte[] c) {
		if (c.length >= 3 && (c[0] & 0xFF) == 0xFF && (c[1] & 0xFF) == 0xD8 && (c[2] & 0xFF) == 0xFF) {
			return ImageType.JPEG;
		}
		if (c.length >= 8 && (c[0] & 0xFF) == 0x89 && c[1] == 0x50 && c[2] == 0x4E && c[3] == 0x47 && c[4] == 0x0D
				&& c[5] == 0x0A && c[6] == 0x1A && c[7] == 0x0A) {
			return ImageType.PNG;
		}
		if (c.length >= 6 && c[0] == 0x47 && c[1] == 0x49 && c[2] == 0x46 && c[3] == 0x38
				&& (c[4] == 0x37 || c[4] == 0x39) && c[5] == 0x61) {
			return ImageType.GIF;
		}
		// RIFF....WEBP
		if (c.length >= 12 && c[0] == 0x52 && c[1] == 0x49 && c[2] == 0x46 && c[3] == 0x46 && c[8] == 0x57
				&& c[9] == 0x45 && c[10] == 0x42 && c[11] == 0x50) {
			return ImageType.WEBP;
		}
		return null;
	}

	private static BufferedImage decode(byte[] content, ImageType type) {
		ImageReader reader = null;
		try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
			reader = readerFor(stream, type);
			reader.setInput(stream, false, true);
			long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
			if (pixels > MAX_PIXELS) {
				throw AppException.validation(FIELD, FieldErrorCode.FILE_TOO_LARGE,
						"Kích thước ảnh (pixel) vượt quá giới hạn cho phép.");
			}
			// An animated GIF is not a static image (UC-USR-003.1).
			if (type == ImageType.GIF && reader.getNumImages(true) > 1) {
				throw unsupported();
			}
			BufferedImage image = reader.read(0);
			if (image == null) {
				throw unsupported();
			}
			return image;
		}
		catch (IOException | RuntimeException ex) {
			if (ex instanceof AppException appException) {
				throw appException;
			}
			// Corrupt data, truncated file or an unsupported colour model (for example CMYK JPEG).
			throw unsupported();
		}
		finally {
			if (reader != null) {
				reader.dispose();
			}
		}
	}

	private static ImageReader readerFor(ImageInputStream stream, ImageType type) throws IOException {
		if (type == ImageType.WEBP) {
			// Keep untrusted WebP decoding on the existing Java reader even when a native writer is installed.
			return new WebPImageReaderSpi().createReaderInstance();
		}
		Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
		if (!readers.hasNext()) {
			throw unsupported();
		}
		return readers.next();
	}

	private static AppException unsupported() {
		return AppException.validation(FIELD, FieldErrorCode.UNSUPPORTED_FILE_TYPE,
				"Chỉ nhận JPEG, PNG, WEBP hoặc GIF tĩnh có magic bytes hợp lệ.");
	}

	/** Scales down to {@code maxSide} on the longest side, keeping transparency if present. */
	static BufferedImage fit(BufferedImage source, int maxSide) {
		int width = source.getWidth();
		int height = source.getHeight();
		int longest = Math.max(width, height);
		int imageType = source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
		if (longest <= maxSide) {
			return source.getType() == imageType ? source : scale(source, width, height, imageType);
		}
		double scale = (double) maxSide / longest;
		int targetWidth = Math.max(1, (int) Math.round(width * scale));
		int targetHeight = Math.max(1, (int) Math.round(height * scale));
		BufferedImage current = source;
		// Halving first keeps quality: a single bilinear step from a large image skips pixels and aliases.
		while (current.getWidth() / 2 >= targetWidth && current.getHeight() / 2 >= targetHeight) {
			current = scale(current, current.getWidth() / 2, current.getHeight() / 2, imageType);
		}
		return scale(current, targetWidth, targetHeight, imageType);
	}

	private static BufferedImage scale(BufferedImage source, int width, int height, int imageType) {
		BufferedImage scaled = new BufferedImage(width, height, imageType);
		Graphics2D graphics = scaled.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			graphics.drawImage(source, 0, 0, width, height, null);
		}
		finally {
			graphics.dispose();
		}
		return scaled;
	}

	private static byte[] encode(BufferedImage image, ImageType type) {
		if (type == ImageType.JPEG) {
			return encodeJpeg(image);
		}
		try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
			if (!ImageIO.write(image, type.extension(), bytes)) {
				throw new IllegalStateException("No image writer for " + type.contentType());
			}
			return bytes.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static byte[] encodeJpeg(BufferedImage image) {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
				ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
			ImageWriteParam parameters = writer.getDefaultWriteParam();
			parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			parameters.setCompressionQuality(JPEG_QUALITY);
			writer.setOutput(output);
			writer.write(null, new IIOImage(image, null, null), parameters);
			output.flush();
			return bytes.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		finally {
			writer.dispose();
		}
	}

}
