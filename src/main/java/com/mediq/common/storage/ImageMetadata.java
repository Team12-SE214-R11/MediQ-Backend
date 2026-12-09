package com.mediq.common.storage;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.zip.CRC32;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor.ImageType;

/**
 * Removes private metadata from an upload without re-encoding the pixels. Works from an allow list: only what is needed
 * to decode and display the image survives (pixels, color description, DPI, transparency and EXIF Orientation).
 * Anything after the end of the image is dropped.
 */
final class ImageMetadata {

	private static final Set<String> PNG_KEPT = Set.of("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP",
			"sBIT", "sRGB", "cICP", "mDCv", "cLLi", "bKGD", "pHYs");
	private static final Set<String> PNG_COLOR = Set.of("cHRM", "gAMA", "iCCP", "sRGB", "cICP");
	private static final Set<String> WEBP_KEPT = Set.of("VP8X", "VP8 ", "VP8L", "ALPH", "ICCP");
	private static final int PNG_SIGNATURE = 8;
	private static final int PNG_HEADER_END = 33; // signature and IHDR

	private ImageMetadata() {
	}

	/** @param orientation EXIF orientation to keep; 1 writes no EXIF at all */
	static byte[] strip(byte[] content, ImageType type, int orientation) {
		try {
			return switch (type) {
				case JPEG -> jpeg(content, orientation);
				case PNG -> png(content, orientation);
				case WEBP -> webp(content, orientation);
				case GIF -> gif(content);
			};
		}
		catch (IndexOutOfBoundsException | IllegalArgumentException ex) {
			// A structure we cannot walk could hide metadata, so it is not published.
			throw AppException.validation("file", FieldErrorCode.UNSUPPORTED_FILE_TYPE);
		}
	}

	/** A PNG variant keeps the pixel values of its source, so it needs the source's color description too. */
	static byte[] copyPngColor(byte[] source, byte[] variant) {
		// shortcut: variants are always RGB, so a grayscale source's gray profile cannot be attached; convert the
		// pixels instead if such uploads turn out to matter.
		if ((source[25] & 2) == 0) {
			return variant;
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(variant, 0, PNG_HEADER_END);
		for (int offset = PNG_SIGNATURE; offset + 12 <= source.length;) {
			int size = 12 + ByteBuffer.wrap(source).getInt(offset);
			if (PNG_COLOR.contains(name(source, offset + 4))) {
				out.write(source, offset, size);
			}
			offset += size;
		}
		out.write(variant, PNG_HEADER_END, variant.length - PNG_HEADER_END);
		return out.toByteArray();
	}

	private static byte[] jpeg(byte[] c, int orientation) {
		ByteArrayOutputStream out = new ByteArrayOutputStream(c.length);
		out.write(c, 0, 2);
		if (orientation != 1) {
			byte[] tiff = orientationTiff(orientation);
			out.writeBytes(new byte[] { -1, (byte) 0xe1, 0, (byte) (tiff.length + 8), 'E', 'x', 'i', 'f', 0, 0 });
			out.writeBytes(tiff);
		}
		int offset = 2;
		while (offset + 1 < c.length) {
			int marker = c[offset + 1] & 0xff;
			if ((c[offset] & 0xff) != 0xff || marker == 0xff || marker == 0) {
				offset++; // fill or stray bytes between segments
				continue;
			}
			if (marker == 0xd9) {
				out.write(c, offset, 2);
				break;
			}
			if (marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7)) {
				out.write(c, offset, 2);
				offset += 2;
				continue;
			}
			int end = offset + 2 + (((c[offset + 2] & 0xff) << 8) | (c[offset + 3] & 0xff));
			if (end < offset + 4 || end > c.length) {
				throw new IllegalArgumentException("Bad JPEG segment length");
			}
			if (marker == 0xda) {
				// The scan data runs up to the next marker that is neither a stuffed byte nor a restart.
				while (end < c.length && !((c[end] & 0xff) == 0xff && end + 1 < c.length && c[end + 1] != 0
						&& (c[end + 1] & 0xf8) != 0xd0)) {
					end++;
				}
				out.write(c, offset, end - offset);
			}
			else if (marker == 0xe0 && startsWith(c, offset + 4, "JFIF\0") && end - offset >= 18) {
				// Keep the density but not the optional JFIF thumbnail.
				out.writeBytes(new byte[] { -1, (byte) 0xe0, 0, 16 });
				out.write(c, offset + 4, 12);
				out.writeBytes(new byte[2]);
			}
			else if (keepJpegSegment(c, offset, marker)) {
				out.write(c, offset, end - offset);
			}
			offset = end;
		}
		return out.toByteArray();
	}

	/** Every APPn and comment is dropped except the ICC profile and Adobe's color transform. */
	private static boolean keepJpegSegment(byte[] c, int offset, int marker) {
		if (marker == 0xe2) {
			return startsWith(c, offset + 4, "ICC_PROFILE\0");
		}
		if (marker == 0xee) {
			return startsWith(c, offset + 4, "Adobe");
		}
		return marker != 0xfe && (marker < 0xe0 || marker > 0xef);
	}

	private static byte[] png(byte[] c, int orientation) {
		ByteArrayOutputStream out = new ByteArrayOutputStream(c.length);
		out.write(c, 0, PNG_SIGNATURE);
		for (int offset = PNG_SIGNATURE; offset + 12 <= c.length;) {
			int size = 12 + ByteBuffer.wrap(c).getInt(offset);
			if (size < 12 || size > c.length - offset) {
				throw new IllegalArgumentException("Bad PNG chunk length");
			}
			String name = name(c, offset + 4);
			if (PNG_KEPT.contains(name)) {
				out.write(c, offset, size);
			}
			if (name.equals("IHDR") && orientation != 1) {
				byte[] tiff = orientationTiff(orientation);
				byte[] body = ByteBuffer.allocate(4 + tiff.length)
					.put("eXIf".getBytes(StandardCharsets.US_ASCII))
					.put(tiff)
					.array();
				CRC32 crc = new CRC32();
				crc.update(body);
				out.writeBytes(ByteBuffer.allocate(4).putInt(tiff.length).array());
				out.writeBytes(body);
				out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
			}
			if (name.equals("IEND")) {
				break;
			}
			offset += size;
		}
		return out.toByteArray();
	}

	private static byte[] webp(byte[] c, int orientation) {
		ByteBuffer in = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN);
		int end = 8 + in.getInt(4);
		ByteArrayOutputStream out = new ByteArrayOutputStream(c.length);
		out.write(c, 0, 12);
		boolean extended = false;
		for (int offset = 12; offset + 8 <= end;) {
			int length = in.getInt(offset + 4);
			int size = 8 + length + (length & 1);
			if (length < 0 || size > end - offset) {
				throw new IllegalArgumentException("Bad WebP chunk length");
			}
			String name = name(c, offset);
			if (name.equals("VP8X")) {
				extended = true;
				byte[] header = java.util.Arrays.copyOfRange(c, offset, offset + size);
				header[8] &= ~0x0c; // no EXIF, no XMP
				if (orientation != 1) {
					header[8] |= 0x08;
				}
				out.writeBytes(header);
			}
			else if (WEBP_KEPT.contains(name)) {
				out.write(c, offset, size);
			}
			offset += size;
		}
		// EXIF is only valid in the extended format; a simple file had none that viewers would apply.
		if (extended && orientation != 1) {
			byte[] tiff = orientationTiff(orientation);
			out.writeBytes(new byte[] { 'E', 'X', 'I', 'F', (byte) tiff.length, 0, 0, 0 });
			out.writeBytes(tiff);
		}
		byte[] result = out.toByteArray();
		ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).putInt(4, result.length - 8);
		return result;
	}

	private static byte[] gif(byte[] c) {
		ByteArrayOutputStream out = new ByteArrayOutputStream(c.length);
		int offset = 13 + colorTableSize(c[10]);
		out.write(c, 0, offset);
		while (offset < c.length) {
			int start = offset;
			boolean keep = true;
			if (c[offset] == 0x2c) { // image
				offset = skipSubBlocks(c, offset + 10 + colorTableSize(c[offset + 9]) + 1);
			}
			else if (c[offset] == 0x21) { // extension: graphic control and the ICC profile stay
				int label = c[offset + 1] & 0xff;
				keep = label == 0xf9 || (label == 0xff && startsWith(c, offset + 3, "ICCRGBG1012"));
				offset = skipSubBlocks(c, offset + 2);
			}
			else {
				break; // trailer, or data that is not a GIF block
			}
			if (keep) {
				out.write(c, start, offset - start);
			}
		}
		out.write(0x3b);
		return out.toByteArray();
	}

	private static int colorTableSize(byte flags) {
		return (flags & 0x80) == 0 ? 0 : 3 << ((flags & 7) + 1);
	}

	private static int skipSubBlocks(byte[] c, int offset) {
		while (c[offset] != 0) {
			offset += 1 + (c[offset] & 0xff);
		}
		return offset + 1;
	}

	/** A TIFF block holding nothing but the Orientation tag. */
	private static byte[] orientationTiff(int orientation) {
		return ByteBuffer.allocate(26)
			.putShort((short) 0x4d4d).putShort((short) 42).putInt(8)
			.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1)
			.putShort((short) orientation).putShort((short) 0).putInt(0)
			.array();
	}

	private static String name(byte[] c, int offset) {
		return new String(c, offset, 4, StandardCharsets.ISO_8859_1);
	}

	private static boolean startsWith(byte[] c, int offset, String prefix) {
		return offset + prefix.length() <= c.length
				&& new String(c, offset, prefix.length(), StandardCharsets.ISO_8859_1).equals(prefix);
	}

}
