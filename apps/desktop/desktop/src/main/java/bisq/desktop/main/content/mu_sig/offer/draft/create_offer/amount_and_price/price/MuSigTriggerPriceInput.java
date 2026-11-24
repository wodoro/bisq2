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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.price;

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.desktop.common.Icons;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.components.controls.validator.SettableErrorValidator;
import bisq.desktop.main.content.mu_sig.offer.draft.MuSigTriggerPriceFormatter;
import bisq.desktop.main.content.mu_sig.offer.draft.components.MuSigPriceText;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigTriggerPriceException;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.TriggerPriceSelection;
import de.jensd.fx.fontawesome.AwesomeIcon;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import lombok.Getter;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * The optional trigger price of the new offer. Every change of the text goes to the draft, which decides whether the
 * price can be set; the reason shows while the field has no focus, and after Next. The trigger price is private to the
 * maker, so no input is logged.
 */
class MuSigTriggerPriceInput {
    private static final long FRESHNESS_CHECK_INTERVAL_MS = 30_000;

    private final Controller controller;

    MuSigTriggerPriceInput(CreateOfferUseCase createOfferUseCase, MarketPriceService marketPriceService) {
        this(createOfferUseCase, marketPriceService, FRESHNESS_CHECK_INTERVAL_MS);
    }

    MuSigTriggerPriceInput(CreateOfferUseCase createOfferUseCase,
                           MarketPriceService marketPriceService,
                           long freshnessCheckIntervalMs) {
        controller = new Controller(createOfferUseCase, marketPriceService, freshnessCheckIntervalMs);
    }

    HBox getRoot() {
        return controller.view.getRoot();
    }

    TextInputControl getTextInputControl() {
        return controller.view.input.getTextInputControl();
    }

    Label getInfoLabel() {
        return controller.view.info;
    }

    // Also for a draft which cleared its trigger price. With a fixed price the hidden field keeps its text.
    void renderDraft() {
        controller.renderDraft();
    }

    /**
     * Takes the text as if the focus had left the field.
     *
     * @return why the text is not a trigger price which can be set
     */
    Optional<Rejection> commitAndFindRejection() {
        controller.commit();
        Optional<Rejection> rejection = controller.findRejection();
        controller.model.rejected = rejection.isPresent();
        return rejection;
    }

    void requestFocusOnText() {
        getTextInputControl().requestFocus();
        getTextInputControl().selectAll();
    }

    void reset() {
        controller.model.reset();
    }

    /**
     * @param invalidInput Whether the text is no price. Otherwise the market price meets it.
     */
    record Rejection(String message, boolean invalidInput) {
    }

    private static class Controller implements bisq.desktop.common.view.Controller {
        private final Model model;
        @Getter
        private final View view;
        private final MarketPriceService marketPriceService;
        private final MarketSelection marketSelection;
        private final PriceSelection priceSelection;
        private final TriggerPriceSelection triggerPriceSelection;
        private final Set<Pin> pins = new HashSet<>();
        private final Set<Subscription> subscriptions = new HashSet<>();
        private final long freshnessCheckIntervalMs;
        private boolean renderingDraft;
        private UIScheduler freshnessScheduler;

        private Controller(CreateOfferUseCase createOfferUseCase,
                           MarketPriceService marketPriceService,
                           long freshnessCheckIntervalMs) {
            this.marketPriceService = marketPriceService;
            this.freshnessCheckIntervalMs = freshnessCheckIntervalMs;
            marketSelection = createOfferUseCase.getMarketSelection();
            priceSelection = createOfferUseCase.getPriceSelection();
            triggerPriceSelection = createOfferUseCase.getTriggerPriceSelection();
            model = new Model();
            view = new View(model, this);
        }

        @Override
        public void onActivate() {
            model.focused = false;
            model.description.set(Res.get("muSig.offer.create.price.triggerPrice.description",
                    marketSelection.getMarket().getQuoteCurrencyCode()));
            model.explanation.set(MuSigTriggerPriceFormatter.formatExplanation(triggerPriceSelection.isMetBelow()));
            renderDraft();
            // The subscription also calls at once
            render(() -> subscriptions.add(EasyBind.subscribe(model.text, this::onText)));
            // A market price can meet the trigger price, or no longer meet it, while the step is shown
            pins.add(marketPriceService.getMarketPriceByCurrencyMap()
                    .addObserver(() -> UIThread.run(this::update)));
            // A market price turns stale without a change
            freshnessScheduler = UIScheduler.run(this::update).periodically(freshnessCheckIntervalMs);
        }

        @Override
        public void onDeactivate() {
            freshnessScheduler.stop();
            subscriptions.forEach(Subscription::unsubscribe);
            subscriptions.clear();
            pins.forEach(Pin::unbind);
            pins.clear();
        }

        private void onText(String text) {
            if (renderingDraft) {
                return;
            }
            model.rejected = false;
            model.clearCount = triggerPriceSelection.getClearCount();
            triggerPriceSelection.onSetTriggerPrice(parse(text));
            update();
        }

        private void onFocused(boolean focused) {
            // The subscription also calls at once, without an edit which could be complete
            boolean focusLost = model.focused && !focused;
            model.focused = focused;
            if (focusLost) {
                commit();
            } else {
                // The text field resets its validation when it gets the focus
                model.error.set(null);
                update();
            }
        }

        // Shows the price as it was understood, in the precision of the prices of the market, and keeps just that price.
        // The reason also shows for a field which keeps the focus, until the next edit.
        private void commit() {
            if (findTextRefusal().isEmpty()) {
                triggerPriceSelection.getTriggerPrice()
                        .flatMap(triggerPrice -> parse(MuSigPriceText.format(triggerPrice)))
                        .ifPresent(shownPrice -> triggerPriceSelection.onSetTriggerPrice(Optional.of(shownPrice)));
                renderDraft();
            }
            showError();
        }

        // The draft has no text which is no price. The field keeps it, as an empty field would be valid, unless another
        // market or direction cleared the draft.
        private void renderDraft() {
            if (!priceSelection.getUseFixPrice()) {
                Optional<PriceQuote> triggerPrice = triggerPriceSelection.getTriggerPrice();
                if (triggerPrice.isPresent() || !isRefusedTextOfDraft()) {
                    render(() -> model.text.set(triggerPrice.map(MuSigPriceText::format).orElse("")));
                }
            }
            update();
        }

        private boolean isRefusedTextOfDraft() {
            return findTextRefusal().isPresent() && triggerPriceSelection.getClearCount() == model.clearCount;
        }

        // Only a text of the user goes to the draft, and not the one which is rendered from it
        private void render(Runnable projection) {
            renderingDraft = true;
            try {
                projection.run();
            } finally {
                renderingDraft = false;
            }
        }

        private void update() {
            model.info.set(MuSigTriggerPriceFormatter.formatInfo(triggerPriceSelection.isMetBelow(),
                    triggerPriceSelection.findFreshMarketPriceQuote(),
                    triggerPriceSelection.getTriggerPrice().isPresent()));
            if (model.focused && !model.rejected) {
                model.error.set(null);
            } else {
                showError();
            }
        }

        private void showError() {
            model.error.set(findError().orElse(null));
        }

        private Optional<String> findError() {
            if (priceSelection.getUseFixPrice()) {
                return Optional.empty();
            }
            return findTextRefusal()
                    .map(refusal -> MuSigPriceText.formatRefusal(refusal, marketSelection.getMarket()))
                    .or(() -> triggerPriceSelection.findRefusal().map(refusal ->
                            MuSigTriggerPriceFormatter.formatRefusal(refusal, triggerPriceSelection.isMetBelow())));
        }

        private Optional<Rejection> findRejection() {
            if (priceSelection.getUseFixPrice()) {
                return Optional.empty();
            }
            return findTextRefusal()
                    .map(refusal -> new Rejection(formatTextRefusalWarning(refusal), true))
                    .or(() -> triggerPriceSelection.findRefusal().map(refusal -> new Rejection(
                            MuSigTriggerPriceFormatter.formatRefusalWarning(refusal, triggerPriceSelection.isMetBelow()),
                            refusal.reason() != MuSigTriggerPriceException.Reason.ALREADY_MET)));
        }

        private String formatTextRefusalWarning(MuSigPriceText.Refusal refusal) {
            return switch (refusal) {
                case AMBIGUOUS -> Res.get("muSig.offer.create.price.triggerPrice.ambiguous.warning");
                case NO_NUMBER -> Res.get("muSig.offer.create.price.triggerPrice.malformed.warning",
                        MuSigPriceText.getExample(marketSelection.getMarket()));
                case TOO_LONG -> Res.get("muSig.offer.create.price.triggerPrice.tooLong.warning");
            };
        }

        private Optional<PriceQuote> parse(String text) {
            return MuSigPriceText.parse(text, marketSelection.getMarket());
        }

        // Other than a price of the offer, a trigger price has no limit which would catch 60 instead of 60,000, and as the
        // trigger price of a selling offer 60 is never met, so it would protect nothing.
        private Optional<MuSigPriceText.Refusal> findTextRefusal() {
            return MuSigPriceText.findRefusal(model.text.get(), marketSelection.getMarket());
        }
    }

    private static class Model implements bisq.desktop.common.view.Model {
        private final StringProperty description = new SimpleStringProperty();
        private final StringProperty info = new SimpleStringProperty();
        private final StringProperty explanation = new SimpleStringProperty();
        private final StringProperty text = new SimpleStringProperty("");
        private final StringProperty error = new SimpleStringProperty();
        private boolean focused;
        // Next refused the text, which is not edited since then
        private boolean rejected;
        // Of the draft at the last edit
        private int clearCount;

        private void reset() {
            text.set("");
            error.set(null);
            focused = false;
            rejected = false;
        }
    }

    private static class View extends bisq.desktop.common.view.View<HBox, Model, Controller> {
        private static final double HEIGHT = 56;
        // Four lines. Larger than the row, as there is a free space above and below it.
        private static final double INFO_HEIGHT = 68;
        private static final double INPUT_WIDTH = 170;

        private final MaterialTextField input;
        private final Label info = new Label();
        private final Label warningIcon = new Label();
        private final BisqTooltip tooltip = new BisqTooltip();
        private final SettableErrorValidator validator = new SettableErrorValidator("");
        private Subscription explanationPin, focusedPin, errorPin;

        private View(Model model, Controller controller) {
            super(new HBox(10), model, controller);
            root.getStyleClass().add("mu-sig-trigger-price");

            warningIcon.getStyleClass().add("bisq-text-yellow");
            Icons.getIconForLabel(AwesomeIcon.WARNING_SIGN, warningIcon, "1em");

            input = new MaterialTextField();
            input.setPromptText(Res.get("muSig.offer.create.price.triggerPrice.prompt"));
            input.getTextInputControl().setTextFormatter(MuSigPriceText.createTextFormatter());
            input.setValidator(validator);
            input.setMinWidth(INPUT_WIDTH);
            input.setMaxWidth(INPUT_WIDTH);
            // The line which the input adds for an error would move it, and the error is in the info
            input.setMinHeight(HEIGHT);
            input.setMaxHeight(HEIGHT);

            input.getIconButton().setAlignment(Pos.CENTER_RIGHT);
            input.getIconButton().setFocusTraversable(false);
            input.showIcon();

            // The info and the error next to the input, as the step has no room for a line below it
            info.setWrapText(true);
            info.setMinHeight(INFO_HEIGHT);
            info.setMaxHeight(INFO_HEIGHT);
            HBox.setHgrow(info, Priority.ALWAYS);
            // A translation can be longer than the four lines
            info.setTooltip(tooltip);
            root.getChildren().addAll(input, info);
            root.setAlignment(Pos.CENTER_LEFT);
            root.setMinHeight(HEIGHT);
            root.setMaxHeight(HEIGHT);
        }

        @Override
        protected void onViewAttached() {
            input.descriptionProperty().bind(model.description);
            input.textProperty().bindBidirectional(model.text);
            info.textProperty().bind(Bindings.createStringBinding(() ->
                    model.error.get() == null ? model.info.get() : model.error.get(), model.info, model.error));
            tooltip.textProperty().bind(Bindings.concat(info.textProperty(), "\n\n", model.explanation));
            explanationPin = EasyBind.subscribe(model.explanation, input::setIconTooltip);
            input.getTextInputControl().accessibleTextProperty().bind(model.description);
            input.getTextInputControl().accessibleHelpProperty().bind(tooltip.textProperty());
            // Another window takes the focus of this one while the maker still edits the text
            focusedPin = EasyBind.subscribe(input.textInputFocusedProperty(), focused ->
                    controller.onFocused(focused || isFocusOwner(input.getTextInputControl())));
            errorPin = EasyBind.subscribe(model.error, error -> {
                validator.setIsInvalid(error != null);
                input.validate();
                info.getStyleClass().removeAll("material-text-field-help", "material-text-field-error");
                info.getStyleClass().add(error == null ? "material-text-field-help" : "material-text-field-error");
                info.setGraphic(error == null ? null : warningIcon);
            });
        }

        private static boolean isFocusOwner(Node node) {
            return node.getScene() != null && node.getScene().getFocusOwner() == node;
        }

        @Override
        protected void onViewDetached() {
            input.getTextInputControl().accessibleTextProperty().unbind();
            input.getTextInputControl().accessibleHelpProperty().unbind();
            input.descriptionProperty().unbind();
            input.textProperty().unbindBidirectional(model.text);
            info.textProperty().unbind();
            tooltip.textProperty().unbind();
            explanationPin.unsubscribe();
            focusedPin.unsubscribe();
            errorPin.unsubscribe();
            input.resetValidation();
        }
    }
}
