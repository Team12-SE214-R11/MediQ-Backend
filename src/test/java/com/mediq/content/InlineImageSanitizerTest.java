package com.mediq.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.mediq.common.api.ImageInfo;
import org.junit.jupiter.api.Test;

class InlineImageSanitizerTest {

	private static final UUID ID = UUID.fromString("f1e2d3c4-b5a6-4980-8a2b-3c4d5e6f7a8b");
	private static final String SITE = "https://mediq.example.test";
	private static final String MEDIA = "https://media.example.test/media";
	private static final String PATH = "/media/content/" + ID + "/display.webp";
	private static final String DISPLAY = "https://media.example.test" + PATH;
	private static final String QUERY = "?expires=1796778000&signature=" + "a".repeat(43);
	private static final String PREVIEW_PATH = "/api/v1/images/" + ID + "/preview/display";
	private static final ImageInfo ATTACHMENT = new ImageInfo(ID, DISPLAY.replace("display", "original"), DISPLAY,
			DISPLAY.replace("display", "thumbnail"));

	private final InlineImageSanitizer sanitizer = new InlineImageSanitizer(SITE, MEDIA);

	@Test
	void retainsMarkdownAndAttachedImagesWhileRemovingOtherImages() {
		String content = "**Ghi chú**\n\n- ![Ảnh](" + DISPLAY + ")\n- ![Ảnh nhỏ](" + PATH + ")\n"
				+ "\nA![ngoài](https://elsewhere.example.test/a.png)B![khác](/media/content/other/display.webp)C\n"
				+ "\n`![literal](https://elsewhere.example.test/image.png)`";
		String expected = "**Ghi chú**\n\n- ![Ảnh](" + DISPLAY + ")\n- ![Ảnh nhỏ](" + PATH + ")\n"
				+ "\nABC\n\n`![literal](https://elsewhere.example.test/image.png)`";

		assertThat(sanitizer.sanitize(content, List.of(ATTACHMENT))).isEqualTo(expected);
	}

	@Test
	void normalizesPreviewImagesToTheirConfirmedVariantAndRemovesPreviewDefinitions() {
		String content = "![direct](" + SITE + PREVIEW_PATH + QUERY + ")\n\n"
				+ "![reference][photo]\n\n[photo]: " + PREVIEW_PATH.replace("display", "thumbnail") + QUERY;

		assertThat(sanitizer.sanitize(content, List.of(ATTACHMENT)))
			.contains("![direct](" + DISPLAY + ")", "![reference](" + ATTACHMENT.thumbnailUrl() + ")")
			.doesNotContain("signature=", "[photo]:");
	}

	@Test
	void rejectsLookalikeOriginsAndMismatchedVariantsAndAttachments() {
		String content = "A![wrong host](https://mediq.example.test.evil.test" + PREVIEW_PATH + QUERY + ")"
				+ "B![wrong port](https://mediq.example.test:444" + PREVIEW_PATH + QUERY + ")"
				+ "C![protocol relative](//mediq.example.test" + PREVIEW_PATH + QUERY + ")"
				+ "D![unexpected variant](" + PREVIEW_PATH.replace("display", "other") + QUERY + ")"
				+ "E![unexpected id](" + PREVIEW_PATH.replace(ID.toString(), UUID.randomUUID().toString()) + QUERY + ")"
				+ "F![different URL](" + DISPLAY + "?query=1)G";

		assertThat(sanitizer.sanitize(content, List.of(ATTACHMENT))).isEqualTo("ABCDEFG");
		assertThat(sanitizer.sanitize("![no attachment](" + DISPLAY + ")", List.of())).isEmpty();
	}

	@Test
	void stripsRawHtmlAndExternalReferenceImagesWhileKeepingOrdinaryLinks() {
		String content = "A<img src=\"https://evil.example.test/a.png\">B![bad][site]C [link][site]\n\n"
				+ "[site]: https://evil.example.test/a.png\n\n"
				+ "<picture>\n<img src=\"https://evil.example.test/b.png\">\n</picture>\n\nD";

		assertThat(sanitizer.sanitize(content, List.of()))
			.contains("ABC [link][site]", "[site]: https://evil.example.test/a.png", "D")
			.doesNotContain("<picture>", "<img", "![bad]");
	}

	@Test
	void removalCannotActivateAnExternalImage() {
		String content = "A!<em></em>[after](https://evil.example.test/a.png)B";

		assertThat(sanitizer.sanitize(content, List.of())).isEqualTo("AB");
	}

}
