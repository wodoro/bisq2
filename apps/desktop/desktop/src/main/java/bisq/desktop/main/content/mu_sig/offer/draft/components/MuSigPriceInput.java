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

package bisq.desktop.main.content.mu_sig.offer.draft.components;

import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.validator.ValidatorBase;
import bisq.i18n.Res;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.offer.mu_sig.use_case.DraftOfferUseCase;
import bisq.presentation.formatters.PriceFormatter;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

@Slf4j
public class MuSigPriceInput {
    private final Controller controller;

    public MuSigPriceInput(DraftOfferUseCase draftOfferService) {
        controller = new Controller(draftOfferService);
    }

    public ReadOnlyStringProperty getPriceString() {
        return controller.model.priceString;
    }

    public ReadOnlyStringProperty descriptionProperty() {
        return controller.model.description;
    }

    public void setDescription(String description) {
        controller.model.description.set(description);
    }

    public void setQuote(PriceQuote priceQuote) {
        // Display only: the component projects domain state, it never writes it.
        controller.renderQuote(priceQuote);
    }

    public void setPercentage(String percentage) {
        controller.setPercentage(percentage);
    }

    public TextInputControl getTextInputControl() {
        return controller.view.textInput.getTextInputControl();
    }

    public Pane getRoot() {
        return controller.view.getRoot();
    }

    public void reset() {
        controller.model.reset();
    }

    public void activate(boolean shouldRequestFocus) {
        // Activation starts from the authoritative domain state: an aborted invalid edit from a
        // previous activation must not survive, and the quote observer does not re-fire when the
        // stored quote is unchanged.
        controller.renderAuthoritativeQuote();
        controller.model.limitNotice.set(null);
        controller.view.textInput.setEditable(true);
        if (shouldRequestFocus) {
            controller.view.textInput.requestFocusWithCursor();
        }
    }

    public void deactivate() {
        controller.view.textInput.deselect();
        controller.view.textInput.setEditable(false);
        controller.resetValidation();
        controller.model.limitNotice.set(null);
    }

    // Null for a price which is used
    public ReadOnlyStringProperty errorMessageProperty() {
        return controller.model.errorMessage;
    }

    // Information only: the price limits changed the typed price. Null otherwise
    public ReadOnlyStringProperty limitNoticeProperty() {
        return controller.model.limitNotice;
    }

    private static class Controller implements bisq.desktop.common.view.Controller {
        private final Model model;
        @Getter
        private final View view;
        private final DraftOfferUseCase draftOfferUseCase;
        private final Optional<PriceSelection> priceUseCase;
        private final Set<Subscription> subscriptions = new HashSet<>();
        private boolean applyingDomainValue;
        private final Set<Pin> pins = new HashSet<>();

        private Controller(DraftOfferUseCase draftOfferUseCase) {
            this.draftOfferUseCase = draftOfferUseCase;
            if (draftOfferUseCase instanceof CreateOfferUseCase useCase) {
                priceUseCase = Optional.of(useCase.getPriceSelection());
            } else {
                priceUseCase = Optional.empty();
            }
            model = new Model();
            view = new View(model, this, new ValidatorBase("") {
                @Override
                protected void eval() {
                    Optional<String> reason = findReason(((TextInputControl) getSrcControl()).getText());
                    setMessage(reason.orElse(""));
                    hasErrors.set(reason.isPresent());
                }
            });
        }

        private void renderQuote(PriceQuote priceQuote) {
            if (model.isFocused) {
                return;
            }
            // Guarded so the priceString subscription cannot mistake this projection for input.
            applyingDomainValue = true;
            try {
                model.priceString.set(priceQuote == null ? "" : MuSigPriceText.format(priceQuote));
            } finally {
                applyingDomainValue = false;
            }
            resetValidation();
        }

        // The price of the draft and an inactive field are not invalid and must not block navigation
        private void resetValidation() {
            model.doResetValidation.set(true);
            model.doResetValidation.set(false);
            model.errorMessage.set(null);
        }

        public void setPercentage(String percentage) {
            model.percentagePriceString.set(percentage);
        }

        private void updateDescription() {
            Market market = draftOfferUseCase.getMarket();
            if (market != null && model.description.get() == null) {
                model.description.set(Res.get("component.priceInput.description", market.getMarketCodes()));
                model.textInputCurrencyCodes.set(market.getMarketCodes());
            }
        }

        @Override
        public void onActivate() {
            model.reset();
            updateDescription();
            model.errorMessage.set(null);

            subscriptions.add(EasyBind.subscribe(model.priceString, this::onPriceInput));

            // Domain quote updates can originate on the market data thread; marshal and re-read
            // the current value so a queued callback never renders a stale captured quote.
            priceUseCase.map(useCase ->
                            useCase.priceQuoteObservable().addObserver(quote ->
                                    UIThread.run(() -> renderQuote(useCase.getPriceQuote()))))
                    .ifPresent(pins::add);
        }

        @Override
        public void onDeactivate() {
            subscriptions.forEach(Subscription::unsubscribe);
            subscriptions.clear();
            pins.forEach(Pin::unbind);
            pins.clear();
            model.description.set(null);
        }

        private void onPriceInput(String price) {
            // Origin separation: only a genuine user commit reaches the domain. Programmatic
            // projections run under the guard and must not be converted back into input.
            if (applyingDomainValue || model.isFocused || price == null) {
                return;
            }
            model.limitNotice.set(null);

            // A cleared field is an aborted edit, as of the percentage, and must not keep the error of an earlier text
            if (price.isEmpty()) {
                renderAuthoritativeQuote();
                return;
            }
            // The field keeps the text. The price limits would change 66 to the lowest price which they allow.
            Optional<String> warning = findWarning(price);
            if (warning.isPresent()) {
                model.errorMessage.set(warning.get());
                return;
            }

            Optional<PriceQuote> limit;
            try {
                Optional<PriceQuote> typedQuote = parse(price);
                limit = typedQuote.flatMap(priceQuote ->
                        priceUseCase.flatMap(priceSelection -> priceSelection.onSetFixedPriceQuote(priceQuote)));
            } catch (RuntimeException e) {
                log.warn("The price is not used", e);
                model.errorMessage.set(Res.get("muSig.offer.create.price.warn.invalidPrice.numberFormatException"));
                return;
            }
            // Re-render the authoritative domain value: a clamped or ignored input can leave the
            // stored quote unchanged, in which case no observable event repaints the field.
            renderAuthoritativeQuote();
            // The field next to the notice shows the market codes, so the limit goes without them
            model.limitNotice.set(limit
                    .map(applied -> Res.get("muSig.offer.create.price.limited", PriceFormatter.format(applied)))
                    .orElse(null));
        }

        // Why the text is not used, at the field
        private Optional<String> findReason(String price) {
            return findRefusal(price)
                    .map(refusal -> MuSigPriceText.formatRefusal(refusal, draftOfferUseCase.getMarket()))
                    .or(() -> isNotPositive(price)
                            ? Optional.of(Res.get("muSig.offer.create.price.notPositive"))
                            : Optional.empty());
        }

        // Why the text is not used, for the popup
        private Optional<String> findWarning(String price) {
            return findRefusal(price)
                    .map(refusal -> switch (refusal) {
                        case AMBIGUOUS -> Res.get("muSig.offer.create.price.ambiguous.warning");
                        case NO_NUMBER -> Res.get("muSig.offer.create.price.noNumber.warning",
                                MuSigPriceText.getExample(draftOfferUseCase.getMarket()));
                        case TOO_LONG -> Res.get("muSig.offer.create.price.tooLong.warning");
                    })
                    .or(() -> isNotPositive(price)
                            ? Optional.of(Res.get("muSig.offer.create.price.notPositive.warning"))
                            : Optional.empty());
        }

        private Optional<MuSigPriceText.Refusal> findRefusal(String price) {
            return MuSigPriceText.findRefusal(price, draftOfferUseCase.getMarket());
        }

        private boolean isNotPositive(String price) {
            return parse(price).filter(priceQuote -> priceQuote.getValue() <= 0).isPresent();
        }

        private Optional<PriceQuote> parse(String price) {
            return MuSigPriceText.parse(price, draftOfferUseCase.getMarket());
        }

        private void renderAuthoritativeQuote() {
            priceUseCase.ifPresent(priceSelection -> renderQuote(priceSelection.getPriceQuote()));
        }

        private void onFocusedChanged(boolean isFocused) {
            model.isFocused = isFocused;
            if (!isFocused) {
                onPriceInput(model.priceString.get());
            }
        }

    }

    private static class Model implements bisq.desktop.common.view.Model {
        private final StringProperty priceString = new SimpleStringProperty();

        private boolean isFocused;
        private final StringProperty description = new SimpleStringProperty();
        private final StringProperty textInputCurrencyCodes = new SimpleStringProperty();
        private final StringProperty percentagePriceString = new SimpleStringProperty();
        private final StringProperty errorMessage = new SimpleStringProperty();
        private final StringProperty limitNotice = new SimpleStringProperty();
        private final BooleanProperty doResetValidation = new SimpleBooleanProperty();

        private Model() {
        }

        public void reset() {
            priceString.set(null);
            isFocused = false;
            description.set(null);
            textInputCurrencyCodes.set(null);
            percentagePriceString.set(null);
        }
    }

    public static class View extends bisq.desktop.common.view.View<Pane, Model, Controller> {
        private final static int WIDTH = 250;
        // The text is refused with its reason, not filtered
        private static final String ANY_TEXT_REGEX = "(?s).*";

        private final MuSigPriceInputBox textInput;
        private Subscription focusedPin, doResetValidationPin;

        private View(Model model, Controller controller, ValidatorBase... validators) {
            super(new VBox(), model, controller);

            textInput = new MuSigPriceInputBox(model.description.get(), Res.get("component.priceInput.prompt"),
                    ANY_TEXT_REGEX, MuSigPriceText.MAX_LENGTH + 1);
            textInput.getTextInputControl().setTextFormatter(MuSigPriceText.createTextFormatter());
            textInput.setPrefWidth(WIDTH);
            textInput.setValidators(validators);
            textInput.conversionPriceSymbolTextProperty().set("%");

            root.getChildren().add(textInput);
        }

        @Override
        protected void onViewAttached() {
            textInput.descriptionProperty().bind(model.description);
            textInput.textInputSymbolTextProperty().bind(model.textInputCurrencyCodes);
            textInput.conversionPriceTextProperty().bind(model.percentagePriceString);
            textInput.textProperty().bindBidirectional(model.priceString);
            textInput.initialize();
            focusedPin = EasyBind.subscribe(textInput.textInputFocusedProperty(), controller::onFocusedChanged);
            doResetValidationPin = EasyBind.subscribe(model.doResetValidation, doResetValidation -> {
                if (doResetValidation != null && doResetValidation) {
                    textInput.resetValidation();
                }
            });
        }

        @Override
        protected void onViewDetached() {
            textInput.descriptionProperty().unbind();
            textInput.textInputSymbolTextProperty().unbind();
            textInput.conversionPriceTextProperty().unbind();
            textInput.textProperty().unbindBidirectional(model.priceString);
            textInput.resetValidation();
            textInput.dispose();
            focusedPin.unsubscribe();
            doResetValidationPin.unsubscribe();
        }
    }
}
