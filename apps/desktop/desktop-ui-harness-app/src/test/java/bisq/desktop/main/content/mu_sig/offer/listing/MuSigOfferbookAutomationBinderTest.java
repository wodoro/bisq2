/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferUtil;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigOfferbookAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsOfferbookSelectorsOutsideProductionView() {
        MuSigOfferbookView view = new MuSigOfferbookView(new MuSigOfferbookModel(), mock(MuSigOfferbookController.class));

        assertNoScope(view.getRoot());
        assertNoId(view.createOfferAction());

        new MuSigOfferbookAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-offerbook");
        assertId(view.createOfferAction(), "create-offer");
        assertId(view.marketSearchBox().lookup(".text-field"), "market-search");
        assertId(view.marketTypeMenu(), "market-type");
        assertId(view.fiatMarketsAction(), "fiat");
        assertId(view.otherMarketsAction(), "other");
    }

    // MB02: the user's offer has its action buttons in a box which shows while the row is selected. The label selects
    // the row; the details button gets its selector only while it shows.
    @Test
    void theUsersOfferAndItsDetailsButtonAreTaggedOnlyWhileTheyShow() {
        Label myOffer = new Label();
        myOffer.getStyleClass().add(MuSigOfferbookView.MY_OFFER_LABEL_BOX_STYLE_CLASS);
        Button details = new Button();
        details.getStyleClass().add(MuSigOfferbookView.SHOW_OFFER_DETAILS_STYLE_CLASS);
        HBox actions = new HBox(details);
        actions.setVisible(false);
        Button spareDetails = new Button();
        spareDetails.getStyleClass().add(MuSigOfferbookView.SHOW_OFFER_DETAILS_STYLE_CLASS);
        HBox spareRow = new HBox(spareDetails);
        spareRow.setVisible(false);
        VBox table = new VBox(new HBox(myOffer, actions), spareRow);

        MuSigOfferbookAutomationBinder.tagOfferCells(table);

        assertId(myOffer, MuSigOfferbookAutomationBinder.MY_OFFER_ID);
        assertNoId(details);

        actions.setVisible(true);
        MuSigOfferbookAutomationBinder.tagOfferCells(table);

        assertId(details, MuSigOfferbookAutomationBinder.OFFER_DETAILS_ID);
        assertNoId(spareDetails);

        actions.setVisible(false);
        MuSigOfferbookAutomationBinder.tagOfferCells(table);

        assertNoId(details);
    }

    // BT-23#2: a cell keeps the marker hidden while its offer is inside the bound or not the user's
    @Test
    void thePriceOutsideBoundMarkerIsTaggedOnlyWhileItShows() {
        Label hiddenMarker = new Label();
        hiddenMarker.getStyleClass().add(MuSigOfferUtil.PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS);
        hiddenMarker.setVisible(false);
        Label marker = new Label();
        marker.getStyleClass().add(MuSigOfferUtil.PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS);
        marker.setVisible(false);
        VBox table = new VBox(new HBox(hiddenMarker), new HBox(marker));

        MuSigOfferbookAutomationBinder.tagOfferCells(table);

        assertNoId(hiddenMarker);
        assertNoId(marker);

        marker.setVisible(true);
        MuSigOfferbookAutomationBinder.tagOfferCells(table);

        assertNoId(hiddenMarker);
        assertId(marker, MuSigOfferbookAutomationBinder.PRICE_OUTSIDE_BOUND_ID);
    }

    // The market list reuses its cells, so the selectors follow the market which a cell shows
    @Test
    void theMarketCellAndItsStarCarryTheMarketCode() {
        MarketCell eur = marketCell("EUR");
        MarketCell usd = marketCell("USD");
        MarketCell spareUsd = marketCell("USD");
        MarketCell empty = new MarketCell();
        VBox table = new VBox(eur, usd, spareUsd, empty);

        MuSigOfferbookAutomationBinder.tagMarketCells(table, "market-", "add-favourite-");

        assertId(eur, "market-eur");
        assertId(eur.star, "add-favourite-eur");
        assertThat(eur.star.getStyle()).isEqualTo(MuSigOfferbookAutomationBinder.HARNESS_STAR_STYLE);
        assertId(usd, "market-usd");
        assertNoId(spareUsd);
        assertNoId(spareUsd.star);
        assertNoId(empty);

        eur.show(item("XMR"));
        MuSigOfferbookAutomationBinder.tagMarketCells(table, "favourite-", "remove-favourite-");

        assertId(eur, "favourite-xmr");
        assertId(eur.star, "remove-favourite-xmr");
        assertId(usd, "favourite-usd");
    }

    // Live capture of WP-15c: after the search narrowed the market list to EUR, the reused cells which turned empty
    // kept the ids of their former markets, and EUR had no selector
    @Test
    void theMarketSelectorsFollowTheMarketsOfAFilteredTable() throws Exception {
        FilteredList<MuSigMarketItem> markets = new FilteredList<>(FXCollections.observableArrayList(
                Stream.of("AFN", "ALL", "DZD", "AOA", "ARS", "AMD", "AWG", "AUD", "AZN", "BSD", "BHD", "BDT", "EUR")
                        .map(MuSigOfferbookAutomationBinderTest::item)
                        .toList()));
        AtomicReference<TableView<MuSigMarketItem>> table = new AtomicReference<>();
        onFxThread(() -> {
            table.set(marketTable(markets));
            Stage stage = new Stage();
            stage.setScene(new Scene(table.get(), 300, 300));
            stage.show();
            MuSigOfferbookAutomationBinder.tagAfterEveryLayout(table.get(),
                    t -> MuSigOfferbookAutomationBinder.tagMarketCells(t, "market-", "add-favourite-"));
        });
        awaitOnFxThread(() -> idsOfCells(table.get()).contains("market-afn"), "the cell of AFN is tagged");

        onFxThread(() -> markets.setPredicate(item -> item.getRelevantMarketCode().equals("EUR")));

        awaitOnFxThread(() -> idsOfCells(table.get()).equals(List.of("market-eur")), "only the cell of EUR is tagged");
        onFxThread(() -> {
            assertThat(idsOfCells(table.get())).containsExactly("market-eur");
            assertThat(table.get().lookupAll("." + MuSigOfferbookView.FAVOURITE_LABEL_STYLE_CLASS).stream()
                    .map(DesktopAutomationMetadata::getId)
                    .flatMap(Optional::stream)
                    .toList()).containsExactly("add-favourite-eur");
            table.get().getScene().getWindow().hide();
        });
    }

    private static TableView<MuSigMarketItem> marketTable(FilteredList<MuSigMarketItem> markets) {
        TableView<MuSigMarketItem> table = new TableView<>(markets);
        TableColumn<MuSigMarketItem, MuSigMarketItem> column = new TableColumn<>();
        column.setCellValueFactory(features -> new ReadOnlyObjectWrapper<>(features.getValue()));
        // As the market cell of the view, which shows its star only with a market
        column.setCellFactory(c -> new TableCell<>() {
            private final Label star = new Label();
            private final HBox content = new HBox(new Label(), star);

            {
                star.getStyleClass().add(MuSigOfferbookView.FAVOURITE_LABEL_STYLE_CLASS);
            }

            @Override
            protected void updateItem(MuSigMarketItem item, boolean empty) {
                super.updateItem(item, empty);
                setGraphic(item != null && !empty ? content : null);
            }
        });
        table.getColumns().add(column);
        return table;
    }

    private static List<String> idsOfCells(Parent table) {
        return table.lookupAll(".table-cell").stream()
                .map(DesktopAutomationMetadata::getId)
                .flatMap(Optional::stream)
                .toList();
    }

    private static void onFxThread(Runnable runnable) throws Exception {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                runnable.run();
                done.complete(null);
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        done.get(10, TimeUnit.SECONDS);
    }

    // The table lays out its cells in a later pulse. A condition which never holds fails here, with its description,
    // and not later at an assertion about something else.
    private static void awaitOnFxThread(BooleanSupplier condition, String description) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        AtomicBoolean met = new AtomicBoolean();
        while (System.currentTimeMillis() < deadline) {
            onFxThread(() -> met.set(condition.getAsBoolean()));
            if (met.get()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Not met within 5000 ms: " + description);
    }

    private static MarketCell marketCell(String code) {
        MarketCell cell = new MarketCell();
        cell.show(item(code));
        return cell;
    }

    private static MuSigMarketItem item(String code) {
        MuSigMarketItem item = mock(MuSigMarketItem.class);
        when(item.getRelevantMarketCode()).thenReturn(code);
        return item;
    }

    private static final class MarketCell extends TableCell<MuSigMarketItem, MuSigMarketItem> {
        private final Label star = new Label();

        private MarketCell() {
            star.getStyleClass().add(MuSigOfferbookView.FAVOURITE_LABEL_STYLE_CLASS);
            getChildren().add(star);
        }

        private void show(MuSigMarketItem item) {
            updateItem(item, false);
        }
    }

    // The offer table reuses its cells, so the selector follows the first visible take button
    @Test
    void theFirstVisibleTakeButtonCarriesTheSelector() {
        Button first = takeButton();
        Button second = takeButton();
        VBox table = new VBox(first, second);

        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertId(first, "take-offer");
        assertNoId(second);

        first.setVisible(false);
        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertNoId(first);
        assertId(second, "take-offer");
    }

    @Test
    void aTableWithoutOffersHasNoTakeSelector() {
        Button other = new Button();
        VBox table = new VBox(other);

        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertNoId(other);
    }

    private static Button takeButton() {
        Button button = new Button();
        button.getStyleClass().add(MuSigOfferbookView.TAKE_OFFER_BUTTON_STYLE_CLASS);
        return button;
    }
}
