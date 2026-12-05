package com.mediq.auth.dto;

import com.mediq.common.api.ValidDisplayName;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request payload for {@code POST /api/v1/auth/register} (API-AUTH-01, UC-AUTH-001). */
public record RegisterRequest(
		@NotBlank
		@Size(max = 254)
		@Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "INVALID_FORMAT")
		String email,

		@NotBlank
		@Size(min = 3, max = 50)
		@Pattern(regexp = "^[A-Za-z0-9._-]*$", message = "INVALID_FORMAT")
		String username,

		@NotBlank
		@Size(min = 3, max = 100)
		@ValidDisplayName
		String displayName,

		@NotBlank
		@ValidNewPassword
		String password) {
}
