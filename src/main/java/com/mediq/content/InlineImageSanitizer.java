package com.mediq.content;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.mediq.common.api.ApiWebConfig;
import com.mediq.common.api.ImageInfo;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Allows inline images only from the content's confirmed attachments (UC-SOC-021 and UC-SOC-022). */
@Component
public class InlineImageSanitizer {

	private static final String PREVIEW_PREFIX = ApiWebConfig.API_PREFIX + "/images/";
	private static final Pattern PREVIEW_QUERY = Pattern.compile("expires=[0-9]{1,19}&signature=[A-Za-z0-9_-]{43}");
	private static final Parser PARSER = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build();
	private static final MarkdownRenderer RENDERER = MarkdownRenderer.builder().build();

	private final URI publicSite;
	private final URI contentMedia;

	public InlineImageSanitizer(@Value("${mediq.mail.public-url}") String publicSite,
			@Value("${mediq.storage.content-base-url}") String contentMedia) {
		this.publicSite = URI.create(publicSite);
		this.contentMedia = URI.create(contentMedia);
	}

	public String sanitize(String content, List<ImageInfo> attachments) {
		var confirmed = new HashSet<String>();
		var previews = new HashMap<String, String>();
		for (ImageInfo attached : attachments) {
			String previewBase = PREVIEW_PREFIX + attached.imageId() + "/preview/";
			allowVariant(confirmed, previews, previewBase + "original", attached.originalUrl());
			allowVariant(confirmed, previews, previewBase + "display", attached.displayUrl());
			allowVariant(confirmed, previews, previewBase + "thumbnail", attached.thumbnailUrl());
		}
		String result = content;
		while (true) {
			var filter = new ImageFilter(confirmed, previews);
			PARSER.parse(result).accept(filter);
			if (filter.edits.isEmpty()) {
				return result;
			}
			// Removing a node can join two source fragments into new Markdown. Check the result again.
			var rewritten = new StringBuilder(result);
			filter.edits.sort(Comparator.comparingInt(Edit::start).reversed());
			for (Edit edit : filter.edits) {
				rewritten.replace(edit.start(), edit.end(), edit.replacement());
			}
			result = rewritten.toString();
		}
	}

	private static void allowVariant(Set<String> confirmed, Map<String, String> previews, String previewPath,
			String url) {
		String path = URI.create(url).getRawPath();
		confirmed.add(url);
		if (path != null && path.startsWith("/") && !path.startsWith("//")) {
			confirmed.add(path);
		}
		previews.put(previewPath, url);
	}

	private boolean localPreview(URI uri) {
		return uri != null && uri.getRawPath() != null && uri.getRawPath().startsWith(PREVIEW_PREFIX)
				&& uri.getRawPath().contains("/preview/") && uri.getRawFragment() == null
				&& ((!uri.isAbsolute() && uri.getRawAuthority() == null) || sameOrigin(publicSite, uri)
						|| sameOrigin(contentMedia, uri));
	}

	private static boolean sameOrigin(URI configured, URI candidate) {
		return configured.getScheme() != null && configured.getHost() != null && candidate.getHost() != null
				&& candidate.getUserInfo() == null
				&& configured.getScheme().equalsIgnoreCase(candidate.getScheme())
				&& configured.getHost().equalsIgnoreCase(candidate.getHost()) && port(configured) == port(candidate);
	}

	private static int port(URI uri) {
		if (uri.getPort() != -1) {
			return uri.getPort();
		}
		return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
	}

	private static URI parseUri(String url) {
		try {
			return new URI(url);
		}
		catch (URISyntaxException ex) {
			return null;
		}
	}

	private final class ImageFilter extends AbstractVisitor {
		private final Set<String> confirmed;
		private final Map<String, String> previews;
		private final List<Edit> edits = new ArrayList<>();

		private ImageFilter(Set<String> confirmed, Map<String, String> previews) {
			this.confirmed = confirmed;
			this.previews = previews;
		}

		@Override
		public void visit(Image image) {
			String url = image.getDestination();
			if (confirmed.contains(url)) {
				visitChildren(image);
				return;
			}
			URI uri = parseUri(url);
			String confirmedUrl = localPreview(uri) && uri.getRawQuery() != null
					&& PREVIEW_QUERY.matcher(uri.getRawQuery()).matches() ? previews.get(uri.getRawPath()) : null;
			if (confirmedUrl == null) {
				replace(image, "");
			}
			else {
				image.setDestination(confirmedUrl);
				replace(image, RENDERER.render(image).stripTrailing());
			}
		}

		@Override
		public void visit(LinkReferenceDefinition reference) {
			if (localPreview(parseUri(reference.getDestination()))) {
				replace(reference, "");
			}
		}

		@Override
		public void visit(HtmlInline html) {
			replace(html, "");
		}

		@Override
		public void visit(HtmlBlock html) {
			replace(html, "");
		}

		private void replace(Node node, String replacement) {
			for (SourceSpan span : node.getSourceSpans()) {
				edits.add(new Edit(span.getInputIndex(), span.getInputIndex() + span.getLength(), replacement));
				replacement = "";
			}
		}
	}

	private record Edit(int start, int end, String replacement) {
	}

}
