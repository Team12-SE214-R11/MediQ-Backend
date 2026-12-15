package com.mediq.content.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

/** A specialty tag ({@code tags}). Tag management belongs to {@code moderation}; content only reads and attaches. */
@Entity
@Table(name = "tags")
public class Tag {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "name", nullable = false, length = 100)
	private String name;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Tag() {
	}

	public Tag(String name) {
		this.name = Objects.requireNonNull(name, "name");
	}

	public boolean isActive() {
		return deletedAt == null;
	}

	/** Marks this tag as soft-deleted without affecting existing content associations (BR-17). */
	public void markDeleted(Instant at) {
		this.deletedAt = Objects.requireNonNull(at, "at");
	}

	public UUID getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getDeletedAt() {
		return deletedAt;
	}

}
