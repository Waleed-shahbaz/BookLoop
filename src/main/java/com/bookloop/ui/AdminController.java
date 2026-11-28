package com.bookloop.ui;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.ListingFlag;
import com.bookloop.model.Member;
import com.bookloop.model.University;
import com.bookloop.service.AdminService;
import com.bookloop.service.AuthService;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.FlagService;
import com.bookloop.service.ReportService;
import com.bookloop.service.ReportService.UniversityCount;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;

public final class AdminController {
    public record Services(AdminService admin, FlagService flags, ExchangeService exchanges, ReportService reports) {
    }

    private interface Resolver {
        void apply(FlagService flags, int flagId, int adminId, String resolution);
    }

    private interface ExchangeAction {
        void apply(Services tools, int exchangeId, int adminId);
    }

    private record ExchangeRows(int flagged, List<Exchange> rows) {}

    private record Report(List<UniversityCount> counts, double rate, long disputes) {}

    private AuthController application;
    private Function<AuthService, Services> serviceFactory;
    private Services services;
    private int actorId;

    @FXML private TabPane tabs;
    @FXML private TableView<ListingFlag> flagTable;
    @FXML private ChoiceBox<Condition> flagCondition;
    @FXML private Spinner<Integer> flagPoints;
    @FXML private TextField flagResolution;
    @FXML private TableView<Member> userTable;
    @FXML private Button suspendButton;
    @FXML private TableView<University> universityTable;
    @FXML private TextField universityName;
    @FXML private TextField universityDomain;
    @FXML private ChoiceBox<ExchangeStatus> exchangeStatus;
    @FXML private TableView<Exchange> exchangeTable;
    @FXML private TableView<UniversityCount> reportTable;
    @FXML private Label completionRate;
    @FXML private Label disputeCount;

    @FXML
    private void initialize() {
        column(flagTable, "Book", f -> f.getBook().getTitle());
        column(flagTable, "Owner", f -> f.getBook().getOwner().getName());
        column(flagTable, "Reporter", f -> f.getReporter().getName());
        column(flagTable, "Reason", ListingFlag::getReason);
        column(flagTable, "Current", f -> f.getBook().getCondition() + " · " + f.getBook().getPointValue() + " pts");
        column(userTable, "Name", Member::getName);
        column(userTable, "Email", Member::getEmail);
        column(userTable, "University", m -> m.getUniversity().getName());
        column(userTable, "Points", m -> Integer.toString(m.getPoints()));
        column(userTable, "Trust", m -> m.getTrustRating().toPlainString());
        column(userTable, "Verified", m -> m.isVerified() ? "Yes" : "No");
        column(userTable, "Suspended", m -> m.isSuspended() ? "Yes" : "No");
        column(universityTable, "Name", University::getName);
        column(universityTable, "Domain", University::getEmailDomain);
        column(exchangeTable, "ID", e -> Integer.toString(e.getExchangeId()));
        column(exchangeTable, "Seeker", e -> e.getProposal().getSeeker().getName());
        column(exchangeTable, "Owner", e -> e.getProposal().getOriginalOwner().getName());
        column(exchangeTable, "Requested book", e -> e.getProposal().getRequestedBook().getTitle());
        column(exchangeTable, "Settlement", e -> e.getSettlementAmount() + " pts");
        column(exchangeTable, "Confirmed", e -> "Seeker " + (e.isSeekerConfirmed() ? "yes" : "no")
                + " / Owner " + (e.isOwnerConfirmed() ? "yes" : "no"));
        column(exchangeTable, "Status", e -> e.getStatus().name());
        column(reportTable, "University", UniversityCount::university);
        column(reportTable, "Exchanges", c -> Long.toString(c.exchanges()));

        flagCondition.getItems().setAll(Condition.values());
        exchangeStatus.getItems().setAll(ExchangeStatus.values());
        exchangeStatus.setValue(ExchangeStatus.ACTIVE);
        exchangeStatus.setOnAction(event -> reloadExchanges(false));
        flagTable.getSelectionModel().selectedItemProperty().addListener((obs, old, flag) -> {
            if (flag != null) {
                flagCondition.setValue(flag.getBook().getCondition());
                flagPoints.getValueFactory().setValue(Math.max(1, Math.min(100, flag.getBook().getPointValue())));
            }
        });
        userTable.getSelectionModel().selectedItemProperty().addListener((obs, old, member) ->
                suspendButton.setText(member != null && member.isSuspended() ? "Unsuspend" : "Suspend"));
        tabs.getSelectionModel().selectedIndexProperty().addListener((obs, old, index) -> refresh());
    }

    void configure(AuthController application, Function<AuthService, Services> serviceFactory) {
        this.application = application;
        this.serviceFactory = serviceFactory;
    }

    void open(int adminId) {
        clear();
        actorId = adminId;
        refresh();
    }

    void clear() {
        actorId = 0;
        for (TableView<?> table : List.of(flagTable, userTable, universityTable, exchangeTable, reportTable)) {
            table.getItems().clear();
        }
        for (TextField field : List.of(flagResolution, universityName, universityDomain)) {
            field.clear();
        }
        completionRate.setText("");
        disputeCount.setText("");
        tabs.getSelectionModel().select(0);
    }

    @FXML private void refresh() {
        if (actorId == 0) {
            return;
        }
        switch (tabs.getSelectionModel().getSelectedIndex()) {
            case 0 -> reloadFlags();
            case 1 -> reloadUsers();
            case 2 -> reloadUniversities();
            case 3 -> reloadExchanges(true);
            default -> reloadReports();
        }
    }

    // ---- Flags ----

    private void reloadFlags() {
        int adminId = actorId;
        run("Loading flags…", tools -> tools.flags().getPendingFlags(adminId), rows -> flagTable.getItems().setAll(rows));
    }

    @FXML private void correctFlag() {
        Condition condition = flagCondition.getValue();
        Integer points = committedPoints();
        if (condition == null || points == null) {
            application.message("Choose a condition and a point value from 1 to 100.", true);
            return;
        }
        resolve("Correcting listing…", (flags, id, admin, text) -> flags.correctListing(id, admin, condition, points, text));
    }

    @FXML private void removeFlaggedListing() {
        resolve("Removing listing…", FlagService::removeListing);
    }

    @FXML private void dismissFlag() {
        resolve("Dismissing flag…", FlagService::dismissFlag);
    }

    private void resolve(String working, Resolver action) {
        ListingFlag flag = flagTable.getSelectionModel().getSelectedItem();
        if (flag == null) {
            application.message("Select a flag first.", true);
            return;
        }
        int flagId = flag.getFlagId();
        int adminId = actorId;
        String resolution = flagResolution.getText();
        run(working, tools -> {
            action.apply(tools.flags(), flagId, adminId, resolution);
            return tools.flags().getPendingFlags(adminId);
        }, rows -> {
            flagTable.getItems().setAll(rows);
            flagResolution.clear();
            application.message("Flag resolved.", false);
        });
    }

    private Integer committedPoints() {
        try {
            flagPoints.increment(0); // commits typed text
            return flagPoints.getValue();
        } catch (RuntimeException invalidText) {
            return null;
        }
    }

    // ---- Users ----

    private void reloadUsers() {
        int adminId = actorId;
        run("Loading members…", tools -> tools.admin().getMembers(adminId), rows -> userTable.getItems().setAll(rows));
    }

    @FXML private void toggleSuspension() {
        Member member = userTable.getSelectionModel().getSelectedItem();
        if (member == null) {
            application.message("Select a member first.", true);
            return;
        }
        int adminId = actorId;
        boolean suspend = !member.isSuspended();
        run(suspend ? "Suspending member…" : "Unsuspending member…", tools -> {
            tools.admin().setSuspended(adminId, member.getUserId(), suspend);
            return tools.admin().getMembers(adminId);
        }, rows -> {
            userTable.getItems().setAll(rows);
            application.message(suspend ? "Member suspended." : "Member unsuspended.", false);
        });
    }

    // ---- Universities ----

    private void reloadUniversities() {
        int adminId = actorId;
        run("Loading universities…", tools -> tools.admin().getUniversities(adminId),
                rows -> universityTable.getItems().setAll(rows));
    }

    @FXML private void addUniversity() {
        String name = universityName.getText();
        String domain = universityDomain.getText();
        int adminId = actorId;
        run("Adding university…", tools -> {
            tools.admin().addUniversity(adminId, name, domain);
            return tools.admin().getUniversities(adminId);
        }, rows -> {
            universityTable.getItems().setAll(rows);
            universityName.clear();
            universityDomain.clear();
        });
    }

    @FXML private void removeUniversity() {
        University selected = universityTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select a university first.", true);
            return;
        }
        int adminId = actorId;
        run("Removing university…", tools -> {
            tools.admin().removeUniversity(adminId, selected.getUniversityId());
            return tools.admin().getUniversities(adminId);
        }, rows -> universityTable.getItems().setAll(rows));
    }

    // ---- Exchanges ----

    @FXML private void checkOverdue() {
        reloadExchanges(true);
    }

    private void reloadExchanges(boolean flagOverdue) {
        if (actorId == 0) {
            return;
        }
        int adminId = actorId;
        ExchangeStatus status = exchangeStatus.getValue();
        run("Loading exchanges…", tools -> {
            int flagged = flagOverdue ? tools.exchanges().flagOverdueExchanges() : 0;
            return new ExchangeRows(flagged, tools.exchanges().getExchangesByStatus(adminId, status));
        }, data -> {
            exchangeTable.getItems().setAll(data.rows());
            if (data.flagged() > 0) {
                application.message(data.flagged() + " overdue exchange(s) marked NO_SHOW.", false);
            }
        });
    }

    @FXML private void freezeExchange() {
        changeExchange("Freeze", (tools, id, adminId) -> tools.exchanges().freezeExchange(id, adminId));
    }

    @FXML private void cancelExchange() {
        changeExchange("Cancel", (tools, id, adminId) -> tools.exchanges().cancelExchange(id, adminId));
    }

    private void changeExchange(String verb, ExchangeAction action) {
        Exchange selected = exchangeTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select an exchange first.", true);
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, verb + " exchange #" + selected.getExchangeId() + "?",
                ButtonType.YES, ButtonType.CANCEL);
        confirm.initOwner(exchangeTable.getScene().getWindow());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.YES) {
            return;
        }
        int adminId = actorId;
        ExchangeStatus status = exchangeStatus.getValue();
        run(verb + " in progress…", tools -> {
            action.apply(tools, selected.getExchangeId(), adminId);
            return tools.exchanges().getExchangesByStatus(adminId, status);
        }, rows -> {
            exchangeTable.getItems().setAll(rows);
            application.message("Exchange #" + selected.getExchangeId() + " updated.", false);
        });
    }

    // ---- Reports ----

    private void reloadReports() {
        int adminId = actorId;
        run("Loading reports…", tools -> new Report(tools.reports().exchangesPerUniversity(adminId),
                tools.reports().completionRate(adminId), tools.reports().disputes(adminId)), report -> {
            reportTable.getItems().setAll(report.counts());
            completionRate.setText(String.format("%.1f%%", report.rate() * 100));
            disputeCount.setText(Long.toString(report.disputes()));
        });
    }

    // ---- Utilities ----

    private <T> void run(String status, Function<Services, T> operation, Consumer<T> completed) {
        application.run(status, auth -> {
            if (services == null) {
                services = serviceFactory.apply(auth);
            }
            return operation.apply(services);
        }, completed);
    }

    private static <T> void column(TableView<T> table, String title, Function<T, String> text) {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new SimpleStringProperty(text.apply(cell.getValue())));
        table.getColumns().add(column);
    }
}
