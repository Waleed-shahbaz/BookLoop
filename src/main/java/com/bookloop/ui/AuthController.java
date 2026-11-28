package com.bookloop.ui;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.bookloop.model.UserRole;
import com.bookloop.service.AuthService;
import com.bookloop.service.AuthService.AccountView;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

public final class AuthController {
    private final Supplier<AuthService> serviceFactory;
    private final Function<AuthService, MemberController.Services> memberServiceFactory;
    private final Function<AuthService, AdminController.Services> adminServiceFactory;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "bookloop-auth"));
    private AuthService service;

    @FXML private VBox content;
    @FXML private VBox card;
    @FXML private MemberController memberToolsController;
    @FXML private AdminController adminToolsController;
    @FXML private VBox loginScreen;
    @FXML private VBox registrationScreen;
    @FXML private VBox verificationScreen;
    @FXML private VBox memberScreen;
    @FXML private VBox administratorScreen;
    @FXML private Label feedback;
    @FXML private TextField loginEmail;
    @FXML private PasswordField loginPassword;
    @FXML private TextField registrationName;
    @FXML private TextField registrationEmail;
    @FXML private PasswordField registrationPassword;
    @FXML private PasswordField confirmation;
    @FXML private TextField registrationCity;
    @FXML private TextField registrationArea;
    @FXML private TextField verificationCode;
    @FXML private Label verificationAddress;
    @FXML private Label memberName;
    @FXML private Label memberUniversity;
    @FXML private Label memberPoints;
    @FXML private Label memberTrust;
    @FXML private Label administratorName;
    @FXML private Label administratorEmail;

    public AuthController(Supplier<AuthService> serviceFactory,
                          Function<AuthService, MemberController.Services> memberServiceFactory,
                          Function<AuthService, AdminController.Services> adminServiceFactory) {
        this.serviceFactory = Objects.requireNonNull(serviceFactory);
        this.memberServiceFactory = Objects.requireNonNull(memberServiceFactory);
        this.adminServiceFactory = Objects.requireNonNull(adminServiceFactory);
    }

    @FXML
    private void initialize() {
        memberToolsController.configure(this, memberServiceFactory);
        adminToolsController.configure(this, adminServiceFactory);
        show(loginScreen);
    }

    @FXML
    private void openRegistration() {
        show(registrationScreen);
        registrationName.requestFocus();
    }

    @FXML
    private void backToLogin() {
        // No service instance is needed when navigating back from an empty form.
        worker.execute(() -> {
            if (service != null) {
                service.cancelVerification();
            }
        });
        show(loginScreen);
        loginEmail.requestFocus();
    }

    @FXML
    private void register() {
        String name = registrationName.getText();
        String email = registrationEmail.getText();
        String password = registrationPassword.getText();
        String repeated = confirmation.getText();
        String city = registrationCity.getText();
        String area = registrationArea.getText();
        registrationPassword.clear();
        confirmation.clear();
        run("Creating account and sending email…",
                auth -> auth.register(name, email, password, repeated, city, area), this::showDelivery);
    }

    @FXML
    private void login() {
        String email = loginEmail.getText();
        String password = loginPassword.getText();
        loginPassword.clear();
        run("Signing in…", auth -> auth.login(email, password), this::showDashboard);
    }

    @FXML
    private void openVerification() {
        String email = loginEmail.getText();
        String password = loginPassword.getText();
        loginPassword.clear();
        run("Checking account…", auth -> auth.beginVerification(email, password), this::showVerification);
    }

    @FXML
    private void verify() {
        String code = verificationCode.getText();
        verificationCode.clear();
        String email = verificationAddress.getText();
        run("Verifying email…", auth -> {
            auth.verifyCode(code);
            return email;
        }, address -> {
            show(loginScreen);
            loginEmail.setText(address);
            loginPassword.requestFocus();
            message("Email verified. Sign in to continue.", false);
        });
    }

    @FXML
    private void resend() {
        verificationCode.clear();
        run("Sending a new code…", AuthService::resendCode, this::showDelivery);
    }

    @FXML
    private void logout() {
        run("Signing out…", auth -> {
            auth.logout();
            return null;
        }, ignored -> {
            show(loginScreen);
            loginEmail.requestFocus();
            message("You signed out.", false);
        });
    }

    private void showDashboard(AccountView account) {
        if (account.role() == UserRole.ADMIN) {
            show(administratorScreen);
            administratorName.setText(account.name());
            administratorEmail.setText(account.email());
            adminToolsController.open(account.userId());
        } else {
            show(memberScreen);
            memberName.setText(account.name());
            memberUniversity.setText(account.university());
            memberPoints.setText(Integer.toString(account.points()));
            memberTrust.setText(account.trustRating().toPlainString());
            memberToolsController.open(account.userId());
        }
    }

    private void showDelivery(AuthService.Delivery delivery) {
        showVerification(delivery.email());
        if (delivery.sent()) {
            message("Verification code sent. It expires in 10 minutes.", false);
        } else {
            message("Email delivery failed. Your account is saved. Wait 60 seconds, then select Resend code.", true);
        }
    }

    private void showVerification(String email) {
        show(verificationScreen);
        verificationAddress.setText(email);
        verificationCode.requestFocus();
    }

    private void show(VBox selected) {
        card.setMaxWidth(selected == memberScreen || selected == administratorScreen ? 980 : 430);
        if (selected != memberScreen) {
            memberToolsController.clear();
        }
        if (selected != administratorScreen) {
            adminToolsController.clear();
        }
        for (VBox screen : List.of(loginScreen, registrationScreen, verificationScreen,
                memberScreen, administratorScreen)) {
            boolean active = screen == selected;
            screen.setVisible(active);
            screen.setManaged(active);
        }
        loginEmail.clear();
        loginPassword.clear();
        registrationName.clear();
        registrationEmail.clear();
        registrationPassword.clear();
        confirmation.clear();
        registrationCity.clear();
        registrationArea.clear();
        verificationCode.clear();
        verificationAddress.setText("");
        memberName.setText("");
        memberUniversity.setText("");
        memberPoints.setText("");
        memberTrust.setText("");
        administratorName.setText("");
        administratorEmail.setText("");
        message("", false);
    }

    <T> void run(String working, Function<AuthService, T> action, Consumer<T> completed) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() {
                if (service == null) {
                    service = serviceFactory.get();
                }
                return action.apply(service);
            }
        };
        content.setDisable(true);
        message(working, false);
        task.setOnSucceeded(event -> {
            content.setDisable(false);
            message("", false);
            completed.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            content.setDisable(false);
            Throwable failure = task.getException();
            if (failure instanceof IllegalArgumentException || failure instanceof IllegalStateException
                    || failure instanceof SecurityException) {
                message(failure.getMessage(), true);
            } else {
                message("The account operation could not be completed. Check the database connection and try again.", true);
            }
        });
        worker.execute(task);
    }

    void message(String text, boolean error) {
        feedback.setText(text);
        feedback.getStyleClass().remove("error");
        if (error) {
            feedback.getStyleClass().add("error");
        }
    }

    public void stop(Runnable cleanup) {
        worker.execute(cleanup);
        worker.shutdown();
    }
}
