package com.mediq.common.storage;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;

/**
 * Validates an uploaded image and produces its three variants (CI-05): the file as uploaded, {@code display} (longest
 * side at most 1920 px) and {@code thumbnail} (at most 400 px), both keeping the aspect ratio.
 *
 * <p>The file type comes from the magic bytes, never from the file name or the declared Content-Type (NFR-04.11).
 * {@code display} and {@code thumbnail} are always JPEG: transparency is flattened onto white, so the URL of a variant
 * can be derived from the storage prefix alone. WebP input needs an ImageIO WebP reader on the classpath.
 */
public final class ImageVariantProcessor {

	public static final int MAX_BYTES = 10 * 1024 * 1024;
	public static final int DISPLAY_MAX_SIDE = 1920;
	public static final int THUMBNAIL_MAX_SIDE = 400;
	/** Guards against decompression bombs: a small file can declare a huge canvas. */
	static final long MAX_PIXELS = 40_000_000L;

	private static final float JPEG_QUALITY = 0.85f;
	private static final String FIELD = "file";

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

	/** The result: {@code display} and {@code thumbnail} are JPEG bytes, {@code original} is the upload unchanged. */
	public record ProcessedImage(ImageType type, byte[] original, byte[] display, byte[] thumbnail) {
	}

	private ImageVariantProcessor() {
	}

	/**
	 * @throws AppException 422 {@code VALIDATION_FAILED} on {@code file}: REQUIRED, FILE_TOO_LARGE or
	 *         UNSUPPORTED_FILE_TYPE
	 */
	public static ProcessedImage process(byte[] content) {
		if (content == null || content.length == 0) {
			throw AppException.validation(FIELD, FieldErrorCode.REQUIRED, "Vui lòng chọn ảnh đại diện.");
		}
		if (content.length > MAX_BYTES) {
			throw AppException.validation(FIELD, FieldErrorCode.FILE_TOO_LARGE);
		}
		ImageType type = detect(content);
		if (type == null) {
			throw unsupported();
		}
		BufferedImage image = decode(content, type);
		return new ProcessedImage(type, content, encodeJpeg(fit(image, DISPLAY_MAX_SIDE)),
				encodeJpeg(fit(image, THUMBNAIL_MAX_SIDE)));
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
			Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
			if (!readers.hasNext()) {
				throw unsupported();
			}
			reader = readers.next();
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

	private static AppException unsupported() {
		return AppException.validation(FIELD, FieldErrorCode.UNSUPPORTED_FILE_TYPE,
				"Chỉ nhận JPEG, PNG, WEBP hoặc GIF tĩnh có magic bytes hợp lệ.");
	}

	/** Scales down to {@code maxSide} on the longest side (never up) and flattens transparency onto white. */
	static BufferedImage fit(BufferedImage source, int maxSide) {
		int width = source.getWidth();
		int height = source.getHeight();
		int longest = Math.max(width, height);
		BufferedImage current = flatten(source);
		if (longest <= maxSide) {
			return current;
		}
		double scale = (double) maxSide / longest;
		int targetWidth = Math.max(1, (int) Math.round(width * scale));
		int targetHeight = Math.max(1, (int) Math.round(height * scale));
		// Halving first keeps quality: a single bilinear step from a large image skips pixels and aliases.
		while (current.getWidth() / 2 >= targetWidth && current.getHeight() / 2 >= targetHeight) {
			current = scale(current, current.getWidth() / 2, current.getHeight() / 2);
		}
		return scale(current, targetWidth, targetHeight);
	}

	private static BufferedImage flatten(BufferedImage source) {
		BufferedImage rgb = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = rgb.createGraphics();
		try {
			graphics.setColor(Color.WHITE);
			graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
			graphics.drawImage(source, 0, 0, null);
		}
		finally {
			graphics.dispose();
		}
		return rgb;
	}

	private static BufferedImage scale(BufferedImage source, int width, int height) {
		BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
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
