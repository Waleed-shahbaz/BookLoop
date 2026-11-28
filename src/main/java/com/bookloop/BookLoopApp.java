package com.bookloop;

import java.io.IOException;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.bookloop.ai.LocalLLMClient;
import com.bookloop.ai.ValuationEngine;
import com.bookloop.dao.HibernateUtil;
import com.bookloop.notification.SmtpVerificationEmailSender;
import com.bookloop.export.SnapshotExporter;
import com.bookloop.service.AdminService;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.FlagService;
import com.bookloop.service.MeetupService;
import com.bookloop.service.MessageService;
import com.bookloop.service.NotificationService;
import com.bookloop.service.ReportService;
import com.bookloop.service.TradeService;
import com.bookloop.service.WishlistService;
import com.bookloop.ui.AdminController;
import com.bookloop.ui.AuthController;
import com.bookloop.ui.MemberController;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.stage.Stage;
import org.hibernate.SessionFactory;

public class BookLoopApp extends Application {
    private AuthController controller;
    private SessionFactory factory;
    private ScheduledExecutorService overdueChecker;

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader loader = new FXMLLoader(BookLoopApp.class.getResource("/fxml/auth.fxml"));
        controller = new AuthController(() -> {
            factory = HibernateUtil.buildSessionFactory();
            AuthService auth = new AuthService(factory, new SmtpVerificationEmailSender(), Clock.systemUTC());
            startOverdueChecker(new ExchangeService(factory, auth, Clock.systemUTC()));
            return auth;
        }, auth -> {
            ValuationEngine valuation = new ValuationEngine(new LocalLLMClient());
            Clock clock = Clock.systemUTC();
            return new MemberController.Services(
                    new BookService(factory, auth, valuation::estimatePoints, clock),
                    new WishlistService(factory, auth),
                    new NotificationService(factory, auth),
                    new TradeService(factory, auth, clock),
                    new ExchangeService(factory, auth, clock),
                    new MeetupService(factory, auth, clock),
                    new MessageService(factory, auth, clock),
                    new FlagService(factory, auth),
                    new SnapshotExporter(factory, auth));
        }, auth -> new AdminController.Services(
                new AdminService(factory, auth),
                new FlagService(factory, auth),
                new ExchangeService(factory, auth, Clock.systemUTC()),
                new ReportService(factory, auth)));
        loader.setController(controller);
        stage.setTitle("BookLoop — AI-Powered Book Exchange");
        stage.setScene(new Scene(loader.load(), 920, 700));
        stage.setMinWidth(680);
        stage.setMinHeight(650);
        stage.show();
    }

    /** Marks overdue exchanges NO_SHOW now and every 60 s; failures are ignored so the app never crashes. */
    private void startOverdueChecker(ExchangeService exchanges) {
        overdueChecker = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "bookloop-overdue");
            thread.setDaemon(true);
            return thread;
        });
        overdueChecker.scheduleWithFixedDelay(() -> {
            try {
                exchanges.flagOverdueExchanges();
            } catch (RuntimeException failure) {
                System.err.println("Overdue check failed: " + failure.getMessage());
            }
        }, 0, 60, TimeUnit.SECONDS);
    }

    @Override
    public void stop() {
        if (overdueChecker != null) {
            overdueChecker.shutdownNow();
        }
        if (controller != null) {
            controller.stop(() -> {
                if (factory != null) {
                    factory.close();
                }
            });
        }
    }
}
