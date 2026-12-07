package com.mediq.content;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import com.mediq.common.api.AppException;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ImageProcessingService.ImageVariant;
import com.mediq.content.internal.ImagePreviewSigner;
import com.mediq.content.internal.MediaValidationService;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

// Explicit paths allow the public media route to live outside the REST API prefix.
@Controller
public class ImageController {

	private final MediaValidationService validation;
	private final ImageProcessingService images;
	private final ImagePreviewSigner previews;
	private final StorageAdapter storage;

	public ImageController(MediaValidationService validation, ImageProcessingService images, ImagePreviewSigner previews,
			StorageAdapter storage) {
		this.validation = validation;
		this.images = images;
		this.previews = previews;
		this.storage = storage;
	}

	@PostMapping(value = "/api/v1/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseBody
	@ResponseStatus(HttpStatus.CREATED)
	public ImageInfo upload(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file) {
		UUID uploaderId = UUID.fromString(jwt.getSubject());
		UUID imageId = images.upload(uploaderId, validation.validate(file));
		long expires = previews.expiresAt();
		return new ImageInfo(imageId, previewUrl(uploaderId, imageId, "original", expires),
				previewUrl(uploaderId, imageId, "display", expires), previewUrl(uploaderId, imageId, "thumbnail", expires));
	}

	@GetMapping("/api/v1/images/{imageId}/preview/{variant}")
	public ResponseEntity<InputStreamResource> preview(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID imageId,
			@PathVariable String variant, @RequestParam("expires") long expires,
			@RequestParam("signature") String signature, HttpServletRequest request) {
		UUID uploaderId = UUID.fromString(jwt.getSubject());
		if (!previews.isValid(uploaderId, imageId, variant, expires, signature)) {
			throw AppException.notFound();
		}
		return serve(images.pendingVariant(uploaderId, imageId, variant), request);
	}

	@GetMapping("/media/content/{imageId}/{filename}")
	public ResponseEntity<InputStreamResource> confirmed(@PathVariable UUID imageId, @PathVariable String filename,
			HttpServletRequest request) {
		return serve(images.publicVariant(imageId, filename), request);
	}

	private String previewUrl(UUID uploaderId, UUID imageId, String variant, long expires) {
		return ServletUriComponentsBuilder.fromCurrentContextPath()
			.pathSegment("api", "v1", "images", imageId.toString(), "preview", variant)
			.queryParam("expires", expires)
			.queryParam("signature", previews.sign(uploaderId, imageId, variant, expires))
			.toUriString();
	}

	private ResponseEntity<InputStreamResource> serve(ImageVariant variant, HttpServletRequest request) {
		ResponseEntity.BodyBuilder response = ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(variant.mimeType()))
			.cacheControl(CacheControl.noStore());
		if (HttpMethod.HEAD.matches(request.getMethod())) {
			return response.build();
		}
		return response.body(new InputStreamResource(storage.openPublic(variant.key())));
	}

}
