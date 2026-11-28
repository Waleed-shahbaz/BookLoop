package com.bookloop.ui;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Loads every FXML file so a missing fx:id or onAction handler fails here instead of at runtime. */
class FxmlLoadTest {
    @BeforeAll
    static void startToolkit() {
        boolean ready;
        try {
            CountDownLatch started = new CountDownLatch(1);
            Platform.startup(started::countDown);
            ready = started.await(10, TimeUnit.SECONDS);
        } catch (IllegalStateException alreadyRunning) {
            ready = true;
        } catch (Throwable noDisplay) {
            ready = false;
        }
        assumeTrue(ready, "JavaFX toolkit is not available");
    }

    @Test
    void authMemberAndAdminScreensLoad() throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                FXMLLoader auth = new FXMLLoader(getClass().getResource("/fxml/auth.fxml"));
                auth.setController(new AuthController(() -> null, service -> null, service -> null));
                auth.load();
                new FXMLLoader(getClass().getResource("/fxml/member.fxml")).load();
                new FXMLLoader(getClass().getResource("/fxml/admin.fxml")).load();
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                done.countDown();
            }
        });
        done.await(30, TimeUnit.SECONDS);
        assertNull(failure.get(), () -> String.valueOf(failure.get()));
    }
}
