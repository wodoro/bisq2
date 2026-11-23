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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.mu_sig.offer.my_offers;

import bisq.common.monetary.PriceQuote;
import bisq.desktop.common.view.View;
import bisq.desktop.components.controls.BisqMenuItem;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.controls.Switch;
import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.components.table.RichTableView;
import bisq.desktop.main.content.components.MarketImageComposition;
import bisq.desktop.main.content.mu_sig.MuSigSecurityDepositDisplay;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferActions;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferUtil;
import bisq.i18n.Res;
import bisq.presentation.formatters.PriceFormatter;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Callback;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public class MuSigMyOffersView extends View<VBox, MuSigMyOffersModel, MuSigMyOffersController> {
    private static final double SIDE_PADDING = 40;
    private static final double BUSY_INDICATOR_SIZE = 18;
    // The cells of a deactivated offer are dimmed, except the switch and the actions
    private static final PseudoClass DEACTIVATED = PseudoClass.getPseudoClass("deactivated");
    static final String ACTIVE_SWITCH_STYLE_CLASS = "mu-sig-my-offers-active-switch";
    static final String MARKER_STYLE_CLASS = "mu-sig-my-offers-marker";
    static final String BUSY_INDICATOR_STYLE_CLASS = "mu-sig-my-offers-busy-indicator";
    static final String NO_FRESH_PRICE_HINT_STYLE_CLASS = "mu-sig-my-offers-no-fresh-price-hint";
    // By market, then by value; an offer without a trigger price comes last in the ascending order
    private static final Comparator<Optional<PriceQuote>> TRIGGER_PRICE_ORDER = Comparator.comparing(
            (Optional<PriceQuote> quote) -> quote.orElse(null),
            Comparator.nullsLast(Comparator.comparing((PriceQuote quote) -> quote.getMarket().getMarketCodes())
                    .thenComparingLong(PriceQuote::getValue)));

    private final RichTableView<MuSigOfferListItem> muSigMyOffersListView;
    private final Button createOfferButton;
    private BisqTableColumn<MuSigOfferListItem> myProfileColumn;

    public MuSigMyOffersView(MuSigMyOffersModel model, MuSigMyOffersController controller) {
        super(new VBox(), model, controller);

        muSigMyOffersListView = new RichTableView<>(
                model.getSortedMuSigMyOffersListItems(),
                Res.get("muSig.offer.mine.headline"),
                Res.get("muSig.offer.mine.numOffers"),
                controller::applySearchPredicate);
        muSigMyOffersListView.getStyleClass().add("mu-sig-my-offers-table");
        createOfferButton = new Button(Res.get("muSig.offer.mine.createOfferButton"));
        createOfferButton.getStyleClass().addAll("create-offer-button", "normal-text");
        HBox.setMargin(createOfferButton, new Insets(0, 0, 0, 15));
        muSigMyOffersListView.getHeaderBox().getChildren().add(createOfferButton);
        configMuSigMyOffersListView();
        // The columns do not fit at the default window, so they scroll instead of being cut off
        muSigMyOffersListView.getTableView().scrollHorizontallyWhenColumnsDoNotFit();
        VBox.setVgrow(muSigMyOffersListView, Priority.ALWAYS);

        root.setPadding(new Insets(0, SIDE_PADDING, 0, SIDE_PADDING));
        root.getChildren().addAll(muSigMyOffersListView);
    }

    @Override
    protected void onViewAttached() {
        muSigMyOffersListView.initialize();
        muSigMyOffersListView.resetSearch();
        muSigMyOffersListView.sort();
        myProfileColumn.visibleProperty().set(model.isShouldShowMyProfileColumn());

        createOfferButton.setOnAction(e -> controller.onCreateOffer());

        List<String> csvHeaders = muSigMyOffersListView.buildCsvHeaders();
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.active").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.triggerPrice").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.market").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.myProfile").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.baseAmount").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.price").toUpperCase());
        csvHeaders.add(Res.get("muSig.offer.mine.table.header.paymentMethods").toUpperCase());
        muSigMyOffersListView.setCsvHeaders(Optional.of(csvHeaders));

        // Built at the export, as the state and the trigger price of a row change while My offers is shown
        muSigMyOffersListView.setCsvDataSupplier(this::buildCsvData);
    }

    @Override
    protected void onViewDetached() {
        muSigMyOffersListView.dispose();

        createOfferButton.setOnAction(null);
    }

    private List<List<String>> buildCsvData() {
        return muSigMyOffersListView.getItems().stream()
                .map(item -> {
                    List<String> cellDataInRow = muSigMyOffersListView.getBisqTableColumnsForCsv()
                            .map(bisqTableColumn -> bisqTableColumn.resolveValueForCsv(item))
                            .collect(Collectors.toList());

                    // Add the state
                    boolean activated = model.findRowState(item.getOffer().getId())
                            .map(rowState -> rowState.getActivated().get())
                            .orElse(true);
                    cellDataInRow.add(activated
                            ? Res.get("muSig.offer.mine.table.cell.active.activated")
                            : Res.get("muSig.offer.mine.table.cell.active.deactivated"));

                    // Add the trigger price, empty without one
                    cellDataInRow.add(findTriggerPriceQuote(item).map(PriceFormatter::formatWithCode).orElse(""));

                    // Add market
                    cellDataInRow.add(item.getMarket().getMarketDisplayName());

                    // Add my profile
                    cellDataInRow.add(item.getMakerUserProfile().getUserName());

                    // Add base amount
                    cellDataInRow.add(item.getBaseAmountWithSymbol());

                    // Add price
                    cellDataInRow.add(item.getOfferPriceWithSpec());

                    // Add payment methods
                    cellDataInRow.add(item.getPaymentMethodsAsString());

                    return cellDataInRow;
                })
                .collect(Collectors.toList());
    }

    @VisibleForTesting
    RichTableView<MuSigOfferListItem> getTableView() {
        return muSigMyOffersListView;
    }

    // UI harness accessor
    Button createOfferButton() {
        return createOfferButton;
    }

    private void configMuSigMyOffersListView() {
        muSigMyOffersListView.getColumns().add(muSigMyOffersListView.getTableView().getSelectionMarkerColumn());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.active"))
                .left()
                .fixWidth(100)
                .comparator(Comparator.comparing(item -> model.findRowState(item.getOffer().getId())
                        .map(rowState -> rowState.getActivated().get())
                        .orElse(true)))
                .setCellFactory(getActiveCellFactory())
                .includeForCsv(false)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.market"))
                .left()
                .fixWidth(81)
                .comparator(Comparator.comparing(MuSigOfferListItem::getMarket))
                .setCellFactory(getMarketCellFactory())
                .includeForCsv(false)
                .build());

        myProfileColumn = new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.myProfile"))
                .left()
                .minWidth(140)
                .comparator(Comparator.comparing(item -> item.getMakerUserProfile().getNickName()))
                .setCellFactory(MuSigOfferUtil.getUserProfileCellFactory())
                .includeForCsv(false)
                .build();
        muSigMyOffersListView.getColumns().add(myProfileColumn);

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.offerId"))
                .left()
                .minWidth(100)
                .comparator(Comparator.comparing(MuSigOfferListItem::getOfferId))
                .valueSupplier(MuSigOfferListItem::getOfferId)
                .build());

        BisqTableColumn<MuSigOfferListItem> dateColumn = new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.date"))
                .left()
                .minWidth(160)
                .comparator(Comparator.comparing(MuSigOfferListItem::getOfferDate))
                .valueSupplier(MuSigOfferListItem::getOfferDateString)
                .sortType(TableColumn.SortType.ASCENDING)
                .build();
        muSigMyOffersListView.getColumns().add(dateColumn);
        muSigMyOffersListView.getSortOrder().add(dateColumn);

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.offerType"))
                .left()
                .minWidth(100)
                .comparator(Comparator.comparing(MuSigOfferListItem::getOfferIntentText))
                .valueSupplier(MuSigOfferListItem::getOfferIntentText)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.baseAmount"))
                .left()
                .minWidth(160)
                .comparator(Comparator.comparing(MuSigOfferListItem::getBaseAmountWithSymbol))
                .setCellFactory(MuSigOfferUtil.getBaseAmountCellFactory(true))
                .includeForCsv(false)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.quoteAmount"))
                .left()
                .minWidth(130)
                .comparator(Comparator.comparing(MuSigOfferListItem::getQuoteAmountWithSymbol))
                .valueSupplier(MuSigOfferListItem::getQuoteAmountWithSymbol)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.price"))
                .left()
                .minWidth(220)
                .comparator(Comparator.comparingLong(MuSigOfferListItem::getPriceAsLong))
                .setCellFactory(MuSigOfferUtil.getPriceCellFactory())
                .includeForCsv(false)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.triggerPrice"))
                .left()
                .minWidth(170)
                .comparator(Comparator.comparing(this::findTriggerPriceQuote, TRIGGER_PRICE_ORDER))
                .setCellFactory(getTriggerPriceCellFactory())
                .includeForCsv(false)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.deposit"))
                .left()
                .minWidth(80)
                .comparator(Comparator.comparing(MuSigOfferListItem::getDeposit))
                .valueSupplier(MuSigOfferListItem::getDeposit)
                .tooltipSupplier(item -> MuSigSecurityDepositDisplay.percentageTooltip())
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .title(Res.get("muSig.offer.mine.table.header.paymentMethods"))
                .left()
                .minWidth(140)
                .setCellFactory(MuSigOfferUtil.getPaymentCellFactory())
                .comparator(Comparator.comparing(MuSigOfferListItem::getPaymentMethodsAsString))
                .includeForCsv(false)
                .build());

        muSigMyOffersListView.getColumns().add(new BisqTableColumn.Builder<MuSigOfferListItem>()
                .setCellFactory(getActionButtonsCellFactory())
                .minWidth(150)
                .includeForCsv(false)
                .build());
    }

    private Optional<PriceQuote> findTriggerPriceQuote(MuSigOfferListItem item) {
        return model.findRowState(item.getOffer().getId()).flatMap(rowState -> rowState.getTriggerPriceQuote().get());
    }

    private Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>, TableCell<MuSigOfferListItem, MuSigOfferListItem>> getActiveCellFactory() {
        return column -> new TableCell<>() {
            private final Switch activeSwitch = new Switch();
            // A disabled control shows no tooltip, so the box carries it
            private final HBox switchBox = new HBox(activeSwitch);
            private final BisqTooltip tooltip = new BisqTooltip();
            // Why the offer is not taken or cannot be activated (rule 20 of trigger-price.md). Next to the switch, as
            // the trigger price column is only reached by scrolling; one marker, its tooltip names every reason
            private final ImageView marker = ImageUtil.getImageViewById("warning-yellow");
            private final BisqTooltip markerTooltip = new BisqTooltip();
            // In the place of the marker while an activation or deactivation runs, so that a pending switch differs
            // from a switch which is disabled while new trades are not allowed
            private final ProgressIndicator busyIndicator = new ProgressIndicator();
            private final HBox cellBox = new HBox(6, switchBox, marker, busyIndicator);
            private final ChangeListener<Boolean> activatedListener = (observable, oldValue, newValue) ->
                    applyActivated(newValue);
            @Nullable
            private MuSigMyOfferRowState rowState;

            {
                getStyleClass().add("mu-sig-my-offers-active-cell");
                activeSwitch.getStyleClass().add(ACTIVE_SWITCH_STYLE_CLASS);
                switchBox.setAlignment(Pos.CENTER_LEFT);
                Tooltip.install(switchBox, tooltip);
                cellBox.setAlignment(Pos.CENTER_LEFT);
                marker.getStyleClass().add(MARKER_STYLE_CLASS);
                Tooltip.install(marker, markerTooltip);
                busyIndicator.getStyleClass().add(BUSY_INDICATOR_STYLE_CLASS);
                busyIndicator.setMinSize(BUSY_INDICATOR_SIZE, BUSY_INDICATOR_SIZE);
                busyIndicator.setMaxSize(BUSY_INDICATOR_SIZE, BUSY_INDICATOR_SIZE);
                busyIndicator.setVisible(false);
                busyIndicator.setManaged(false);
            }

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                unbindRowState();
                rowState = item != null && !empty ? model.findRowState(item.getOffer().getId()).orElse(null) : null;
                if (rowState != null) {
                    MuSigMyOfferRowState state = rowState;
                    applyActivated(state.getActivated().get());
                    state.getActivated().addListener(activatedListener);
                    activeSwitch.disableProperty().bind(state.getSwitchDisabled());
                    tooltip.textProperty().bind(state.getSwitchTooltip());
                    activeSwitch.accessibleTextProperty().bind(state.getSwitchAccessibleText());
                    markerTooltip.textProperty().bind(state.getMarkerTooltip());
                    marker.accessibleTextProperty().bind(state.getMarkerTooltip());
                    marker.visibleProperty().bind(state.getMarkerTooltip().isNotEmpty().and(state.getPending().not()));
                    marker.managedProperty().bind(marker.visibleProperty());
                    busyIndicator.visibleProperty().bind(state.getPending());
                    busyIndicator.managedProperty().bind(state.getPending());
                    // Indeterminate only while shown, so that a hidden indicator does not animate
                    busyIndicator.progressProperty().bind(Bindings.when(state.getPending()).then(-1d).otherwise(0d));
                    // The switch shows the state of the store only: a click asks for the other state
                    activeSwitch.setOnAction(e -> {
                        boolean requested = activeSwitch.isSelected();
                        activeSwitch.setSelected(state.getActivated().get());
                        controller.onSetActive(item.getOffer(), requested);
                    });
                    setGraphic(cellBox);
                } else {
                    setRowDeactivated(false);
                    setGraphic(null);
                }
            }

            private void applyActivated(boolean activated) {
                activeSwitch.setSelected(activated);
                setRowDeactivated(!activated);
            }

            private void setRowDeactivated(boolean deactivated) {
                TableRow<?> row = getTableRow();
                if (row != null) {
                    row.pseudoClassStateChanged(DEACTIVATED, deactivated);
                }
            }

            private void unbindRowState() {
                if (rowState != null) {
                    rowState.getActivated().removeListener(activatedListener);
                    rowState = null;
                }
                activeSwitch.disableProperty().unbind();
                tooltip.textProperty().unbind();
                activeSwitch.accessibleTextProperty().unbind();
                markerTooltip.textProperty().unbind();
                marker.accessibleTextProperty().unbind();
                marker.visibleProperty().unbind();
                marker.managedProperty().unbind();
                busyIndicator.visibleProperty().unbind();
                busyIndicator.managedProperty().unbind();
                busyIndicator.progressProperty().unbind();
                busyIndicator.setVisible(false);
                busyIndicator.setManaged(false);
                activeSwitch.setOnAction(null);
            }
        };
    }

    private Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>, TableCell<MuSigOfferListItem, MuSigOfferListItem>> getTriggerPriceCellFactory() {
        return column -> new TableCell<>() {
            private final Label priceLabel = new Label();
            // The trigger price cannot be checked without a fresh market price
            private final Label noFreshPriceHint = new Label(
                    Res.get("muSig.offer.mine.table.cell.triggerPrice.noFreshPrice"));
            // Below the price, so that the column needs no room for both
            private final VBox box = new VBox(2, priceLabel, noFreshPriceHint);
            @Nullable
            private MuSigMyOfferRowState rowState;

            {
                // Not dimmed in a deactivated row: it tells why the offer is deactivated
                getStyleClass().add("mu-sig-my-offers-trigger-price-cell");
                box.setAlignment(Pos.CENTER_LEFT);
                noFreshPriceHint.getStyleClass().add(NO_FRESH_PRICE_HINT_STYLE_CLASS);
                noFreshPriceHint.setTooltip(
                        new BisqTooltip(Res.get("muSig.offer.mine.table.cell.triggerPrice.noFreshPrice.tooltip")));
            }

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                unbindRowState();
                rowState = item != null && !empty ? model.findRowState(item.getOffer().getId()).orElse(null) : null;
                if (rowState != null) {
                    priceLabel.textProperty().bind(rowState.getTriggerPrice());
                    // While the price meets the trigger price the marker says enough
                    noFreshPriceHint.visibleProperty().bind(rowState.getNoFreshMarketPrice()
                            .and(rowState.getTriggerPriceMet().not()));
                    noFreshPriceHint.managedProperty().bind(noFreshPriceHint.visibleProperty());
                    setGraphic(box);
                } else {
                    setGraphic(null);
                }
            }

            private void unbindRowState() {
                priceLabel.textProperty().unbind();
                noFreshPriceHint.visibleProperty().unbind();
                noFreshPriceHint.managedProperty().unbind();
                rowState = null;
            }
        };
    }

    private Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>, TableCell<MuSigOfferListItem, MuSigOfferListItem>> getActionButtonsCellFactory() {
        return column -> new TableCell<>() {
            private static final double PREF_WIDTH = 132;
            private static final double PREF_HEIGHT = 26;

            private final HBox myOfferMainBox = new HBox();
            private final HBox myOfferActionsMenuBox = new HBox(5);
            private final BisqMenuItem removeOfferMenuItem = new BisqMenuItem("delete-t-grey", "delete-t-red");
            private final BisqMenuItem copyOfferMenuItem = new BisqMenuItem("copy-grey", "copy-white");
            private final BisqMenuItem editOfferMenuItem = new BisqMenuItem("edit-grey", "edit-white");
            private final BisqMenuItem goToOfferMenuItem = new BisqMenuItem("open-link-grey", "open-link-white");
            private final ChangeListener<Boolean> selectedListener = (observable, oldValue, newValue) -> {
                boolean shouldShow = newValue || getTableRow().isHover();
                myOfferActionsMenuBox.setVisible(shouldShow);
                myOfferActionsMenuBox.setManaged(shouldShow);
            };

            {
                getStyleClass().add("mu-sig-my-offers-actions-cell");
                myOfferMainBox.setMinWidth(PREF_WIDTH);
                myOfferMainBox.setPrefWidth(PREF_WIDTH);
                myOfferMainBox.setMaxWidth(PREF_WIDTH);
                myOfferMainBox.setMinHeight(PREF_HEIGHT);
                myOfferMainBox.setPrefHeight(PREF_HEIGHT);
                myOfferMainBox.setMaxHeight(PREF_HEIGHT);
                myOfferMainBox.getChildren().addAll(myOfferActionsMenuBox);

                myOfferActionsMenuBox.setMinWidth(PREF_WIDTH);
                myOfferActionsMenuBox.setPrefWidth(PREF_WIDTH);
                myOfferActionsMenuBox.setMaxWidth(PREF_WIDTH);
                myOfferActionsMenuBox.setMinHeight(PREF_HEIGHT);
                myOfferActionsMenuBox.setPrefHeight(PREF_HEIGHT);
                myOfferActionsMenuBox.setMaxHeight(PREF_HEIGHT);
                if (MuSigOfferActions.EDIT_OFFER_AVAILABLE) {
                    myOfferActionsMenuBox.getChildren().add(editOfferMenuItem);
                }
                if (MuSigOfferActions.COPY_OFFER_AVAILABLE) {
                    myOfferActionsMenuBox.getChildren().add(copyOfferMenuItem);
                }
                myOfferActionsMenuBox.getChildren().addAll(goToOfferMenuItem, removeOfferMenuItem);
                myOfferActionsMenuBox.setAlignment(Pos.CENTER);

                removeOfferMenuItem.useIconOnly();
                removeOfferMenuItem.setTooltip(Res.get("offer.delete"));

                copyOfferMenuItem.useIconOnly();
                copyOfferMenuItem.setTooltip(Res.get("offer.copy"));

                editOfferMenuItem.useIconOnly();
                editOfferMenuItem.setTooltip(Res.get("offer.edit"));

                goToOfferMenuItem.useIconOnly();
                goToOfferMenuItem.setTooltip(Res.get("muSig.offer.mine.table.cell.actionButtons.goToOffer.tooltip"));
            }

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                resetRowEventHandlersAndListeners();
                resetVisibilities();
                unbindRowState();

                if (item != null && !empty) {
                    setUpRowEventHandlersAndListeners();
                    // A deactivated offer, one whose publish the account rule refused and every offer while new
                    // trades are not allowed are not in the offerbook, so there is nothing to go to
                    model.findRowState(item.getOffer().getId()).ifPresent(rowState -> {
                        goToOfferMenuItem.visibleProperty().bind(rowState.getGoToOfferShown());
                        goToOfferMenuItem.managedProperty().bind(rowState.getGoToOfferShown());
                    });
                    setGraphic(myOfferMainBox);
                    goToOfferMenuItem.setOnAction(e -> controller.onGoToOffer(item.getOffer()));
                    removeOfferMenuItem.setOnAction(e -> controller.onRemoveOffer(item.getOffer()));
                } else {
                    resetRowEventHandlersAndListeners();
                    resetVisibilities();
                    goToOfferMenuItem.setOnAction(null);
                    removeOfferMenuItem.setOnAction(null);
                    setGraphic(null);
                }
            }

            private void setUpRowEventHandlersAndListeners() {
                TableRow<?> row = getTableRow();
                if (row != null) {
                    row.setOnMouseEntered(e -> {
                        boolean shouldShow = row.isSelected() || row.isHover();
                        myOfferActionsMenuBox.setVisible(shouldShow);
                        myOfferActionsMenuBox.setManaged(shouldShow);
                    });
                    row.setOnMouseExited(e -> {
                        boolean shouldShow = row.isSelected();
                        myOfferActionsMenuBox.setVisible(shouldShow);
                        myOfferActionsMenuBox.setManaged(shouldShow);
                    });
                    row.selectedProperty().addListener(selectedListener);
                }
            }

            private void resetRowEventHandlersAndListeners() {
                TableRow<?> row = getTableRow();
                if (row != null) {
                    row.setOnMouseEntered(null);
                    row.setOnMouseExited(null);
                    row.selectedProperty().removeListener(selectedListener);
                }
            }

            private void unbindRowState() {
                goToOfferMenuItem.visibleProperty().unbind();
                goToOfferMenuItem.managedProperty().unbind();
                goToOfferMenuItem.setVisible(true);
                goToOfferMenuItem.setManaged(true);
            }

            private void resetVisibilities() {
                myOfferActionsMenuBox.setVisible(false);
                myOfferActionsMenuBox.setManaged(false);
            }
        };
    }

    public static Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>,
            TableCell<MuSigOfferListItem, MuSigOfferListItem>> getMarketCellFactory() {
        return column -> new TableCell<>() {
            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                if (item != null && !empty) {
                    StackPane tradePairImage = MarketImageComposition.getMarketPairIcons(item.getMarket().getBaseCurrencyCode(),
                            item.getMarket().getQuoteCurrencyCode());
                    setGraphic(tradePairImage);
                } else {
                    setGraphic(null);
                }
            }
        };
    }
}
