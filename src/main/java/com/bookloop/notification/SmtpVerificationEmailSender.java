package com.bookloop.notification;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

public final class SmtpVerificationEmailSender implements VerificationEmailSender {
    @Override
    public void sendCode(String email, String code) throws DeliveryException {
        String host = required("BOOKLOOP_SMTP_HOST");
        String username = required("BOOKLOOP_SMTP_USER");
        String password = required("BOOKLOOP_SMTP_PASSWORD");
        String from = required("BOOKLOOP_SMTP_FROM");
        String port = System.getenv().getOrDefault("BOOKLOOP_SMTP_PORT", "587");

        Properties properties = new Properties();
        properties.setProperty("mail.smtp.host", host);
        properties.setProperty("mail.smtp.port", port);
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.starttls.enable", "true");
        properties.setProperty("mail.smtp.starttls.required", "true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "10000");
        properties.setProperty("mail.smtp.writetimeout", "10000");

        try {
            Session session = Session.getInstance(properties);
            MimeMessage message = new MimeMessage(session);
            message.setFrom(new InternetAddress(from, true));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(email, true));
            message.setSubject("Verify your BookLoop account", StandardCharsets.UTF_8.name());
            message.setText("Your BookLoop verification code is " + code
                    + ". It expires in 10 minutes.", StandardCharsets.UTF_8.name());
            Transport.send(message, username, password);
        } catch (MessagingException | IllegalArgumentException failure) {
            throw new DeliveryException("Verification email could not be sent", failure);
        }
    }

    private static String required(String name) throws DeliveryException {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new DeliveryException("SMTP configuration is incomplete");
        }
        return value;
    }
}
