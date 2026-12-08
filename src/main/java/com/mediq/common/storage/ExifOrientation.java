package com.mediq.common.storage;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import com.mediq.common.storage.ImageVariantProcessor.ImageType;

/** Reads only the inline Orientation tag in EXIF's first TIFF directory, ignoring other metadata. */
final class ExifOrientation {

	private static final int NORMAL = 1;
	private static final int TIFF_HEADER_SIZE = 8;
	private static final int TIFF_ENTRY_SIZE = 12;
	private static final int ORIENTATION_TAG = 0x0112;
	private static final int TIFF_SHORT = 3;
	private static final int EXIF_IDENTIFIER_SIZE = 6;

	private ExifOrientation() {
	}

	static int read(byte[] content, ImageType type, ByteBuffer containerExif) {
		ByteBuffer exif = type == ImageType.JPEG ? jpegExif(content) : containerExif;
		if (exif == null) {
			return NORMAL;
		}
		ByteBuffer tiff = exif.slice();
		// JPEG uses an Exif\0\0 identifier. WebP encoders may retain it when copying EXIF from JPEG.
		if (hasExifIdentifier(tiff)) {
			tiff = tiff.slice(EXIF_IDENTIFIER_SIZE, tiff.limit() - EXIF_IDENTIFIER_SIZE);
		}
		if (tiff.limit() < TIFF_HEADER_SIZE) {
			return NORMAL;
		}
		switch (tiff.getShort(0)) {
			case 0x4949 -> tiff.order(ByteOrder.LITTLE_ENDIAN);
			case 0x4d4d -> tiff.order(ByteOrder.BIG_ENDIAN);
			default -> { return NORMAL; }
		}
		if (tiff.getShort(2) != 42) {
			return NORMAL;
		}
		int directory = tiff.getInt(4);
		if (directory < TIFF_HEADER_SIZE || directory > tiff.limit() - Short.BYTES) {
			return NORMAL;
		}
		int entryCount = Short.toUnsignedInt(tiff.getShort(directory));
		int firstEntry = directory + Short.BYTES;
		if (entryCount > (tiff.limit() - firstEntry) / TIFF_ENTRY_SIZE) {
			return NORMAL;
		}
		for (int index = 0; index < entryCount; index++) {
			int entry = firstEntry + index * TIFF_ENTRY_SIZE;
			if (tiff.getShort(entry) == ORIENTATION_TAG && tiff.getShort(entry + 2) == TIFF_SHORT
					&& tiff.getInt(entry + 4) == 1) {
				int orientation = tiff.getShort(entry + 8);
				return orientation >= 1 && orientation <= 8 ? orientation : NORMAL;
			}
		}
		return NORMAL;
	}

	private static ByteBuffer jpegExif(byte[] content) {
		// Read markers after SOI and stop at the first scan. The compressed image does not contain EXIF segments.
		int offset = 2;
		while (offset < content.length && content[offset] == (byte) 0xff) {
			do {
				offset++;
			} while (offset < content.length && content[offset] == (byte) 0xff);
			if (offset >= content.length - 2) {
				return null;
			}
			int marker = Byte.toUnsignedInt(content[offset++]);
			if (marker == 0xda || marker == 0xd9) {
				return null;
			}
			int length = (Byte.toUnsignedInt(content[offset]) << 8) | Byte.toUnsignedInt(content[offset + 1]);
			if (length < 2 || length > content.length - offset) {
				return null;
			}
			if (marker == 0xe1 && length >= Short.BYTES + EXIF_IDENTIFIER_SIZE) {
				ByteBuffer segment = ByteBuffer.wrap(content, offset + Short.BYTES, length - Short.BYTES).slice();
				if (hasExifIdentifier(segment)) {
					return segment;
				}
			}
			offset += length;
		}
		return null;
	}

	private static boolean hasExifIdentifier(ByteBuffer bytes) {
		return bytes.limit() >= EXIF_IDENTIFIER_SIZE && bytes.getInt(0) == 0x45786966 && bytes.getShort(4) == 0;
	}

	/** Applies EXIF's eight orientations to the resized variant and composites JPEG transparency onto white. */
	static BufferedImage apply(BufferedImage image, int orientation, boolean jpeg) {
		boolean flatten = jpeg && image.getColorModel().hasAlpha();
		if (orientation == NORMAL && !flatten) {
			return image;
		}
		int width = image.getWidth();
		int height = image.getHeight();
		boolean swapsAxes = orientation >= 5;
		BufferedImage variant = new BufferedImage(swapsAxes ? height : width, swapsAxes ? width : height,
				jpeg ? BufferedImage.TYPE_INT_RGB : image.getType());
		Graphics2D graphics = variant.createGraphics();
		try {
			if (flatten) {
				graphics.setColor(Color.WHITE);
				graphics.fillRect(0, 0, variant.getWidth(), variant.getHeight());
			}
			graphics.drawImage(image, transform(orientation, width, height), null);
		}
		finally {
			graphics.dispose();
		}
		return variant;
	}

	private static AffineTransform transform(int orientation, int width, int height) {
		return switch (orientation) {
			case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0); // horizontal reflection
			case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
			case 4 -> new AffineTransform(1, 0, 0, -1, 0, height); // vertical reflection
			case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0); // main-diagonal reflection
			case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
			case 7 -> new AffineTransform(0, -1, -1, 0, height, width); // opposite-diagonal reflection
			case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
			default -> new AffineTransform();
		};
	}
}
