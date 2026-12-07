package com.mediq.content.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.storage.ImageVariantProcessor;
import org.apache.tika.Tika;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class MediaValidationService {

	private static final String FILE_FIELD = "file";
	private static final Set<String> ACCEPTED_TYPES = Set.of("image/jpeg", "image/png", "image/webp", "image/gif");

	private final Tika tika = new Tika();

	/** Reads a bounded upload and compares the detected MIME type to the multipart Content-Type. */
	public byte[] validate(MultipartFile file) {
		if (file == null || file.isEmpty()) {
			throw AppException.validation(FILE_FIELD, FieldErrorCode.REQUIRED);
		}
		if (file.getSize() > ImageVariantProcessor.MAX_BYTES) {
			throw AppException.validation(FILE_FIELD, FieldErrorCode.FILE_TOO_LARGE);
		}

		try (InputStream input = file.getInputStream()) {
			byte[] content = input.readNBytes(ImageVariantProcessor.MAX_BYTES + 1);
			if (content.length > ImageVariantProcessor.MAX_BYTES) {
				throw AppException.validation(FILE_FIELD, FieldErrorCode.FILE_TOO_LARGE);
			}
			String detectedType = tika.detect(new ByteArrayInputStream(content));
			if (!ACCEPTED_TYPES.contains(detectedType) || !matchesContentType(detectedType, file.getContentType())) {
				throw AppException.validation(FILE_FIELD, FieldErrorCode.UNSUPPORTED_FILE_TYPE);
			}
			return content;
		}
		catch (IOException ex) {
			throw AppException.validation(FILE_FIELD, FieldErrorCode.UNSUPPORTED_FILE_TYPE);
		}
	}

	private static boolean matchesContentType(String detectedType, String contentType) {
		if (contentType == null) {
			return false;
		}
		try {
			return MediaType.parseMediaType(detectedType).equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
		}
		catch (InvalidMediaTypeException ex) {
			return false;
		}
	}

}
