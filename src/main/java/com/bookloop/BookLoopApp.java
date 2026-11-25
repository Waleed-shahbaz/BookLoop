package com.bookloop;

import java.io.IOException;
import java.time.Clock;

import com.bookloop.ai.LocalLLMClient;
import com.bookloop.ai.ValuationEngine;
import com.bookloop.dao.HibernateUtil;
import com.bookloop.notification.SmtpVerificationEmailSender;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.NotificationService;
import com.bookloop.service.WishlistService;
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

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader loader = new FXMLLoader(BookLoopApp.class.getResource("/fxml/auth.fxml"));
        controller = new AuthController(() -> {
            factory = HibernateUtil.buildSessionFactory();
            return new AuthService(factory, new SmtpVerificationEmailSender(), Clock.systemUTC());
        }, auth -> {
            ValuationEngine valuation = new ValuationEngine(new LocalLLMClient());
            return new MemberController.Services(new BookService(factory, auth, valuation::estimatePoints, Clock.systemUTC()),
                    new WishlistService(factory, auth), new NotificationService(factory, auth));
        });
        loader.setController(controller);
        stage.setTitle("BookLoop — AI-Powered Book Exchange");
        stage.setScene(new Scene(loader.load(), 920, 700));
        stage.setMinWidth(680);
        stage.setMinHeight(650);
        stage.show();
    }

    @Override
    public void stop() {
        if (controller != null) {
            controller.stop(() -> {
                if (factory != null) {
                    factory.close();
                }
            });
        }
    }
}
