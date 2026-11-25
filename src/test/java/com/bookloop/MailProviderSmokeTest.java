package com.bookloop;

import java.util.Properties;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MailProviderSmokeTest {
    @Test
    void loadsSmtpTransportWithoutConnecting() throws MessagingException {
        Session session = Session.getInstance(new Properties());
        Transport transport = session.getTransport("smtp");

        assertEquals("smtp", transport.getURLName().getProtocol());
        assertFalse(transport.isConnected());
    }
}
