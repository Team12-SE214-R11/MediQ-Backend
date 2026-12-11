package com.mediq.content.entity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Immutable snapshot of one version of a question, article or comment ({@code revisions}, BR-16). The database
 * rejects UPDATE and DELETE, so the entity has no mutators. Revision 1 is written together with the content.
 */
@Entity
@Table(name = "revisions")
public class Revision {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "editor_id", nullable = false, updatable = false)
	private UUID editorId;

	@Enumerated(EnumType.STRING)
	@Column(name = "content_type", nullable = false, updatable = false, length = 50)
	private ContentType contentType;

	@Column(name = "content_id", nullable = false, updatable = false)
	private UUID contentId;

	@Column(name = "number", nullable = false, updatable = false)
	private int number;

	@Column(name = "title_snapshot", updatable = false, length = 300)
	private String titleSnapshot;

	@Column(name = "body_snapshot", nullable = false, updatable = false, length = 50000)
	private String bodySnapshot;

	/** Image ids in the order the author gave them; DETACHED images stay referenced here (BR-21). */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "image_ids", nullable = false, updatable = false, columnDefinition = "uuid[]")
	private List<UUID> imageIds;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	protected Revision() {
	}

	public Revision(UUID editorId, ContentType contentType, UUID contentId, int number, String titleSnapshot,
			String bodySnapshot, List<UUID> imageIds) {
		this.editorId = Objects.requireNonNull(editorId, "editorId");
		this.contentType = Objects.requireNonNull(contentType, "contentType");
		this.contentId = Objects.requireNonNull(contentId, "contentId");
		this.number = number;
		this.titleSnapshot = titleSnapshot;
		this.bodySnapshot = Objects.requireNonNull(bodySnapshot, "bodySnapshot");
		this.imageIds = List.copyOf(imageIds);
	}

	public UUID getId() {
		return id;
	}

	public UUID getEditorId() {
		return editorId;
	}

	public ContentType getContentType() {
		return contentType;
	}

	public UUID getContentId() {
		return contentId;
	}

	public int getNumber() {
		return number;
	}

	public String getTitleSnapshot() {
		return titleSnapshot;
	}

	public String getBodySnapshot() {
		return bodySnapshot;
	}

	public List<UUID> getImageIds() {
		return imageIds;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	/** Matches {@code chk_revisions_content_type}. */
	public enum ContentType {
		QUESTION,
		ARTICLE,
		COMMENT
	}

}
