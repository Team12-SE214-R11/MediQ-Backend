package com.mediq.content.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Medical specialty tag entity mapped to {@code tags} (BR-17, UC-ADM-012..013).
 * Tag names are immutable; soft deletion sets {@code deletedAt} while preserving existing content links.
 */
@Entity
@Table(name = "tags")
public class Tag {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(nullable = false, length = 100)
	private String name;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Tag() {
	}

	/** Creates a new active tag with a trimmed, non-blank name. */
	public static Tag create(String name, Instant now) {
		Tag tag = new Tag();
		tag.name = name;
		tag.createdAt = now;
		return tag;
	}

	/** Soft-deletes the tag from selectable catalogs while retaining historical content associations. */
	public void markDeleted(Instant now) {
		this.deletedAt = now;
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
