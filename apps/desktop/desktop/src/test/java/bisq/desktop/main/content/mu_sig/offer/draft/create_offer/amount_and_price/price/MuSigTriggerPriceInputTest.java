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

import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.locale.LocaleRepository;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.bisq_easy.trade_wizard.TradeWizardView;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceController;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceModel;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceView;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.TriggerPriceSelection;
import bisq.offer.mu_sig.use_case.dependencies.CreateOfferDraftCookieStore;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Rule 19 of docs/specifications/offer/mu-sig/trigger-price.md. The draft sells Bitcoin at a market price of 65,000 USD.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTriggerPriceInputTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Optional<PriceQuote> TRIGGER = Optional.of(PriceQuote.fromFiatPrice(60_000, "USD"));

    private final Map<Market, PriceQuote> quotes = new HashMap<>();
    private final ObservableHashMap<Market, MarketPrice> priceMap = new ObservableHashMap<>();
    private final Object draftLock = new Object();
    private final MarketPriceService marketPriceService = mock(MarketPriceService.class);
    private final CreateOfferDraftCookieStore cookieStore = mock(CreateOfferDraftCookieStore.class);
    private final MarketSelection marketSelection = new MarketSelection(draftLock);
    private final DirectionSelection directionSelection = new DirectionSelection(cookieStore, draftLock);
    private final PriceSelection priceSelection = new PriceSelection(marketPriceService, marketSelection, cookieStore, draftLock);
    private final TriggerPriceSelection selection = new TriggerPriceSelection(marketPriceService, marketSelection,
            directionSelection, priceSelection, draftLock);
    private MuSigCreateOfferPriceController controller;
    private MuSigCreateOfferPriceView view;
    private TextInputControl input;
    private Stage stage;
    private Locale previousLocale;

    @BeforeEach
    void setUp() {
        // The formatters read the separators and digits from LocaleRepository, which an earlier test of the JVM may
        // have changed
        previousLocale = LocaleRepository.getDefaultLocale();
        LocaleRepository.setDefaultLocale(Locale.US);
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        quotes.put(BTC_USD, PriceQuote.fromFiatPrice(65_000, "USD"));
        quotes.put(XMR_BTC, PriceQuote.fromAltCoinPrice(0.003, "XMR"));
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(priceMap);
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.findMarketPrice(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))).map(this::marketPrice));
        marketSelection.onSetMarket(BTC_USD);
        directionSelection.onSetDisplayDirection(Direction.SELL);
        priceSelection.initialize();
        selection.initialize();

        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class);
        when(createOfferUseCase.getMarket()).thenReturn(BTC_USD);
        when(createOfferUseCase.getMarketSelection()).thenReturn(marketSelection);
        when(createOfferUseCase.getDirectionSelection()).thenReturn(directionSelection);
        when(createOfferUseCase.getPriceSelection()).thenReturn(priceSelection);
        when(createOfferUseCase.getTriggerPriceSelection()).thenReturn(selection);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            StackPane owner = new StackPane();
            controller = new MuSigCreateOfferPriceController(serviceProvider, createOfferUseCase, owner, visible -> {
            });
            view = controller.getView();
            input = view.triggerPriceInput();
            stage = new Stage();
            stage.setScene(new Scene(owner, 600, 600));
            stage.show();
            Overlay.primaryStageOwner = owner;
        });
    }

    // Detaching the view stops its price spec timer
    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            detach();
            List.copyOf(Window.getWindows()).forEach(Window::hide);
        });
        WaitForAsyncUtils.waitForFxEvents();
        LocaleRepository.setDefaultLocale(previousLocale);
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void anEmptyFieldMeansNoTriggerPrice() {
        onFx(() -> {
            attach();

            assertThat(input.getText()).isEmpty();
            assertThat(isErrorShown()).isFalse();
            assertThat(controller.validate(true)).isTrue();
        });
        assertThat(selection.getTriggerPrice()).isEmpty();
    }

    @Test
    void theFieldNamesTheQuoteUnitAndTheSideOfThePrice() {
        onFx(() -> {
            attach();

            assertThat(inputField().getDescription()).isEqualTo("Trigger price in USD");
            assertThat(inputField().getPromptText()).isEqualTo("Optional");
            assertThat(infoText()).isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.below", "65000.00"));
        });
    }

    // The draft shows buying XMR; its offer sells Bitcoin, and a rising price of XMR in BTC means that Bitcoin is cheap
    @Test
    void theSideIsTheOneOfTheOfferAndNotOfTheShownDirection() {
        marketSelection.onSetMarket(XMR_BTC);
        directionSelection.onSetDisplayDirection(Direction.BUY);
        onFx(() -> {
            attach();

            assertThat(inputField().getDescription()).isEqualTo("Trigger price in BTC");
            assertThat(infoText())
                    .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.above", "0.00300000"));
            input.setText("0.0029");
            assertThat(controller.validate(false)).isTrue();
            input.setText("0.0031");
            assertThat(controller.validate(true)).isTrue();
            assertThat(input.getText()).isEqualTo("0.00310000");
        });
        assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromAltCoinPrice(0.0031, "XMR"));
    }

    @Test
    void aValidPriceIsKeptInTheDraftAndDoesNotBlockNext() {
        onFx(() -> {
            attach();
            input.setText("60000");

            assertThat(controller.validate(true)).isTrue();

            assertThat(input.getText()).isEqualTo("60000.00");
            assertThat(isErrorShown()).isFalse();
        });
        assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
    }

    // The shown price is the kept price
    @Test
    void aPriceIsShownAsItWasUnderstood() {
        onFx(() -> {
            attach();
            input.setText("60000.129");
            controller.validate(true);
            assertThat(input.getText()).isEqualTo("60000.13");
            assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromPrice(600_001_300L, BTC_USD));

            input.setText("60000,1");
            controller.validate(true);
            assertThat(input.getText()).isEqualTo("60000.10");
            assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromPrice(600_001_000L, BTC_USD));
        });
    }

    // The parser would take 60,000 as 60. For a selling offer that is a valid price which is never met, so the offer
    // would be published without the protection which the maker set.
    @Test
    void aThousandsSeparatorIsNotTakenAsADecimalSeparator() {
        onFx(() -> {
            attach();
            for (String text : List.of("60,000", "60.000", "600,000", "6.500", "60,00000", "6,50000", "1.000000",
                    "0060,000")) {
                input.setText(text);
                int windows = Window.getWindows().size();

                assertThat(controller.validate(true)).as(text).isFalse();

                assertThat(Window.getWindows()).as(text).hasSize(windows + 1);
                assertThat(input.getText()).as(text).isEqualTo(text);
                assertThat(infoText()).as(text).isEqualTo(Res.get("muSig.offer.create.price.ambiguous"));
                assertThat(isErrorShown()).as(text).isTrue();
                assertThat(selection.getTriggerPrice()).as(text).isEmpty();
                // It does not stop the maker from going back
                assertThat(controller.validate(false)).as(text).isTrue();
            }
            input.setText("60000");
            assertThat(controller.validate(true)).isTrue();
            assertThat(isErrorShown()).isFalse();
        });
        assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
    }

    // A price in Bitcoin has no thousands, and it needs its decimals
    @Test
    void aPriceInBitcoinCanHaveThreeAndMoreDecimals() {
        marketSelection.onSetMarket(XMR_BTC);
        directionSelection.onSetDisplayDirection(Direction.BUY);
        onFx(() -> {
            attach();
            for (String text : List.of("0.004", "0,004", "1.234")) {
                input.setText(text);
                assertThat(controller.validate(true)).as(text).isTrue();
            }
        });
        assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromAltCoinPrice(1.234, "XMR"));
    }

    @Test
    void aPriceWhichIsMetShowsAnErrorAndBlocksNextButNotBack() {
        onFx(() -> {
            attach();
            input.setText("66000");

            int windows = Window.getWindows().size();
            assertThat(controller.validate(false)).isTrue();
            assertThat(Window.getWindows()).hasSize(windows);
            assertThat(controller.validate(true)).isFalse();

            assertThat(Window.getWindows()).hasSize(windows + 1);
            // The input is valid and the market price refuses it, as at the publish
            assertThat(isLabelShown(Res.get("popup.headline.warning"))).isTrue();
            assertThat(isLabelShown(Res.get("muSig.offer.create.price.triggerPrice.alreadyMet.warning.below",
                    "65000.00 BTC/USD"))).isTrue();
            assertThat(infoText())
                    .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.alreadyMet.below", "65000.00"));
            assertThat(isErrorShown()).isTrue();
        });
    }

    @Test
    void aPriceWhichIsNotPositiveOrNoNumberShowsAnErrorAndBlocksNext() {
        onFx(() -> {
            attach();
            Map<String, String> invalidPrices = Map.of("0", "triggerPrice.invalid", "0.001", "triggerPrice.invalid",
                    ".", "noNumber", "6666666666666666", "tooLong");
            invalidPrices.forEach((text, reason) -> {
                String key = "muSig.offer.create.price." + reason;
                String warningKey = "muSig.offer.create.price." + switch (reason) {
                    case "noNumber" -> "triggerPrice.malformed.warning";
                    case "tooLong" -> "triggerPrice.tooLong.warning";
                    default -> reason + ".warning";
                };
                input.setText(text);

                assertThat(controller.validate(true)).as(text).isFalse();

                assertThat(infoText()).as(text).isEqualTo(Res.get(key, example()));
                assertThat(isErrorShown()).as(text).isTrue();
                assertThat(isLabelShown(Res.get(warningKey, example()))).as(text).isTrue();
                assertThat(isLabelShown(Res.get("popup.headline.invalid"))).as(text).isTrue();
                Window.getWindows().getLast().hide();
            });
            input.setText("");
            assertThat(controller.validate(true)).isTrue();
            assertThat(isErrorShown()).isFalse();
        });
    }

    // Without the dropped characters 60k would read as 60 and 6e4 as 64, and digits of another script as an empty field
    @Test
    void aTypedTextWhichIsNoPlainNumberIsRefusedWithItsReason() {
        onFx(() -> {
            attach();
            for (String text : List.of("60k", "6e4", "1/2", "-60000", "$60000", "60000\u00b750", "60000\u066b50",
                    "6\u0660", "\u0666\u0660", "\uff16\uff10")) {
                input.clear();
                type(text);
                assertTextIsRefused(text, "muSig.offer.create.price.noNumber");
            }
            for (String text : List.of("60 000", "60'000", "60,000.00")) {
                input.clear();
                type(text);
                assertTextIsRefused(text, "muSig.offer.create.price.ambiguous");
            }
        });
    }

    // An ignored text would leave an empty field, which means no trigger price. So the offer would be published without
    // the protection which the maker set.
    @Test
    void aPastedTextWhichIsNoPlainNumberIsRefusedWithItsReason() {
        onFx(() -> {
            attach();
            for (String text : List.of("60,000.00", "60 000", "60\u00a0000", "60'000", "60\u2019000", "60000 ,", "1.2.3")) {
                assertPastedTextIsRefused(text, "muSig.offer.create.price.ambiguous");
            }
            for (String text : List.of("$60,000", "60000 USD", "abc", "-1", "1e9", "NaN", "0x1p3", "  ", "..")) {
                assertPastedTextIsRefused(text, "muSig.offer.create.price.noNumber");
            }
            for (String text : List.of("6666666666666666", "123456789012345678901", "6".repeat(50))) {
                assertPastedTextIsRefused(text, "muSig.offer.create.price.tooLong");
            }
        });
    }

    // Only a price in a market with Bitcoin as the base currency can have thousands
    @Test
    void aPastedTextWithTwoSeparatorsIsNoPriceInBitcoin() {
        marketSelection.onSetMarket(XMR_BTC);
        onFx(() -> {
            attach();
            assertPastedTextIsRefused("0.003.1", "muSig.offer.create.price.noNumber");
        });
    }

    @Test
    void aPastedTextCanBeCorrected() {
        onFx(() -> {
            attach();
            input.replaceSelection("$60000.00 USD");
            assertThat(controller.validate(true)).isFalse();

            input.deleteText(9, 13);
            input.deleteText(0, 1);
            assertThat(input.getText()).isEqualTo("60000.00");
            assertThat(isErrorShown()).isFalse();
            assertThat(controller.validate(true)).isTrue();
        });
        assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
    }

    @Test
    void theSpaceAroundAPastedPriceIsNoPartOfIt() {
        onFx(() -> {
            attach();
            input.replaceSelection(" 60000 ");

            assertThat(controller.validate(true)).isTrue();
            assertThat(input.getText()).isEqualTo("60000.00");
        });
        assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
    }

    // Without its last characters it would read as another price, and an ignored paste would leave the field empty
    @Test
    void aTextWhichIsLongerThanAPriceIsRefusedWithItsReason() {
        onFx(() -> {
            attach();
            input.replaceSelection("6".repeat(500));
            assertTextIsRefused("6".repeat(51), "muSig.offer.create.price.tooLong");

            input.setText("0".repeat(45) + "60000");
            input.deselect();
            input.insertText(50, "0");
            assertTextIsRefused("0".repeat(45) + "600000", "muSig.offer.create.price.tooLong");

            input.insertText(51, "0");
            assertTextIsRefused("0".repeat(45) + "600000", "muSig.offer.create.price.tooLong");

            input.deleteText(0, 45);
            input.deleteText(5, 6);
            assertThat(input.getText()).isEqualTo("60000");
            assertThat(controller.validate(true)).isTrue();
        });
    }

    // The text control drops a line break, which would join the digits of two lines
    @Test
    void aPastedLineBreakIsNoPartOfAPrice() {
        onFx(() -> {
            attach();
            input.replaceSelection("60\n000");
            assertTextIsRefused("60 000", "muSig.offer.create.price.ambiguous");

            input.selectAll();
            input.replaceSelection("60000\r\n");
            assertThat(controller.validate(true)).isTrue();
            assertThat(input.getText()).isEqualTo("60000.00");
        });
        assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
    }

    // Such a price does not fit the number of a price. The draft is met above, so no price this high is met.
    @Test
    void aPriceWhichIsTooLargeIsNotKept() {
        marketSelection.onSetMarket(XMR_BTC);
        directionSelection.onSetDisplayDirection(Direction.BUY);
        onFx(() -> {
            attach();
            input.setText("99999999999999");

            assertThat(controller.validate(true)).isFalse();

            assertThat(infoText()).isEqualTo(Res.get("muSig.offer.create.price.tooLong"));
            assertThat(input.getText()).isEqualTo("99999999999999");
        });
        assertThat(selection.getTriggerPrice()).isEmpty();
    }

    // The text has the precision of the prices of the market, the draft can have more
    @Test
    void openingTheStepDoesNotChangeThePriceOfTheDraft() {
        PriceQuote precisePrice = PriceQuote.fromPrice(600_001_234L, BTC_USD);
        selection.onSetTriggerPrice(Optional.of(precisePrice));

        onFx(() -> {
            attach();
            assertThat(input.getText()).isEqualTo("60000.12");
        });

        assertThat(selection.getTriggerPrice()).contains(precisePrice);
    }

    // The field takes the text which it shows for each price which fits the number of a price
    @Test
    void theLongestPriceIsShownAsItIsKept() {
        directionSelection.onSetDisplayDirection(Direction.BUY);
        onFx(() -> {
            attach();
            input.setText("900000000000000");

            assertThat(controller.validate(true)).isTrue();

            assertThat(input.getText()).isEqualTo("900000000000000.00");
        });
        assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromPrice(9_000_000_000_000_000_000L, BTC_USD));
    }

    @Test
    void aDecimalCommaIsShownAndUnderstoodInALocaleWhichUsesIt() {
        LocaleRepository.setDefaultLocale(Locale.GERMANY);
        onFx(() -> {
            attach();
            input.setText("60000,129");

            assertThat(controller.validate(true)).isTrue();
            assertThat(input.getText()).isEqualTo("60000,13");
            detach();

            attach();
            assertThat(input.getText()).isEqualTo("60000,13");
            assertThat(controller.validate(true)).isTrue();
        });
        assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromPrice(600_001_300L, BTC_USD));
    }

    // The field and the parser take ASCII digits with a point or a comma only
    @Test
    void aLocaleWithOtherDigitsShowsThePriceWithTheDigitsOfTheField() {
        for (String tag : List.of("bn", "fa-IR", "ar-EG", "mr-IN", "ne-NP")) {
            LocaleRepository.setDefaultLocale(Locale.forLanguageTag(tag));
            onFx(() -> {
                attach();
                input.setText("60000");

                assertThat(controller.validate(true)).as(tag).isTrue();
                assertThat(input.getText()).as(tag).isEqualTo("60000.00");
                assertThat(isErrorShown()).as(tag).isFalse();
                detach();

                attach();
                assertThat(input.getText()).as(tag).isEqualTo("60000.00");
                assertThat(controller.validate(true)).as(tag).isTrue();
                detach();
            });
            assertThat(selection.getTriggerPrice()).as(tag).isEqualTo(TRIGGER);
        }
    }

    @Test
    void aFixedPriceHidesTheFieldAndTheRelativePriceShowsItsValueAgain() {
        onFx(() -> {
            attach();
            input.setText("60000");
            assertThat(inputField().getParent().isVisible()).isTrue();

            controller.useFixedPrice();
            assertThat(inputField().getParent().isVisible()).isFalse();
            assertThat(inputField().getParent().isManaged()).isFalse();
            assertThat(selection.getTriggerPrice()).isEmpty();
            assertThat(controller.validate(true)).isTrue();
            assertThat(selection.getTriggerPrice()).isEmpty();

            controller.usePercentagePrice();
            assertThat(inputField().getParent().isVisible()).isTrue();
            assertThat(input.getText()).isEqualTo("60000.00");
            assertThat(selection.getTriggerPrice()).isEqualTo(TRIGGER);
        });
    }

    // A refused price must not stop the maker from creating a fixed price offer, and must not go away without a message
    @Test
    void aFixedPriceHidesARefusedTextAndTheRelativePriceShowsItAgain() {
        for (String text : List.of(".", "60,000", "66000")) {
            onFx(() -> {
                attach();
                input.setText(text);
                assertThat(controller.validate(true)).as(text).isFalse();
                String shownText = input.getText();

                controller.useFixedPrice();
                assertThat(controller.validate(true)).as(text).isTrue();
                assertThat(isErrorShown()).as(text).isFalse();
                detach();

                attach();
                assertThat(controller.validate(true)).as(text).isTrue();
                controller.usePercentagePrice();
                assertThat(input.getText()).as(text).isEqualTo(shownText);
                assertThat(isErrorShown()).as(text).isTrue();
                assertThat(controller.validate(true)).as(text).isFalse();
                detach();
            });
        }
    }

    // An empty field is valid, so a refused text which went away with Back would leave an offer without a trigger price
    @Test
    void aMalformedTextIsShownAgainAfterBack() {
        for (String text : List.of("60,000", "60k")) {
            onFx(() -> {
                attach();
                input.setText(text);
                assertThat(controller.validate(false)).as(text).isTrue();
                detach();

                attach();
                assertThat(input.getText()).as(text).isEqualTo(text);
                assertThat(isErrorShown()).as(text).isTrue();
                assertThat(controller.validate(true)).as(text).isFalse();
                detach();

                directionSelection.onSetDisplayDirection(Direction.BUY);
                attach();
                assertThat(input.getText()).as(text).isEmpty();
                assertThat(controller.validate(true)).as(text).isTrue();
                detach();
                directionSelection.onSetDisplayDirection(Direction.SELL);

                // Another market with the same side
                attach();
                input.setText(text);
                detach();
                boolean isMetBelow = selection.isMetBelow();
                marketSelection.onSetMarket(XMR_BTC);
                assertThat(selection.isMetBelow()).isEqualTo(isMetBelow);
                attach();
                assertThat(input.getText()).as(text).isEmpty();
                detach();
                marketSelection.onSetMarket(BTC_USD);

                attach();
                input.setText(text);
                detach();
                controller.reset();
                attach();
                assertThat(input.getText()).as(text).isEmpty();
                detach();
            });
        }
    }

    // As a price
    @Test
    void aMalformedTextDoesNotComeBackWithItsMarketOrDirection() {
        Map<String, Runnable> changesAndBack = Map.of(
                "direction", () -> {
                    directionSelection.onSetDisplayDirection(Direction.BUY);
                    directionSelection.onSetDisplayDirection(Direction.SELL);
                },
                "market", () -> {
                    marketSelection.onSetMarket(XMR_BTC);
                    marketSelection.onSetMarket(BTC_USD);
                });
        SoftAssertions softly = new SoftAssertions();
        changesAndBack.forEach((change, changeAndBack) -> {
            for (String text : List.of("60,000", "60k")) {
                onFx(() -> {
                    attach();
                    input.setText(text);
                    detach();

                    changeAndBack.run();

                    attach();
                    softly.assertThat(input.getText()).as(change + " " + text).isEmpty();
                    softly.assertThat(isErrorShown()).as(change + " " + text).isFalse();
                    softly.assertThat(controller.validate(true)).as(change + " " + text).isTrue();
                    input.clear();
                    detach();
                });
            }
        });
        softly.assertAll();
    }

    // Back and Next show the field as it was left; another direction clears it
    @Test
    void theFieldShowsTheDraftAgain() {
        onFx(() -> {
            attach();
            input.setText("60000");
            controller.validate(true);
            detach();

            attach();
            assertThat(input.getText()).isEqualTo("60000.00");
            detach();

            directionSelection.onSetDisplayDirection(Direction.BUY);
            attach();
            assertThat(input.getText()).isEmpty();
            assertThat(infoText())
                    .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.above", "65000.00"));
        });
    }

    @Test
    void theErrorFollowsTheMarketPrice() {
        onFx(() -> {
            attach();
            input.setText("60000");
            controller.validate(true);
            assertThat(isErrorShown()).isFalse();

            setMarketPrice(59_000);
            assertThat(infoText())
                    .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.alreadyMet.below", "59000.00"));
            assertThat(isErrorShown()).isTrue();

            setMarketPrice(61_000);
            assertThat(isErrorShown()).isFalse();
            assertThat(controller.validate(true)).isTrue();
        });
    }

    // The price of the offer is another one than the market price which decides
    @Test
    void theInfoNamesTheMarketPriceAndNotThePriceOfTheOffer() {
        onFx(() -> {
            attach();
            priceSelection.onSetPricePercentage(0.05);
            assertThat(infoText()).isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.below", "65000.00"));

            setMarketPrice(66_000);
            assertThat(infoText()).isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.below", "66000.00"));
        });
    }

    // Takes are refused then, which a maker without a trigger price does not have
    @Test
    void aMissingOrStaleMarketPriceIsNamedWithATriggerPriceOnly() {
        for (Optional<MarketPrice> marketPrice : List.of(Optional.<MarketPrice>empty(),
                Optional.of(new MarketPrice(quotes.get(BTC_USD), System.currentTimeMillis() - 10 * 60_000,
                        mock(MarketPriceProviderInfo.class))))) {
            onFx(() -> {
                doReturn(marketPrice).when(marketPriceService).findMarketPrice(any());
                attach();
                assertThat(infoText())
                        .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.infoWithoutMarketPrice.below"));
                assertThat(infoText()).contains("Private");

                input.setText("66000");
                assertThat(controller.validate(true)).isTrue();
                assertThat(infoText()).isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.noMarketPrice"));
                assertThat(infoText()).contains("Private");
                assertThat(isErrorShown()).isFalse();
                input.clear();
                detach();
            });
        }
    }

    @Test
    void theTooltipsExplainTheTriggerPriceAlsoWithAnError() {
        onFx(() -> {
            attach();
            String explanation = Res.get("muSig.offer.create.price.triggerPrice.explanation.below");
            assertThat(explanation).contains("private", "My offers", "activate it again yourself", "takes of the offer are refused");
            assertThat(inputField().getIconButton().getTooltip().getText()).isEqualTo(explanation);
            assertThat(inputField().getIconButton().isVisible()).isTrue();
            assertThat(inputField().getIconButton().isFocusTraversable()).isFalse();
            assertThat(view.triggerPriceInfo().getTooltip().getText()).isEqualTo(infoText() + "\n\n" + explanation);

            input.setText("66000");
            controller.validate(true);
            assertThat(isErrorShown()).isTrue();
            assertThat(view.triggerPriceInfo().getTooltip().getText()).isEqualTo(infoText() + "\n\n" + explanation);
        });
    }

    @Test
    void aScreenReaderGetsTheNameAndTheInfoOfTheField() {
        onFx(() -> {
            attach();
            assertThat(input.getAccessibleText()).isEqualTo("Trigger price in USD");
            assertThat(input.getAccessibleHelp()).contains(infoText())
                    .contains(Res.get("muSig.offer.create.price.triggerPrice.explanation.below"));

            input.setText("66000");
            controller.validate(true);
            assertThat(input.getAccessibleHelp())
                    .contains(Res.get("muSig.offer.create.price.triggerPrice.alreadyMet.below", "65000.00"));
            detach();
            assertThat(input.accessibleTextProperty().isBound()).isFalse();
            assertThat(input.accessibleHelpProperty().isBound()).isFalse();
        });
    }

    // The text of a popup can reach the log
    @Test
    void noTextHoldsTheTriggerPrice() {
        for (long trigger : List.of(60_123L, 67_123L)) {
            onFx(() -> {
                attach();
                input.setText(Long.toString(trigger));
                controller.validate(true);
                assertThat(infoText()).doesNotContain(Long.toString(trigger));
                assertThat(view.triggerPriceInfo().getTooltip().getText()).doesNotContain(Long.toString(trigger));
                assertThat(labelTextsOfPopups()).noneMatch(text -> text.contains(Long.toString(trigger)));
                detach();
            });
        }
    }

    // An update of the error reads the market price
    @Test
    void aDetachedFieldIsUnboundAndNoLongerObservesTheMarketPrice() {
        onFx(() -> {
            attach();
            input.setText("60000");
            controller.validate(true);
            assertThat(view.triggerPriceInfo().getTooltip().textProperty().isBound()).isTrue();
            detach();
            clearInvocations(marketPriceService);

            setMarketPrice(59_000);

            verify(marketPriceService, never()).findMarketPrice(any());
            assertThat(inputField().getParent().visibleProperty().isBound()).isFalse();
            assertThat(inputField().getParent().managedProperty().isBound()).isFalse();
            assertThat(inputField().descriptionProperty().isBound()).isFalse();
            assertThat(view.triggerPriceInfo().textProperty().isBound()).isFalse();
            assertThat(view.triggerPriceInfo().getTooltip().textProperty().isBound()).isFalse();
        });
    }

    // In the amount and price step at the size of the wizard content, above the wizard buttons
    @Test
    void theFieldAndItsTextsFitTheStep() {
        onFx(() -> {
            VBox amountColumn = new VBox();
            amountColumn.setPrefWidth(340);
            MuSigCreateOfferAmountAndPriceModel stepModel = new MuSigCreateOfferAmountAndPriceModel();
            stepModel.setHeadline("How much BTC do you want to buy? At which price?");
            MuSigCreateOfferAmountAndPriceView stepView = new MuSigCreateOfferAmountAndPriceView(stepModel,
                    mock(MuSigCreateOfferAmountAndPriceController.class),
                    amountColumn, new VBox(), view.getRoot(), new VBox());
            Stage step = ViewSnapshots.show(stepView.getRoot(), "bisq-content-bg",
                    OverlayModel.WIDTH, TradeWizardView.CONTENT_HEIGHT);
            try {
                // The longest price is the one of BTC/ARS. A translation has room for 40 percent more.
                setMarketPrice(130_000_000);
                List<String> infoTexts = new ArrayList<>();
                for (String text : List.of("", "130000001", "0", ".", "60,000", "6666666666666666")) {
                    input.setText(text);
                    controller.validate(true);
                    ViewSnapshots.layout(step.getScene());
                    ViewSnapshots.writeIfRequested(step.getScene(), "create-price-step-trigger-price-" + text);
                    assertFitsTheStep(infoText());
                    assertThat(view.triggerPriceInfo().getGraphic() != null).as(text).isEqualTo(isErrorShown());
                    assertContrast(view.triggerPriceInfo().getTextFill());
                    if (isErrorShown()) {
                        assertContrast(inputField().getDescriptionLabel().getTextFill());
                    }
                    infoTexts.add(infoText());
                }
                infoTexts.add(Res.get("muSig.offer.create.price.triggerPrice.noMarketPrice"));
                infoTexts.add(Res.get("muSig.offer.create.price.triggerPrice.infoWithoutMarketPrice.below"));
                infoTexts.add(Res.get("muSig.offer.create.price.triggerPrice.infoWithoutMarketPrice.above"));
                view.triggerPriceInfo().textProperty().unbind();
                for (String text : infoTexts) {
                    String words = text.replace("130000000.00", "");
                    view.triggerPriceInfo().setText(text + " " + words.substring(0, words.length() * 2 / 5));
                    ViewSnapshots.layout(step.getScene());
                    assertFitsTheStep(text);
                }
            } finally {
                ((StackPane) stepView.getRoot().getParent()).getChildren().clear();
                step.close();
            }
        });
    }

    @Test
    void theReasonsOfTheOtherPriceFieldsCanBeRead() {
        onFx(() -> {
            Stage step = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 400, 420);
            try {
                MaterialTextField percentageField = (MaterialTextField) view.percentageInput().getParent().getParent();
                view.percentageInput().setText("-");
                assertReasonCanBeRead(step, percentageField);

                controller.useFixedPrice();
                MaterialTextField fixedPriceField = (MaterialTextField) view.fixedPriceInput().getParent().getParent();
                for (String text : List.of("66k", "66,000", "6666666666666666", "0")) {
                    view.fixedPriceInput().setText(text);
                    assertReasonCanBeRead(step, fixedPriceField);
                }
            } finally {
                ((StackPane) view.getRoot().getParent()).getChildren().clear();
                step.close();
            }
        });
    }

    private void assertReasonCanBeRead(Stage step, MaterialTextField field) {
        assertThat(field.validate()).isFalse();
        ViewSnapshots.layout(step.getScene());
        assertThat(ViewSnapshots.isShownInFull(field.getErrorLabel())).as(field.getErrorLabel().getText()).isTrue();
        assertContrast(field.getErrorLabel().getTextFill());
        assertContrast(field.getDescriptionLabel().getTextFill());
    }

    // At least 4.5:1 on the background of the input, which is brighter than the one of the step
    private static void assertContrast(Paint text) {
        assertThat((luminance((Color) text) + 0.05) / (luminance(Color.web("#353535")) + 0.05)).isGreaterThan(4.5);
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(double value) {
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    // With a gap to the wizard buttons, which are right below the content, and without moving the input
    private void assertFitsTheStep(String text) {
        Label info = view.triggerPriceInfo();
        Node row = inputField().getParent();
        assertThat(ViewSnapshots.isShownInFull(info)).as(text).isTrue();
        assertThat(row.getLayoutBounds().getHeight()).as(text).isEqualTo(56);
        assertThat(inputField().localToScene(inputField().getLayoutBounds()).getMaxY()).as(text)
                .isLessThanOrEqualTo(TradeWizardView.CONTENT_HEIGHT - 10);
        // The space of its fourth line, which only a long translation needs, ends below the input
        assertThat(info.localToScene(info.getLayoutBounds()).getMaxY()).as(text)
                .isLessThanOrEqualTo(TradeWizardView.CONTENT_HEIGHT - 5);
    }

    // The unit of the price is at the end of the label, which has no tooltip
    @Test
    void theLabelShowsTheUnitOfThePriceInEveryMarket() {
        List<String> cutLabels = new ArrayList<>();
        onFx(() -> {
            Stage step = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 400, 420);
            Label label = inputField().getDescriptionLabel();
            label.textProperty().unbind();
            Stream.concat(MarketRepository.getAllFiatMarkets().stream(), MarketRepository.getAllCryptoAssetMarkets().stream())
                    .map(Market::getQuoteCurrencyCode)
                    .distinct()
                    .map(code -> Res.get("muSig.offer.create.price.triggerPrice.description", code))
                    // A translation has room for 20 percent more
                    .flatMap(text -> Stream.of(text, text + text.substring(0, text.length() / 5)))
                    .forEach(text -> {
                        label.setText(text);
                        ViewSnapshots.layout(step.getScene());
                        if (!ViewSnapshots.isShownInFull(label)) {
                            cutLabels.add(text);
                        }
                    });
            ((StackPane) view.getRoot().getParent()).getChildren().clear();
            step.close();
        });
        assertThat(cutLabels).isEmpty();
    }

    private void attach() {
        ((StackPane) stage.getScene().getRoot()).getChildren().setAll(view.getRoot());
        ViewSnapshots.layout(stage.getScene());
    }

    private void detach() {
        ((StackPane) stage.getScene().getRoot()).getChildren().clear();
    }

    // A paste replaces the selection
    private void assertPastedTextIsRefused(String text, String reasonKey) {
        input.selectAll();
        input.replaceSelection(text);
        assertTextIsRefused(text, reasonKey);
    }

    private void type(String text) {
        text.chars().forEach(character -> input.insertText(input.getLength(), Character.toString(character)));
    }

    private void assertTextIsRefused(String text, String reasonKey) {
        assertThat(input.getText()).isEqualTo(text);

        assertThat(controller.validate(true)).as(text).isFalse();

        assertThat(input.getText()).as(text).isEqualTo(text);
        assertThat(infoText()).as(text).isEqualTo(Res.get(reasonKey, example()));
        assertThat(isErrorShown()).as(text).isTrue();
        assertThat(selection.getTriggerPrice()).as(text).isEmpty();
    }

    private String example() {
        return marketSelection.getMarket().isBaseCurrencyBitcoin() ? "60000.50" : "0.0035";
    }

    private boolean isErrorShown() {
        return view.triggerPriceInfo().getStyleClass().contains("material-text-field-error");
    }

    private String infoText() {
        return view.triggerPriceInfo().getText();
    }

    private static boolean isLabelShown(String text) {
        return Window.getWindows().stream()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream())
                .anyMatch(node -> node instanceof Label label && text.equals(label.getText()));
    }

    private List<String> labelTextsOfPopups() {
        return Window.getWindows().stream()
                .filter(window -> window != stage)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream())
                .map(node -> ((Label) node).getText())
                .filter(Objects::nonNull)
                .toList();
    }

    private MaterialTextField inputField() {
        return (MaterialTextField) input.getParent();
    }

    private void setMarketPrice(long price) {
        PriceQuote quote = PriceQuote.fromFiatPrice(price, "USD");
        quotes.put(BTC_USD, quote);
        priceMap.put(BTC_USD, marketPrice(quote));
    }

    private MarketPrice marketPrice(PriceQuote quote) {
        return new MarketPrice(quote, System.currentTimeMillis(), mock(MarketPriceProviderInfo.class));
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
