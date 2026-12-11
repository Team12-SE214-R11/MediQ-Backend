package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.dto.QuestionDetail;
import com.mediq.content.dto.QuestionSummary;
import com.mediq.content.dto.SaveQuestionRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Question endpoints under {@code /api/v1/questions} (API-SOC-01..05). ADMIN may only read one question (BR-03). */
@RestController
@RequestMapping("/questions")
public class QuestionController {

	private final QuestionService questionService;

	public QuestionController(QuestionService questionService) {
		this.questionService = questionService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public CursorPaginationResponse<QuestionSummary> list(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) UUID tagId, @Valid CursorQuery query) {
		return questionService.list(UUID.fromString(jwt.getSubject()), tagId, query);
	}

	@PostMapping
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public ResponseEntity<QuestionDetail> create(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody SaveQuestionRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(questionService.create(UUID.fromString(jwt.getSubject()), request));
	}

	@GetMapping("/{questionId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public QuestionDetail get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID questionId) {
		return questionService.get(UUID.fromString(jwt.getSubject()), questionId);
	}

	@PutMapping("/{questionId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR') and hasPermission(#questionId, 'QUESTION', 'WRITE')")
	public QuestionDetail edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID questionId,
			@Valid @RequestBody SaveQuestionRequest request) {
		return questionService.edit(UUID.fromString(jwt.getSubject()), questionId, request);
	}

	@DeleteMapping("/{questionId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR') and hasPermission(#questionId, 'QUESTION', 'DELETE')")
	public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID questionId) {
		questionService.delete(UUID.fromString(jwt.getSubject()), questionId);
		return ResponseEntity.noContent().build();
	}

}
