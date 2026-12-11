package com.mediq.content;

import java.util.UUID;

/** One tag attached to one content row; produced by the {@code *TagRepository} queries. */
public record TagRow(UUID contentId, UUID tagId, String name) {
}
