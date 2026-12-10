package com.mediq.common.storage;

import java.nio.ByteBuffer;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor.ImageType;

/** Inspects PNG and WebP container headers before decoding the image. */
final class StaticImageFormat {

	private static final int PNG_SIGNATURE_BYTES = 8;
	private static final int PNG_CHUNK_OVERHEAD = 12;
	private static final int PNG_ANIMATION_CONTROL = 0x6163544C; // acTL
	private static final int PNG_EXIF = 0x65584966; // eXIf
	private static final int PNG_END = 0x49454E44; // IEND

	private static final int RIFF_HEADER_BYTES = 8;
	private static final int WEBP_HEADER_BYTES = 12;
	private static final int WEBP_CHUNK_HEADER_BYTES = 8;
	private static final int WEBP_EXTENDED = 0x56503858; // VP8X
	private static final int WEBP_EXTENDED_BYTES = 10;
	private static final int WEBP_ANIMATION_FLAG = 0x02;
	private static final int WEBP_ANIMATION = 0x414E494D; // ANIM
	private static final int WEBP_ANIMATION_FRAME = 0x414E4D46; // ANMF
	private static final int WEBP_EXIF = 0x45584946; // EXIF

	private StaticImageFormat() {
	}

	/** Rejects animation headers and returns a bounded view of optional EXIF data in PNG or WebP. */
	static ByteBuffer requireNotAnimated(byte[] content, ImageType type) {
		return switch (type) {
			case PNG -> inspectPng(ByteBuffer.wrap(content));
			case WEBP -> inspectWebp(ByteBuffer.wrap(content));
			case GIF, JPEG -> null;
		};
	}

	private static ByteBuffer inspectPng(ByteBuffer input) {
		ByteBuffer exif = null;
		int offset = PNG_SIGNATURE_BYTES;
		while (input.limit() - offset >= PNG_CHUNK_OVERHEAD) {
			long length = Integer.toUnsignedLong(input.getInt(offset));
			int chunkType = input.getInt(offset + Integer.BYTES);
			if (length > input.limit() - offset - PNG_CHUNK_OVERHEAD || chunkType == PNG_ANIMATION_CONTROL) {
				throw unsupported();
			}
			if (chunkType == PNG_END) {
				if (length != 0) {
					throw unsupported();
				}
				return exif;
			}
			if (chunkType == PNG_EXIF && exif == null) {
				exif = input.slice(offset + 2 * Integer.BYTES, (int) length).asReadOnlyBuffer();
			}
			offset += PNG_CHUNK_OVERHEAD + (int) length;
		}
		throw unsupported();
	}

	private static ByteBuffer inspectWebp(ByteBuffer input) {
		if (input.limit() < WEBP_HEADER_BYTES) {
			throw unsupported();
		}
		// In RIFF, the file size starts after the first eight bytes and chunk sizes are little-endian.
		long end = RIFF_HEADER_BYTES + littleEndianSize(input, Integer.BYTES);
		if (end < WEBP_HEADER_BYTES || end > input.limit()) {
			throw unsupported();
		}
		ByteBuffer exif = null;
		int offset = WEBP_HEADER_BYTES;
		while (offset < end) {
			if (end - offset < WEBP_CHUNK_HEADER_BYTES) {
				throw unsupported();
			}
			int chunkType = input.getInt(offset);
			long length = littleEndianSize(input, offset + Integer.BYTES);
			long paddedLength = length + (length & 1);
			int payload = offset + WEBP_CHUNK_HEADER_BYTES;
			if (paddedLength > end - payload || chunkType == WEBP_ANIMATION || chunkType == WEBP_ANIMATION_FRAME) {
				throw unsupported();
			}
			if (chunkType == WEBP_EXTENDED
					&& (length < WEBP_EXTENDED_BYTES || (input.get(payload) & WEBP_ANIMATION_FLAG) != 0)) {
				throw unsupported();
			}
			if (chunkType == WEBP_EXIF && exif == null) {
				exif = input.slice(payload, (int) length).asReadOnlyBuffer();
			}
			offset = payload + (int) paddedLength;
		}
		return exif;
	}

	private static long littleEndianSize(ByteBuffer input, int offset) {
		return Integer.toUnsignedLong(Integer.reverseBytes(input.getInt(offset)));
	}

	private static AppException unsupported() {
		return AppException.validation("file", FieldErrorCode.UNSUPPORTED_FILE_TYPE,
				"Chỉ chấp nhận ảnh tĩnh JPEG, PNG, WEBP hoặc GIF hợp lệ.");
	}

}
