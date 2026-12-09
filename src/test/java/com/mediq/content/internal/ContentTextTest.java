package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContentTextTest {

	@Test
	void excerptRemovesMarkdownMarksLinksAndCodeFences() {
		String markdown = "## Tổng quan\n**Tăng huyết áp** là bệnh [phổ biến](https://example.test/a).\n```\ncode\n```\n> ghi chú";

		assertThat(ContentText.excerpt(markdown)).isEqualTo("Tổng quan Tăng huyết áp là bệnh phổ biến. ghi chú");
	}

	@Test
	void excerptTruncatesLongTextOnACodePointBoundary() {
		String excerpt = ContentText.excerpt("á".repeat(500));

		assertThat(excerpt).hasSize(ContentText.EXCERPT_LENGTH + 1).endsWith("…");
	}

	@Test
	void excerptKeepsShortTextAsIs() {
		assertThat(ContentText.excerpt("Đau đầu kéo dài")).isEqualTo("Đau đầu kéo dài");
	}

	@Test
	void escapeLikeNeutralisesWildcardsAndTheEscapeCharacter() {
		assertThat(ContentText.escapeLike("100%_a!b")).isEqualTo("100!%!_a!!b");
	}

}
