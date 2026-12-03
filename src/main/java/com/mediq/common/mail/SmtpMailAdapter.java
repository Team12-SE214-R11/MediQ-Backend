package com.mediq.common.mail;

import java.nio.charset.StandardCharsets;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Sends MIME UTF-8 emails through Spring's {@link JavaMailSender} (Mailpit in dev, Gmail SMTP in prod). */
@Component
@EnableConfigurationProperties(MailProperties.class)
public class SmtpMailAdapter implements MailAdapter {

	private final ObjectProvider<JavaMailSender> mailSenderProvider;
	private final MailProperties properties;

	public SmtpMailAdapter(ObjectProvider<JavaMailSender> mailSenderProvider, MailProperties properties) {
		this.mailSenderProvider = mailSenderProvider;
		this.properties = properties;
	}

	@Override
	public void send(String to, String subject, String htmlBody, String textBody) {
		JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
		if (mailSender == null) {
			throw new MailSendException("JavaMailSender bean is not configured");
		}
		try {
			MimeMessage message = mailSender.createMimeMessage();
			MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
			helper.setFrom(properties.from());
			helper.setTo(to);
			helper.setSubject(subject);
			helper.setText(textBody, htmlBody);
			mailSender.send(message);
		}
		catch (MessagingException ex) {
			throw new MailSendException("Failed to build email message", ex);
		}
		catch (MailException ex) {
			throw ex;
		}
	}

}
