package com.bookloop.ui;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import com.bookloop.model.Message;
import com.bookloop.model.Notification;
import com.bookloop.model.ProposalStatus;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.Visibility;
import com.bookloop.model.WishlistItem;
import com.bookloop.export.SnapshotExporter;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.BookService.ListingInput;
import com.bookloop.service.BookService.SearchFilters;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.FlagService;
import com.bookloop.service.MeetupService;
import com.bookloop.service.MessageService;
import com.bookloop.service.NotificationService;
import com.bookloop.service.TradeService;
import com.bookloop.service.WishlistService;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;

public final class MemberController {
    public record Services(
            BookService books,
            WishlistService wishlist,
            NotificationService notifications,
            TradeService trades,
            ExchangeService exchanges,
            MeetupService meetups,
            MessageService messages,
            FlagService flags,
            SnapshotExporter exporter
    ) {
    }

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private AuthController application;
    private Function<AuthService, Services> serviceFactory;
    private Services services;
    private int actorId;
    private Visibility scope;
    private boolean owned;
    private Integer editingBookId;

    // Phase 2 state
    private Book requestedTradeBook;
    private Integer activeProposalId;
    private Integer activeExchangeId;
    private int lastMessageCursor;
    private Integer activePendingMeetupId;
    private Timeline chatPolling;
    private boolean chatPollInFlight;
    private boolean meetupPollInFlight;

    @FXML private VBox bookPane;
    @FXML private VBox formPane;
    @FXML private VBox wishlistPane;
    @FXML private VBox notificationPane;
    @FXML private VBox proposalCreatePane;
    @FXML private VBox tradesPane;
    @FXML private VBox tradeDetailPane;

    @FXML private FlowPane filters;
    @FXML private HBox ownerActions;
    @FXML private Button proposeTradeBtn;
    @FXML private Button flagBtn;
    @FXML private Label marketTitle;
    @FXML private Label resultCount;
    @FXML private Label formTitle;
    @FXML private TextField keyword;
    @FXML private TextField city;
    @FXML private TextField area;
    @FXML private TextField category;
    @FXML private ComboBox<Condition> conditionFilter;
    @FXML private TextField minPoints;
    @FXML private TextField maxPoints;
    @FXML private ListView<Book> bookRows;
    @FXML private TextField bookTitle;
    @FXML private TextField bookAuthor;
    @FXML private TextField bookCategory;
    @FXML private ComboBox<Condition> bookCondition;
    @FXML private ComboBox<Visibility> bookVisibility;
    @FXML private TextField wishTitle;
    @FXML private TextField wishCategory;
    @FXML private ListView<WishlistItem> wishRows;
    @FXML private ListView<Notification> notificationRows;

    // Proposal creation controls
    @FXML private Label proposalRequestedSummary;
    @FXML private ListView<Book> offeredBookSelection;
    @FXML private Label proposalSettlementPreview;
    @FXML private Label proposalSpendableInfo;

    // Trades manager controls
    @FXML private VBox incomingBox;
    @FXML private VBox outgoingBox;
    @FXML private VBox exchangesBox;
    @FXML private ListView<TradeProposal> incomingProposalList;
    @FXML private ListView<TradeProposal> outgoingProposalList;
    @FXML private ListView<Exchange> exchangeList;

    // Chat and meetup negotiation controls
    @FXML private Label tradeDetailTitle;
    @FXML private Label tradeDetailSummary;
    @FXML private ListView<Message> chatMessages;
    @FXML private TextField chatMessageInput;
    @FXML private VBox meetupContainer;
    @FXML private Label agreedMeetupLabel;
    @FXML private Label exchangeStatusLabel;
    @FXML private Button confirmHandoverBtn;
    @FXML private VBox pendingMeetupBox;
    @FXML private Label pendingMeetupText;
    @FXML private VBox proposeMeetupBox;
    @FXML private TextField meetupLocationInput;
    @FXML private TextField meetupTimeInput;
    @FXML private ListView<Meetup> meetupHistoryList;

    @FXML
    private void initialize() {
        conditionFilter.getItems().setAll(Condition.values());
        bookCondition.getItems().setAll(Condition.values());
        bookVisibility.getItems().setAll(Visibility.values());
        render(bookRows, MemberController::bookText);
        render(wishRows, item -> item.getTitle() + (item.getCategory() == null ? "" : " · " + item.getCategory()));
        render(notificationRows, alert -> (alert.isRead() ? "Read" : "Unread") + " · "
                + alert.getCreatedAt().atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault())
                        .format(TIME_FORMATTER)
                + "\n" + alert.getMessage());

        offeredBookSelection.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        render(offeredBookSelection, b -> b.getTitle() + " — " + b.getPointValue() + " pts (" + b.getCondition() + ")");
        offeredBookSelection.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> updateProposalPreview());

        render(incomingProposalList, p -> "Proposal #" + p.getProposalId() + " · From: " + p.getSeeker().getName() + " (" + p.getSeeker().getUniversity().getName() + ")\n"
                + "Requested: " + p.getRequestedBook().getTitle() + " (" + p.getRequestedBook().getPointValue() + " pts)\n"
                + "Offered (" + p.getOfferedBooks().size() + " books): " + formatOffered(p.getOfferedBooks()) + "\n"
                + "Settlement: " + formatSettlement(p) + " · Status: " + p.getStatus());

        render(outgoingProposalList, p -> "Proposal #" + p.getProposalId() + " · To: " + p.getOriginalOwner().getName() + " (" + p.getOriginalOwner().getUniversity().getName() + ")\n"
                + "Requested: " + p.getRequestedBook().getTitle() + " (" + p.getRequestedBook().getPointValue() + " pts)\n"
                + "Offered (" + p.getOfferedBooks().size() + " books): " + formatOffered(p.getOfferedBooks()) + "\n"
                + "Settlement: " + formatSettlement(p) + " · Status: " + p.getStatus());

        render(exchangeList, e -> "Exchange #" + e.getExchangeId() + " (Proposal #" + e.getProposal().getProposalId() + ")\n"
                + "Partner: " + (e.getProposal().getSeeker().getUserId() == actorId ? e.getProposal().getOriginalOwner().getName() : e.getProposal().getSeeker().getName()) + "\n"
                + "Requested: " + e.getProposal().getRequestedBook().getTitle() + " · Settlement: " + e.getSettlementAmount() + " pts\n"
                + "Status: " + e.getStatus() + (e.getCompletedAt() != null ? " · Completed: " + local(e.getCompletedAt()) : ""));

        render(chatMessages, m -> m.getSender().getName() + " [" + m.getSentAt().atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault()).format(TIME_FORMATTER) + "]:\n" + m.getContent());

        render(meetupHistoryList, m -> m.getStatus() + " · Proposer: " + m.getProposer().getName() + "\n"
                + "Location: " + m.getLocation() + " · Meet time: " + local(m.getMeetTime()));
    }

    void configure(AuthController application, Function<AuthService, Services> serviceFactory) {
        this.application = application;
        this.serviceFactory = serviceFactory;
    }

    void open(int memberId) {
        clear();
        actorId = memberId;
        openLobby();
    }

    void clear() {
        stopChatPolling();
        actorId = 0;
        editingBookId = null;
        requestedTradeBook = null;
        activeProposalId = null;
        activeExchangeId = null;
        bookRows.getItems().clear();
        wishRows.getItems().clear();
        notificationRows.getItems().clear();
        offeredBookSelection.getItems().clear();
        incomingProposalList.getItems().clear();
        outgoingProposalList.getItems().clear();
        exchangeList.getItems().clear();
        chatMessages.getItems().clear();
        meetupHistoryList.getItems().clear();
        resultCount.setText("");
        for (TextField field : List.of(keyword, city, area, category, minPoints, maxPoints, bookTitle,
                bookAuthor, bookCategory, wishTitle, wishCategory, chatMessageInput, meetupLocationInput, meetupTimeInput)) {
            field.clear();
        }
        conditionFilter.setValue(null);
        bookCondition.setValue(null);
        bookVisibility.setValue(null);
    }

    @FXML private void openLobby() {
        openMarket(Visibility.LOBBY, "University lobby");
    }

    @FXML private void openPublic() {
        openMarket(Visibility.PUBLIC, "Public marketplace");
    }

    private void openMarket(Visibility visibility, String title) {
        stopChatPolling();
        scope = visibility;
        owned = false;
        marketTitle.setText(title);
        show(bookPane);
        search();
    }

    @FXML private void search() {
        SearchFilters selected;
        try {
            selected = new SearchFilters(keyword.getText(), city.getText(), area.getText(), conditionFilter.getValue(),
                    category.getText(), points(minPoints), points(maxPoints));
        } catch (IllegalArgumentException failure) {
            application.message(failure.getMessage(), true);
            return;
        }
        int memberId = actorId;
        Visibility selectedScope = scope;
        bookRows.getItems().clear();
        resultCount.setText("");
        run("Searching listings…", tools -> tools.books().search(memberId, selectedScope, selected), rows -> {
            bookRows.getItems().setAll(rows);
            resultCount.setText(rows.size() == BookService.SEARCH_LIMIT
                    ? "Showing the first 100 results. Refine the filters to narrow the list."
                    : rows.isEmpty() ? "No listings match these filters." : rows.size() + " listings");
        });
    }

    @FXML private void clearFilters() {
        for (TextField field : List.of(keyword, city, area, category, minPoints, maxPoints)) {
            field.clear();
        }
        conditionFilter.setValue(null);
        search();
    }

    @FXML private void openMyListings() {
        stopChatPolling();
        owned = true;
        marketTitle.setText("My listings");
        show(bookPane);
        bookRows.getItems().clear();
        resultCount.setText("");
        int memberId = actorId;
        run("Loading your listings…", tools -> tools.books().getMyListings(memberId), rows -> {
            bookRows.getItems().setAll(rows);
            resultCount.setText(rows.isEmpty() ? "You have no active listings." : rows.size() + " listings");
        });
    }

    @FXML private void newListing() {
        stopChatPolling();
        editingBookId = null;
        formTitle.setText("Create listing");
        bookTitle.clear();
        bookAuthor.clear();
        bookCategory.clear();
        bookCondition.setValue(Condition.GOOD);
        bookVisibility.setValue(Visibility.LOBBY);
        show(formPane);
    }

    @FXML private void editListing() {
        Book book = selectedBook();
        if (book == null || book.getStatus() != BookStatus.AVAILABLE) {
            if (book != null) {
                application.message("Reserved listings cannot be edited.", true);
            }
            return;
        }
        stopChatPolling();
        editingBookId = book.getBookId();
        formTitle.setText("Edit listing");
        bookTitle.setText(book.getTitle());
        bookAuthor.setText(book.getAuthor());
        bookCategory.setText(book.getCategory());
        bookCondition.setValue(book.getCondition());
        bookVisibility.setValue(book.getVisibility());
        show(formPane);
    }

    @FXML private void saveListing() {
        ListingInput input = new ListingInput(bookTitle.getText(), bookAuthor.getText(), bookCategory.getText(),
                bookCondition.getValue(), bookVisibility.getValue());
        int memberId = actorId;
        Integer bookId = editingBookId;
        run("Saving listing. Local valuation may take a moment…",
                tools -> bookId == null ? tools.books().create(memberId, input) : tools.books().edit(memberId, bookId, input),
                saved -> {
                    editingBookId = saved.getBookId();
                    formTitle.setText("Edit listing");
                    application.message("Saved “" + saved.getTitle() + "” at " + saved.getPointValue() + " points.", false);
                });
    }

    @FXML private void deleteListing() {
        Book book = selectedBook();
        if (book == null || book.getStatus() != BookStatus.AVAILABLE) {
            if (book != null) {
                application.message("Reserved listings cannot be deleted.", true);
            }
            return;
        }
        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION, "Remove “" + book.getTitle() + "” from listings?",
                ButtonType.YES, ButtonType.CANCEL);
        confirmation.initOwner(bookRows.getScene().getWindow());
        if (confirmation.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.YES) {
            return;
        }
        int memberId = actorId;
        run("Removing listing…", tools -> {
            tools.books().delete(memberId, book.getBookId());
            return tools.books().getMyListings(memberId);
        }, rows -> {
            bookRows.getItems().setAll(rows);
            resultCount.setText(rows.isEmpty() ? "You have no active listings." : rows.size() + " listings");
            application.message("Listing removed.", false);
        });
    }

    @FXML private void flagListing() {
        Book selected = selectedBook();
        if (selected == null) {
            return;
        }
        if (selected.getOwner().getUserId() == actorId) {
            application.message("You cannot flag your own listing.", true);
            return;
        }
        TextInputDialog dialog = new TextInputDialog();
        dialog.initOwner(bookRows.getScene().getWindow());
        dialog.setTitle("Flag condition");
        dialog.setHeaderText("Why does the condition of “" + selected.getTitle() + "” look wrong?");
        dialog.setContentText("Reason:");
        Optional<String> reason = dialog.showAndWait();
        if (reason.isEmpty()) {
            return;
        }
        int memberId = actorId;
        run("Sending flag…", tools -> tools.flags().flagListing(memberId, selected.getBookId(), reason.get()),
                flag -> application.message("Thanks. An administrator will review the listing.", false));
    }

    @FXML private void exportHistory() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export exchange history");
        chooser.setInitialFileName("bookloop-history.csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        java.io.File file = chooser.showSaveDialog(exchangeList.getScene().getWindow());
        if (file == null) {
            return;
        }
        Path destination = file.toPath();
        int memberId = actorId;
        run("Exporting history…", tools -> {
            tools.exporter().exportHistory(memberId, destination);
            return destination;
        }, saved -> application.message("History exported to " + saved, false));
    }

    @FXML private void viewDetails() {
        Book selected = selectedBook();
        if (selected == null) {
            return;
        }
        run("Loading listing…", tools -> tools.books().getBookById(selected.getBookId()), book -> {
            Alert details = new Alert(Alert.AlertType.INFORMATION);
            details.initOwner(bookRows.getScene().getWindow());
            details.setTitle("Listing details");
            details.setHeaderText(book.getTitle());
            details.setContentText(bookText(book) + "\nListed by " + book.getOwner().getName());
            details.showAndWait();
        });
    }

    // ==================== PHASE 2: TRADE PROPOSAL CREATION ====================

    @FXML private void openProposalCreation() {
        Book selected = selectedBook();
        if (selected == null) {
            return;
        }
        if (selected.getStatus() != BookStatus.AVAILABLE) {
            application.message("This book is reserved and cannot be traded right now.", true);
            return;
        }
        if (selected.getOwner().getUserId() == actorId) {
            application.message("You cannot propose a trade for your own listing.", true);
            return;
        }

        requestedTradeBook = selected;
        proposalRequestedSummary.setText("Requested: " + selected.getTitle() + " by " + selected.getAuthor()
                + " (" + selected.getPointValue() + " pts, " + selected.getCondition() + ") — Owner: " + selected.getOwner().getName());

        int memberId = actorId;
        run("Loading your available books for trade…", tools -> {
            List<Book> myAvailable = tools.books().getAvailableBooksByOwner(memberId);
            int spendable = tools.trades().getSpendableBalance(memberId);
            return new AvailableTradeData(myAvailable, spendable);
        }, data -> {
            offeredBookSelection.getItems().setAll(data.books());
            proposalSpendableInfo.setText("Your spendable balance: " + data.spendable() + " points");
            updateProposalPreview();
            show(proposalCreatePane);
        });
    }

    private record AvailableTradeData(List<Book> books, int spendable) {}

    private void updateProposalPreview() {
        if (requestedTradeBook == null) {
            proposalSettlementPreview.setText("");
            return;
        }
        List<Book> selectedOffers = offeredBookSelection.getSelectionModel().getSelectedItems();
        int requestedValue = requestedTradeBook.getPointValue();
        int offeredSum = selectedOffers.stream().mapToInt(Book::getPointValue).sum();
        int settlement = requestedValue - offeredSum;

        if (selectedOffers.isEmpty()) {
            proposalSettlementPreview.setText("Select at least 1 offered book. Requested value: " + requestedValue + " pts");
        } else if (settlement > 0) {
            proposalSettlementPreview.setText("Offered: " + offeredSum + " pts (" + selectedOffers.size() + " books). Difference = +" + settlement
                    + " pts (You will pay " + settlement + " points to owner upon acceptance)");
        } else if (settlement < 0) {
            proposalSettlementPreview.setText("Offered: " + offeredSum + " pts (" + selectedOffers.size() + " books). Difference = " + settlement
                    + " pts (Owner will pay " + (-settlement) + " points to you upon acceptance)");
        } else {
            proposalSettlementPreview.setText("Offered: " + offeredSum + " pts (" + selectedOffers.size() + " books). Even trade! (0 points transferred)");
        }
    }

    @FXML private void submitProposal() {
        if (requestedTradeBook == null) {
            return;
        }
        List<Book> selectedOffers = offeredBookSelection.getSelectionModel().getSelectedItems();
        if (selectedOffers.isEmpty()) {
            application.message("Select at least one book to offer.", true);
            return;
        }
        List<Integer> offeredIds = selectedOffers.stream().map(Book::getBookId).toList();
        int seekerId = actorId;
        int reqId = requestedTradeBook.getBookId();

        run("Submitting trade proposal…", tools -> tools.trades().createProposal(seekerId, reqId, offeredIds), proposal -> {
            application.message("Trade proposal submitted successfully!", false);
            openTrades();
        });
    }

    @FXML private void cancelProposalCreation() {
        requestedTradeBook = null;
        openLobby();
    }

    // ==================== PHASE 2: TRADES & PROPOSALS MANAGER ====================

    @FXML private void openTrades() {
        stopChatPolling();
        show(tradesPane);
        showIncomingProposals();
    }

    @FXML private void showIncomingProposals() {
        switchTradeTab(incomingBox);
        int memberId = actorId;
        run("Loading incoming proposals…", tools -> {
            List<TradeProposal> all = tools.trades().getProposalsByMember(memberId);
            return all.stream().filter(p -> p.getOriginalOwner().getUserId() == memberId).toList();
        }, rows -> incomingProposalList.getItems().setAll(rows));
    }

    @FXML private void showOutgoingProposals() {
        switchTradeTab(outgoingBox);
        int memberId = actorId;
        run("Loading outgoing proposals…", tools -> {
            List<TradeProposal> all = tools.trades().getProposalsByMember(memberId);
            return all.stream().filter(p -> p.getSeeker().getUserId() == memberId).toList();
        }, rows -> outgoingProposalList.getItems().setAll(rows));
    }

    @FXML private void showActiveExchanges() {
        switchTradeTab(exchangesBox);
        int memberId = actorId;
        run("Loading active exchanges…", tools -> tools.exchanges().getExchangesByMember(memberId),
                rows -> exchangeList.getItems().setAll(rows));
    }

    private void switchTradeTab(VBox selectedBox) {
        for (VBox box : List.of(incomingBox, outgoingBox, exchangesBox)) {
            box.setVisible(box == selectedBox);
            box.setManaged(box == selectedBox);
        }
    }

    @FXML private void acceptSelectedProposal() {
        TradeProposal selected = incomingProposalList.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select an incoming proposal first.", true);
            return;
        }
        if (selected.getStatus() != ProposalStatus.PENDING) {
            application.message("Only pending proposals can be accepted.", true);
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Accept trade proposal #" + selected.getProposalId()
                + "?\nSettlement amount: " + formatSettlement(selected) + "\nInvolved books will be reserved immediately.",
                ButtonType.YES, ButtonType.CANCEL);
        confirm.initOwner(bookRows.getScene().getWindow());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.YES) {
            return;
        }

        int memberId = actorId;
        run("Accepting proposal and reserving books…", tools -> tools.trades().acceptProposal(selected.getProposalId(), memberId), exchange -> {
            application.message("Trade accepted! Active exchange #" + exchange.getExchangeId() + " created.", false);
            showActiveExchanges();
        });
    }

    @FXML private void declineSelectedProposal() {
        TradeProposal selected = incomingProposalList.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select an incoming proposal first.", true);
            return;
        }
        if (selected.getStatus() != ProposalStatus.PENDING) {
            application.message("Only pending proposals can be declined.", true);
            return;
        }
        int memberId = actorId;
        run("Declining proposal…", tools -> {
            tools.trades().declineProposal(selected.getProposalId(), memberId);
            return null;
        }, ignored -> {
            application.message("Proposal declined.", false);
            showIncomingProposals();
        });
    }

    @FXML private void openProposalChat() {
        TradeProposal selected = incomingProposalList.getSelectionModel().getSelectedItem();
        if (selected == null) {
            selected = outgoingProposalList.getSelectionModel().getSelectedItem();
        }
        if (selected == null) {
            application.message("Select a proposal first.", true);
            return;
        }
        openProposalChatFor(selected);
    }

    @FXML private void openOutgoingProposalChat() {
        TradeProposal selected = outgoingProposalList.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select an outgoing proposal first.", true);
            return;
        }
        openProposalChatFor(selected);
    }

    @FXML private void openExchangeChatAndMeetup() {
        Exchange selected = exchangeList.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select an exchange first.", true);
            return;
        }
        openExchangeDetail(selected);
    }

    private void openProposalChatFor(TradeProposal proposal) {
        stopChatPolling();
        activeProposalId = proposal.getProposalId();
        activeExchangeId = null;
        lastMessageCursor = 0;
        chatMessages.getItems().clear();

        tradeDetailTitle.setText("Proposal #" + proposal.getProposalId() + " (" + proposal.getStatus() + ")");
        tradeDetailSummary.setText("Requested: " + proposal.getRequestedBook().getTitle() + " (" + proposal.getRequestedBook().getPointValue() + " pts)\n"
                + "Offered: " + formatOffered(proposal.getOfferedBooks()) + "\n"
                + "Settlement: " + formatSettlement(proposal));

        meetupContainer.setVisible(false);
        meetupContainer.setManaged(false);

        show(tradeDetailPane);
        loadChatMessages();
        startChatPolling();
    }

    private void openExchangeDetail(Exchange exchange) {
        stopChatPolling();
        activeProposalId = exchange.getProposal().getProposalId();
        activeExchangeId = exchange.getExchangeId();
        lastMessageCursor = 0;
        chatMessages.getItems().clear();

        tradeDetailTitle.setText("Exchange #" + exchange.getExchangeId() + " (" + exchange.getStatus() + ")");
        tradeDetailSummary.setText("Requested: " + exchange.getProposal().getRequestedBook().getTitle() + "\n"
                + "Settlement Amount: " + exchange.getSettlementAmount() + " points\n"
                + "Partner: " + (exchange.getProposal().getSeeker().getUserId() == actorId ? exchange.getProposal().getOriginalOwner().getName() : exchange.getProposal().getSeeker().getName()));

        meetupContainer.setVisible(true);
        meetupContainer.setManaged(true);

        show(tradeDetailPane);
        loadChatMessages();
        refreshMeetupData();
        startChatPolling();
    }

    // ==================== PHASE 2: INBOX CHAT (FR-12) ====================

    private void startChatPolling() {
        stopChatPolling();
        chatPolling = new Timeline(new KeyFrame(Duration.seconds(2), event -> {
            pollMessages();
            pollMeetups();
        }));
        chatPolling.setCycleCount(Animation.INDEFINITE);
        chatPolling.play();
    }

    private void stopChatPolling() {
        if (chatPolling != null) {
            chatPolling.stop();
            chatPolling = null;
        }
    }

    private void loadChatMessages() {
        if (activeProposalId == null) return;
        int propId = activeProposalId;
        int memberId = actorId;
        run("Loading messages…", tools -> tools.messages().getMessages(propId, memberId, 0), list -> {
            if (activeProposalId == null || activeProposalId != propId) return;
            chatMessages.getItems().setAll(list);
            if (!list.isEmpty()) {
                lastMessageCursor = list.get(list.size() - 1).getMessageId();
                chatMessages.scrollTo(list.size() - 1);
            }
        });
    }

    private void pollMessages() {
        if (activeProposalId == null || chatPollInFlight || services == null) return;
        int propId = activeProposalId;
        int memberId = actorId;
        int cursor = lastMessageCursor;
        Services tools = services;

        // Quiet background poll: application.run would disable the whole UI every 2 s
        chatPollInFlight = true;
        Task<List<Message>> poll = new Task<>() {
            @Override protected List<Message> call() {
                return tools.messages().getMessages(propId, memberId, cursor);
            }
        };
        poll.setOnSucceeded(event -> {
            chatPollInFlight = false;
            List<Message> newMessages = poll.getValue();
            // Ignore results that arrive after navigation, logout or a switch to another thread
            if (chatPolling == null || activeProposalId == null || activeProposalId != propId || newMessages.isEmpty()) {
                return;
            }
            chatMessages.getItems().addAll(newMessages);
            lastMessageCursor = newMessages.get(newMessages.size() - 1).getMessageId();
            chatMessages.scrollTo(chatMessages.getItems().size() - 1);
        });
        poll.setOnFailed(event -> chatPollInFlight = false); // transient; next tick retries
        Thread thread = new Thread(poll, "bookloop-chat-poll");
        thread.setDaemon(true);
        thread.start();
    }

    @FXML private void sendChatMessage() {
        String content = chatMessageInput.getText().strip();
        if (content.isEmpty() || activeProposalId == null) {
            return;
        }
        int propId = activeProposalId;
        int memberId = actorId;
        chatMessageInput.clear();

        run("Sending message…", tools -> tools.messages().sendMessage(propId, memberId, content), msg -> {
            chatMessages.getItems().add(msg);
            lastMessageCursor = Math.max(lastMessageCursor, msg.getMessageId());
            chatMessages.scrollTo(chatMessages.getItems().size() - 1);
        });
    }

    // ==================== PHASE 2: MEETUP NEGOTIATION (FR-13) ====================

    private void refreshMeetupData() {
        if (activeExchangeId == null) return;
        int exId = activeExchangeId;
        int memberId = actorId;
        run("Loading meetup details…", tools -> loadMeetupData(tools, exId, memberId), data -> applyMeetupData(exId, data));
    }

    private static MeetupData loadMeetupData(Services tools, int exId, int memberId) {
        Exchange exchange = tools.exchanges().getExchangeById(exId, memberId);
        Optional<Meetup> accepted = tools.meetups().getAcceptedMeetup(exId);
        Optional<LocalDateTime> deadline = tools.meetups().getMeetupDeadline(exId);
        List<Meetup> all = tools.meetups().getMeetupsByExchange(exId);
        return new MeetupData(exchange, accepted, deadline, all);
    }

    // Quiet poll piggybacking on the chat tick, so the other party's proposal appears within a few seconds
    private void pollMeetups() {
        if (activeExchangeId == null || meetupPollInFlight || services == null) return;
        int exId = activeExchangeId;
        int memberId = actorId;
        Services tools = services;
        meetupPollInFlight = true;
        Task<MeetupData> poll = new Task<>() {
            @Override protected MeetupData call() {
                return loadMeetupData(tools, exId, memberId);
            }
        };
        poll.setOnSucceeded(event -> {
            meetupPollInFlight = false;
            if (chatPolling != null && activeExchangeId != null && activeExchangeId == exId) {
                applyMeetupData(exId, poll.getValue());
            }
        });
        poll.setOnFailed(event -> meetupPollInFlight = false);
        Thread thread = new Thread(poll, "bookloop-meetup-poll");
        thread.setDaemon(true);
        thread.start();
    }

    private void applyMeetupData(int exId, MeetupData data) {
        if (activeExchangeId == null || activeExchangeId != exId) return;
        int memberId = actorId;
        Exchange exchange = data.exchange();
        ExchangeStatus status = exchange.getStatus();
        boolean seeker = exchange.getProposal().getSeeker().getUserId() == memberId;
        boolean youConfirmed = seeker ? exchange.isSeekerConfirmed() : exchange.isOwnerConfirmed();
        boolean otherConfirmed = seeker ? exchange.isOwnerConfirmed() : exchange.isSeekerConfirmed();
        boolean active = status == ExchangeStatus.ACTIVE;

        tradeDetailTitle.setText("Exchange #" + exId + " (" + status + ")");
        exchangeStatusLabel.setText(switch (status) {
            case COMPLETED -> "COMPLETED: both members confirmed the handover.";
            case NO_SHOW -> "NO_SHOW: the handover deadline passed. An administrator will review it.";
            case FROZEN -> "FROZEN: this exchange is under administrator review.";
            case CANCELLED -> "CANCELLED by an administrator.";
            default -> "Handover confirmed by you: " + (youConfirmed ? "yes" : "no")
                    + " · by the other member: " + (otherConfirmed ? "yes" : "no");
        });
        confirmHandoverBtn.setDisable(!(active && data.accepted().isPresent() && !youConfirmed));
        proposeMeetupBox.setVisible(active);
        proposeMeetupBox.setManaged(active);

        meetupHistoryList.getItems().setAll(data.all());
        if (data.accepted().isPresent()) {
            Meetup acc = data.accepted().get();
            String deadlineText = data.deadline().map(MemberController::local).orElse("None");
            agreedMeetupLabel.setText("Agreed Meetup: " + acc.getLocation() + " at " + local(acc.getMeetTime())
                    + "\nDeadline (Agreed +24h): " + deadlineText);
        } else {
            agreedMeetupLabel.setText("No meetup agreed yet.");
        }

        // A pending suggestion from the other participant can be accepted, declined or countered
        Optional<Meetup> pending = data.all().stream()
                .filter(m -> m.getStatus() == MeetupStatus.PENDING)
                .findFirst();
        boolean fromOther = active && pending.isPresent() && pending.get().getProposer().getUserId() != memberId;
        if (fromOther) {
            activePendingMeetupId = pending.get().getMeetupId();
            pendingMeetupText.setText("Pending suggestion from " + pending.get().getProposer().getName() + ":\n"
                    + pending.get().getLocation() + " on " + local(pending.get().getMeetTime()));
        } else {
            activePendingMeetupId = null;
        }
        pendingMeetupBox.setVisible(fromOther);
        pendingMeetupBox.setManaged(fromOther);
    }

    private record MeetupData(Exchange exchange, Optional<Meetup> accepted, Optional<LocalDateTime> deadline, List<Meetup> all) {}

    /** Validates the meetup inputs; the typed local time is converted to UTC. Returns null after showing why not. */
    private LocalDateTime meetupTimeUtc() {
        if (meetupLocationInput.getText().isBlank()) {
            application.message("Meetup location is required.", true);
            return null;
        }
        try {
            return LocalDateTime.parse(meetupTimeInput.getText().strip(), TIME_FORMATTER)
                    .atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException e) {
            application.message("Invalid date format. Use YYYY-MM-DD HH:mm (e.g. 2026-12-05 15:30)", true);
            return null;
        }
    }

    @FXML private void proposeMeetup() {
        if (activeExchangeId == null) return;
        LocalDateTime meetTimeUtc = meetupTimeUtc();
        if (meetTimeUtc == null) return;
        String location = meetupLocationInput.getText().strip();
        int exId = activeExchangeId;
        int memberId = actorId;
        run("Proposing meetup…", tools -> tools.meetups().proposeMeetup(exId, memberId, location, meetTimeUtc), meetup -> {
            application.message("Meetup proposed successfully!", false);
            meetupLocationInput.clear();
            meetupTimeInput.clear();
            refreshMeetupData();
        });
    }

    @FXML private void counterMeetup() {
        if (activePendingMeetupId == null) return;
        LocalDateTime meetTimeUtc = meetupTimeUtc();
        if (meetTimeUtc == null) return;
        String location = meetupLocationInput.getText().strip();
        int mId = activePendingMeetupId;
        int memberId = actorId;
        run("Sending counter-proposal…", tools -> tools.meetups().counterPropose(mId, memberId, location, meetTimeUtc), meetup -> {
            application.message("Counter-proposal sent.", false);
            meetupLocationInput.clear();
            meetupTimeInput.clear();
            refreshMeetupData();
        });
    }

    @FXML private void confirmHandover() {
        if (activeExchangeId == null) return;
        int exId = activeExchangeId;
        int memberId = actorId;
        run("Confirming handover…", tools -> tools.exchanges().confirmHandover(exId, memberId), exchange -> {
            application.message(exchange.getStatus() == ExchangeStatus.COMPLETED
                    ? "Both members confirmed. Exchange completed!" : "Handover confirmed. Waiting for the other member.", false);
            refreshMeetupData();
        });
    }

    @FXML private void acceptMeetup() {
        if (activePendingMeetupId == null) return;
        int mId = activePendingMeetupId;
        int memberId = actorId;

        run("Accepting meetup…", tools -> tools.meetups().respondToMeetup(mId, memberId, MeetupStatus.ACCEPTED), m -> {
            application.message("Meetup agreed!", false);
            refreshMeetupData();
        });
    }

    @FXML private void declineMeetup() {
        if (activePendingMeetupId == null) return;
        int mId = activePendingMeetupId;
        int memberId = actorId;

        run("Declining meetup…", tools -> tools.meetups().respondToMeetup(mId, memberId, MeetupStatus.DECLINED), m -> {
            application.message("Meetup declined.", false);
            refreshMeetupData();
        });
    }

    // ==================== UTILITIES ====================

    @FXML private void openWishlist() {
        stopChatPolling();
        show(wishlistPane);
        wishRows.getItems().clear();
        int memberId = actorId;
        run("Loading your wishlist…", tools -> tools.wishlist().getWishlist(memberId).getItems(),
                rows -> wishRows.getItems().setAll(rows));
    }

    @FXML private void addWish() {
        String title = wishTitle.getText();
        String categoryValue = wishCategory.getText();
        int memberId = actorId;
        run("Adding title…", tools -> {
            tools.wishlist().add(memberId, title, categoryValue);
            return tools.wishlist().getWishlist(memberId).getItems();
        }, rows -> {
            wishRows.getItems().setAll(rows);
            wishTitle.clear();
            wishCategory.clear();
        });
    }

    @FXML private void removeWish() {
        WishlistItem item = wishRows.getSelectionModel().getSelectedItem();
        if (item == null) {
            application.message("Select a wishlist item first.", true);
            return;
        }
        int memberId = actorId;
        run("Removing title…", tools -> {
            tools.wishlist().remove(memberId, item.getItemId());
            return tools.wishlist().getWishlist(memberId).getItems();
        }, rows -> wishRows.getItems().setAll(rows));
    }

    @FXML private void openNotifications() {
        stopChatPolling();
        show(notificationPane);
        notificationRows.getItems().clear();
        int memberId = actorId;
        run("Loading notifications…", tools -> tools.notifications().getNotifications(memberId),
                rows -> notificationRows.getItems().setAll(rows));
    }

    @FXML private void markRead() {
        Notification selected = notificationRows.getSelectionModel().getSelectedItem();
        if (selected == null) {
            application.message("Select a notification first.", true);
            return;
        }
        int memberId = actorId;
        run("Updating notification…", tools -> {
            tools.notifications().markRead(memberId, selected.getNotificationId());
            return tools.notifications().getNotifications(memberId);
        }, rows -> notificationRows.getItems().setAll(rows));
    }

    private void show(VBox selected) {
        if (selected != tradeDetailPane) {
            stopChatPolling();
        }
        for (VBox pane : List.of(bookPane, formPane, wishlistPane, notificationPane, proposalCreatePane, tradesPane, tradeDetailPane)) {
            pane.setVisible(pane == selected);
            pane.setManaged(pane == selected);
        }
        filters.setVisible(!owned && selected == bookPane);
        filters.setManaged(!owned && selected == bookPane);
        ownerActions.setVisible(owned && selected == bookPane);
        ownerActions.setManaged(owned && selected == bookPane);
        flagBtn.setVisible(!owned && selected == bookPane);
        flagBtn.setManaged(!owned && selected == bookPane);
        if (proposeTradeBtn != null) {
            proposeTradeBtn.setVisible(!owned && selected == bookPane);
            proposeTradeBtn.setManaged(!owned && selected == bookPane);
        }
        application.message("", false);
    }

    private Book selectedBook() {
        Book book = bookRows.getSelectionModel().getSelectedItem();
        if (book == null) {
            application.message("Select a listing first.", true);
        }
        return book;
    }

    private <T> void run(String status, Function<Services, T> operation, Consumer<T> completed) {
        application.run(status, auth -> {
            if (services == null) {
                services = serviceFactory.apply(auth);
            }
            return operation.apply(services);
        }, completed);
    }

    private static Integer points(TextField field) {
        String text = field.getText().strip();
        try {
            return text.isEmpty() ? null : Integer.valueOf(text);
        } catch (NumberFormatException badPointValue) {
            throw new IllegalArgumentException("Point filters must be whole numbers");
        }
    }

    private static String local(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault()).format(TIME_FORMATTER);
    }

    private static String formatOffered(Iterable<Book> offered) {
        List<String> titles = new ArrayList<>();
        for (Book b : offered) {
            titles.add(b.getTitle() + " (" + b.getPointValue() + " pts)");
        }
        return String.join(", ", titles);
    }

    private static String formatSettlement(TradeProposal p) {
        int reqVal = p.getRequestedBook().getPointValue();
        int offSum = 0;
        for (Book b : p.getOfferedBooks()) {
            offSum += b.getPointValue();
        }
        int diff = reqVal - offSum;
        if (diff > 0) return "+" + diff + " pts (Seeker pays Owner)";
        if (diff < 0) return diff + " pts (Owner pays Seeker)";
        return "Even trade (0 pts)";
    }

    private static String bookText(Book book) {
        String cityValue = book.getOwner().getCity();
        String areaValue = book.getOwner().getArea();
        return book.getTitle() + " — " + book.getAuthor() + "\n" + book.getCategory() + " · "
                + book.getCondition().name().replace('_', ' ') + " · " + book.getPointValue() + " pts · "
                + book.getVisibility() + " · " + book.getStatus() + "\n" + book.getOwner().getUniversity().getName()
                + (cityValue == null ? "" : " · " + cityValue) + (areaValue == null ? "" : ", " + areaValue);
    }

    private static <T> void render(ListView<T> list, Function<T, String> text) {
        list.setCellFactory(ignored -> new ListCell<>() {
            @Override protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : text.apply(item));
                setWrapText(true);
            }
        });
    }
}
