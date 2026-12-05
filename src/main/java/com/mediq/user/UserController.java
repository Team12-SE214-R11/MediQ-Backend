package com.mediq.user;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.user.dto.DeleteAccountRequest;
import com.mediq.user.dto.PublicProfile;
import com.mediq.user.dto.UpdateProfileRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Profile endpoints under {@code /api/v1/users}. Only NORMAL_USER and VERIFIED_DOCTOR may call them; ADMIN gets
 * {@code ROLE_NOT_ALLOWED} (REQ-USR-001..003). A suspended account never reaches here: its tokens are revoked.
 */
@RestController
@RequestMapping("/users")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class UserController {

	private final UserProfileService userProfileService;
	private final AccountDeletionService accountDeletionService;
	private final RefreshCookieFactory refreshCookieFactory;

	public UserController(UserProfileService userProfileService, AccountDeletionService accountDeletionService,
			RefreshCookieFactory refreshCookieFactory) {
		this.userProfileService = userProfileService;
		this.accountDeletionService = accountDeletionService;
		this.refreshCookieFactory = refreshCookieFactory;
	}

	/** Own profile (API-USR-01, UC-USR-001.1). */
	@GetMapping("/me")
	public PublicProfile getOwnProfile(@AuthenticationPrincipal Jwt jwt) {
		return userProfileService.getOwnProfile(UUID.fromString(jwt.getSubject()));
	}

	/** Updates display name and bio (API-USR-02, UC-USR-001.2). */
	@PatchMapping("/me")
	public PublicProfile updateOwnProfile(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody UpdateProfileRequest request) {
		if (!request.unknownFieldNames().isEmpty()) {
			throw AppException.validation(request.unknownFieldNames().iterator().next(), FieldErrorCode.INVALID_FORMAT,
					"Trường này không được phép thay đổi qua endpoint này.");
		}
		if (request.isBioExplicitNull()) {
			throw AppException.validation("bio", FieldErrorCode.INVALID_FORMAT,
					"Bio phải là chuỗi; dùng chuỗi rỗng để xoá.");
		}
		return userProfileService.updateOwnProfile(UUID.fromString(jwt.getSubject()), request.getDisplayName(),
				request.getBio());
	}

	/** Uploads or replaces the avatar (API-USR-04, UC-USR-003.1). */
	@PutMapping(path = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ImageInfo updateAvatar(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file) {
		try {
			return userProfileService.updateAvatar(UUID.fromString(jwt.getSubject()), file.getBytes());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Removes the avatar; 204 even when there was none (API-USR-05, UC-USR-003.2). */
	@DeleteMapping("/me/avatar")
	public ResponseEntity<Void> deleteAvatar(@AuthenticationPrincipal Jwt jwt) {
		userProfileService.deleteAvatar(UUID.fromString(jwt.getSubject()));
		return ResponseEntity.noContent().build();
	}

	/**
	 * Deletes the caller's own account after password confirmation (API-USR-06, UC-USR-004). The response clears the
	 * refresh cookie with the path it was issued under.
	 */
	@DeleteMapping("/me")
	public ResponseEntity<Void> deleteOwnAccount(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody DeleteAccountRequest request) {
		accountDeletionService.deleteOwnAccount(UUID.fromString(jwt.getSubject()), request.password());
		return ResponseEntity.noContent()
			.header(HttpHeaders.SET_COOKIE, refreshCookieFactory.clear().toString())
			.build();
	}

	/** Public profile of another member (API-USR-03, UC-USR-002). A malformed id is a 422 on {@code userId}. */
	@GetMapping("/{userId}")
	public PublicProfile getPublicProfile(@PathVariable UUID userId) {
		return userProfileService.getPublicProfile(userId);
	}

}
