package com.bookloop.notification;

@FunctionalInterface
public interface VerificationEmailSender {
    void sendCode(String email, String code) throws DeliveryException;

    class DeliveryException extends Exception {
        public DeliveryException(String message) {
            super(message);
        }

        public DeliveryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
