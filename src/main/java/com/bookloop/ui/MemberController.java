package com.bookloop.ui;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Notification;
import com.bookloop.model.Visibility;
import com.bookloop.model.WishlistItem;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.BookService.ListingInput;
import com.bookloop.service.BookService.SearchFilters;
import com.bookloop.service.NotificationService;
import com.bookloop.service.WishlistService;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

public final class MemberController {
    public record Services(BookService books, WishlistService wishlist, NotificationService notifications) {
    }

    private AuthController application;
    private Function<AuthService, Services> serviceFactory;
    private Services services;
    private int actorId;
    private Visibility scope;
    private boolean owned;
    private Integer editingBookId;

    @FXML private VBox bookPane;
    @FXML private VBox formPane;
    @FXML private VBox wishlistPane;
    @FXML private VBox notificationPane;
    @FXML private FlowPane filters;
    @FXML private HBox ownerActions;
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

    @FXML
    private void initialize() {
        conditionFilter.getItems().setAll(Condition.values());
        bookCondition.getItems().setAll(Condition.values());
        bookVisibility.getItems().setAll(Visibility.values());
        render(bookRows, MemberController::bookText);
        render(wishRows, item -> item.getTitle() + (item.getCategory() == null ? "" : " · " + item.getCategory()));
        render(notificationRows, alert -> (alert.isRead() ? "Read" : "Unread") + " · "
                + alert.getCreatedAt().atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + "\n" + alert.getMessage());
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
        actorId = 0;
        editingBookId = null;
        bookRows.getItems().clear();
        wishRows.getItems().clear();
        notificationRows.getItems().clear();
        resultCount.setText("");
        for (TextField field : List.of(keyword, city, area, category, minPoints, maxPoints, bookTitle,
                bookAuthor, bookCategory, wishTitle, wishCategory)) {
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

    @FXML private void openWishlist() {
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
        for (VBox pane : List.of(bookPane, formPane, wishlistPane, notificationPane)) {
            pane.setVisible(pane == selected);
            pane.setManaged(pane == selected);
        }
        filters.setVisible(!owned);
        filters.setManaged(!owned);
        ownerActions.setVisible(owned);
        ownerActions.setManaged(owned);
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
