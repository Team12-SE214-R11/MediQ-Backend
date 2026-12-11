package com.mediq.verification.dto;

/** One evidence file of a submission, read from the multipart request. */
public record UploadedFile(String filename, byte[] content) {
}
