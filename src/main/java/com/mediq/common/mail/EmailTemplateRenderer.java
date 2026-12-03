package com.mediq.common.mail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Loads HTML email templates from {@code classpath:templates/mail/*.html} and renders HTML + plain-text bodies
 * with HTML-escaped substitutions.
 */
@Component
public class EmailTemplateRenderer {

	private final Map<MailTemplate, String> htmlTemplates = new EnumMap<>(MailTemplate.class);

	public EmailTemplateRenderer() {
		htmlTemplates.put(MailTemplate.EMAIL_VERIFICATION, loadTemplate("templates/mail/email-verification.html"));
		htmlTemplates.put(MailTemplate.PASSWORD_RESET, loadTemplate("templates/mail/password-reset.html"));
	}

	public RenderedEmail render(EmailOutbox entry) {
		Map<String, String> payload = entry.getPayload();
		String displayName = payload.getOrDefault("displayName", "bạn");
		String token = payload.getOrDefault("token", "");
		String templateHtml = htmlTemplates.get(entry.getTemplate());

		return switch (entry.getTemplate()) {
			case EMAIL_VERIFICATION -> {
				String url = payload.getOrDefault("verificationUrl", "");
				String subject = "[MediQ] Xác minh địa chỉ email của bạn";
				String text = """
						Xin chào %s,

						Cảm ơn bạn đã đăng ký tài khoản MediQ.
						Vui lòng mở liên kết sau để xác minh email (hiệu lực 24 giờ):
						%s

						Hoặc nhập mã xác minh: %s

						Nếu bạn không thực hiện đăng ký, vui lòng bỏ qua email này.
						""".formatted(displayName, url, token);
				String html = applyPlaceholders(templateHtml, displayName, url, token);
				yield new RenderedEmail(subject, html, text);
			}
			case PASSWORD_RESET -> {
				String url = payload.getOrDefault("resetUrl", "");
				String subject = "[MediQ] Đặt lại mật khẩu tài khoản";
				String text = """
						Xin chào %s,

						Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản MediQ của bạn.
						Vui lòng mở liên kết sau trong vòng 10 phút:
						%s

						Hoặc sử dụng mã đặt lại mật khẩu: %s

						Nếu bạn không yêu cầu thao tác này, hãy bỏ qua email này.
						""".formatted(displayName, url, token);
				String html = applyPlaceholders(templateHtml, displayName, url, token);
				yield new RenderedEmail(subject, html, text);
			}
		};
	}

	private static String applyPlaceholders(String template, String displayName, String actionUrl, String token) {
		return template.replace("{{displayName}}", HtmlUtils.htmlEscape(displayName))
			.replace("{{actionUrl}}", HtmlUtils.htmlEscape(actionUrl))
			.replace("{{token}}", HtmlUtils.htmlEscape(token));
	}

	private static String loadTemplate(String classpathLocation) {
		ClassPathResource resource = new ClassPathResource(classpathLocation);
		try (InputStream in = resource.getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Failed to load email template: " + classpathLocation, ex);
		}
	}

	public record RenderedEmail(String subject, String htmlBody, String textBody) {
	}

}
