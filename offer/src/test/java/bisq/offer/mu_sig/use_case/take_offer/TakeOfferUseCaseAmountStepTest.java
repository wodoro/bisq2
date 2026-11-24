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

package bisq.offer.mu_sig.use_case.take_offer;

import bisq.account.accounts.Account;
import bisq.account.payment_method.BitcoinPaymentMethod;
import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.account.protocol_type.TradeProtocolType;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.DevMode;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmount;
import bisq.common.monetary.TradeAmountRange;
import bisq.common.observable.map.ObservableHashMap;
import bisq.identity.IdentityService;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.amount.spec.QuoteSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.mu_sig.use_case.dependencies.TakeOfferDraftCookieStore;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferValidationException.Reason;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Rules 5 to 9 of docs/specifications/offer/mu-sig/payment-method-amount-step.md. At 100,000 USD and 50,000 EUR per BTC
// the USD limits of the DEV phase (10 USD floor, 500 USD user cap) are 5 EUR and 250 EUR, so they do not bind here.
public class TakeOfferUseCaseAmountStepTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();

    private final PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
    private final PaymentMethod<?> wise = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.WISE);
    private final PaymentMethod<?> mainChain = BitcoinPaymentMethod.fromPaymentRail(BitcoinPaymentRail.MAIN_CHAIN);

    private final MarketPriceService marketPriceService = mock(MarketPriceService.class);
    private final IdentityService identityService = mock(IdentityService.class);
    private final TakeOfferDraftCookieStore cookieStore = mock(TakeOfferDraftCookieStore.class);
    private final ObservableHashMap<Market, MarketPrice> marketPriceByCurrencyMap = new ObservableHashMap<>();
    private boolean wasDevMode;

    @BeforeEach
    void setUp() {
        wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(true);
        stubMarketPrice(BTC_USD, PriceQuote.fromFiatPrice(100_000, "USD"));
        stubMarketPrice(BTC_EUR, PriceQuote.fromFiatPrice(50_000, "EUR"));
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPriceByCurrencyMap);
        when(identityService.findAnyIdentityById(any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void restoreDevMode() {
        DevMode.setDevMode(wasDevMode);
    }

    // Rule 5: 15 to 95 EUR becomes 20 to 90 EUR
    @Test
    void theRangeOfAQuoteSideOfferIsNarrowedToMultiplesOfTheStep() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash));

        TradeAmountRange limits = useCase.getAmountService().getTradeAmountLimits();
        assertEquals(eur(20), limits.getMin().getQuoteSideAmount());
        assertEquals(eur(90), limits.getMax().getQuoteSideAmount());
        assertMultipleOfTen(useCase.getAmountService().getFixTradeAmount());
    }

    // Rule 5: the BTC side of a narrowed bound is derived at the resolved price and stays inside the BTC bounds
    @Test
    void theRangeOfABaseSideOfferIsNarrowedAndKeepsItsBitcoinBounds() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        // 0.0003 to 0.0019 BTC is 15 to 95 EUR
        useCase.initialize(offer(new BaseSideRangeAmountSpec(30_000, 190_000), halCash));

        TradeAmountRange limits = useCase.getAmountService().getTradeAmountLimits();
        assertEquals(eur(20), limits.getMin().getQuoteSideAmount());
        assertEquals(Coin.asBtcFromValue(40_000), limits.getMin().getBaseSideAmount());
        assertEquals(eur(90), limits.getMax().getQuoteSideAmount());
        assertEquals(Coin.asBtcFromValue(180_000), limits.getMax().getBaseSideAmount());
    }

    @Test
    void aMethodWithoutAStepKeepsTheRange() {
        TakeOfferUseCase useCase = createUseCase(wise);
        useCase.initialize(offer(quoteSideRange(15, 95), wise));

        TradeAmountRange limits = useCase.getAmountService().getTradeAmountLimits();
        assertEquals(eur(15), limits.getMin().getQuoteSideAmount());
        assertEquals(eur(95), limits.getMax().getQuoteSideAmount());
        assertFalse(useCase.isAmountInputSideLocked());
    }

    // Rule 7
    @Test
    void aTypedAmountIsSnappedToTheNearestMultipleAndKeptInTheRange() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash));

        useCase.setFixTradeAmountFromInputAmount(eur(37));
        assertEquals(eur(40), quoteSideOfSelection(useCase));
        useCase.setFixTradeAmountFromInputAmount(eur(35));
        assertEquals(eur(40), quoteSideOfSelection(useCase));
        useCase.setFixTradeAmountFromInputAmount(Fiat.fromValue(349_999, "EUR"));
        assertEquals(eur(30), quoteSideOfSelection(useCase));
        useCase.setFixTradeAmountFromInputAmount(eur(95));
        assertEquals(eur(90), quoteSideOfSelection(useCase));
        useCase.setFixTradeAmountFromInputAmount(eur(16));
        assertEquals(eur(20), quoteSideOfSelection(useCase));
        assertTrue(useCase.getAmountService().isAmountValid());
        assertEquals(Optional.empty(), useCase.getHandoffBlockReason());
    }

    // Rule 7
    @Test
    void aSliderValueIsSnappedToAMultiple() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash));

        for (double sliderValue : new double[]{0, 0.13, 0.5, 0.77, 1}) {
            useCase.setFixTradeAmountFromSliderValue(sliderValue);
            assertMultipleOfTen(useCase.getAmountService().getFixTradeAmount());
        }
    }

    // Rule 6
    @Test
    void aSteppedMethodWithoutAMultipleInTheRangeIsNotAdmissible() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(11, 19), halCash, wise));

        assertFalse(useCase.isPaymentMethodAdmissible(halCash));
        assertTrue(useCase.isPaymentMethodAdmissible(wise));
    }

    // Rule 6
    @Test
    void anOfferWhoseOnlyMethodIsSteppedAndHasNoMultipleCannotBeTaken() {
        TakeOfferUseCase useCase = createUseCase(halCash);

        TakeOfferValidationException exception = assertThrows(TakeOfferValidationException.class,
                () -> useCase.initialize(offer(quoteSideRange(11, 19), halCash)));
        assertEquals(Reason.NO_MULTIPLE_OF_AMOUNT_STEP, exception.getReason());
        assertEquals(Optional.of(new PaymentMethodAmountStep(halCash, eur(10))), exception.getAmountStep());
    }

    // At 1,000 USD per BTC the floor of 10 USD is 500 EUR
    @Test
    void anOfferWhichTheLimitsExcludeIsNotRefusedForTheStep() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        stubMarketPrice(BTC_USD, PriceQuote.fromFiatPrice(1_000, "USD"));

        TakeOfferValidationException exception = assertThrows(TakeOfferValidationException.class,
                () -> useCase.initialize(offer(quoteSideRange(11, 19), halCash)));
        assertEquals(Reason.AMOUNT_OUTSIDE_LIMITS, exception.getReason());
        assertEquals(Optional.empty(), exception.getAmountStep());
    }

    // A taker who buys Bitcoin is limited to 250 EUR with Wise and to 400 EUR with HalCash
    @Test
    void anOfferWhoseMethodsAreExcludedByAStepAndByALimitNamesNeither() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);

        TakeOfferValidationException exception = assertThrows(TakeOfferValidationException.class,
                () -> useCase.initialize(offer(new QuoteSideFixedAmountSpec(eur(305).getValue()), halCash, wise)));
        assertEquals(Reason.NO_PAYMENT_METHOD_FOR_AMOUNT, exception.getReason());
        assertEquals(Optional.empty(), exception.getAmountStep());
    }

    // Rule 6: one multiple is a collapsed range
    @Test
    void aRangeWithOneMultipleGivesThatAmount() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(quoteSideRange(15, 25), halCash));

        assertEquals(eur(20), quoteSideOfSelection(useCase));
        assertFalse(useCase.shouldShowAmountStep());
    }

    // Rule 9
    @Test
    void aFixedAmountOfferIsAdmissibleWithASteppedMethodOnlyIfItsAmountIsAMultiple() {
        TakeOfferUseCase notAMultiple = createUseCase(halCash, wise);
        notAMultiple.initialize(offer(new QuoteSideFixedAmountSpec(eur(15).getValue()), halCash, wise));
        assertFalse(notAMultiple.isPaymentMethodAdmissible(halCash));
        assertTrue(notAMultiple.isPaymentMethodAdmissible(wise));

        TakeOfferUseCase aMultiple = createUseCase(halCash);
        aMultiple.initialize(offer(new QuoteSideFixedAmountSpec(eur(20).getValue()), halCash));
        assertTrue(aMultiple.isPaymentMethodAdmissible(halCash));
        assertEquals(eur(20), quoteSideOfSelection(aMultiple));
        assertEquals(Optional.empty(), aMultiple.getHandoffBlockReason());
    }

    // Rule 9: the fixed Bitcoin amount of a market price offer is no multiple after a price move, and the amount is not
    // changed, so the hand-off is blocked
    @Test
    void aFixedAmountWhichIsNoMultipleAfterAPriceMoveBlocksTheHandoff() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        // 0.0004 BTC is 20 EUR at 50,000 EUR
        useCase.initialize(offer(new BaseSideFixedAmountSpec(40_000), halCash));
        assertEquals(Optional.empty(), useCase.getHandoffBlockReason());

        firePriceUpdate(BTC_EUR, PriceQuote.fromFiatPrice(51_000, "EUR"));

        // 20.40 EUR: the narrowed range is empty, so the amount is invalid
        assertFalse(useCase.getAmountService().isAmountValid());
        assertEquals(Optional.of(Reason.NO_MULTIPLE_OF_AMOUNT_STEP), useCase.getHandoffBlockReason());
        assertFalse(useCase.isPaymentMethodAdmissible(halCash));
    }

    // Rule 9: the hand-off gate does not rely on the snapping. The amount service is public, so a caller can publish a
    // non-multiple which no snapping saw.
    @Test
    void theHandoffGateRefusesANonMultipleWhichBypassedTheSnapping() {
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash));
        useCase.setFixTradeAmountFromInputAmount(eur(40));
        assertEquals(Optional.empty(), useCase.getHandoffBlockReason());

        useCase.getAmountService().setFixTradeAmount(new TradeAmount(Coin.asBtcFromValue(74_000), eur(37)));

        assertTrue(useCase.getAmountService().isAmountValid());
        assertEquals(Optional.of(Reason.NO_MULTIPLE_OF_AMOUNT_STEP), useCase.getHandoffBlockReason());
        assertTrue(useCase.getHandoff().isEmpty());
    }

    // Rule 8: a price move changes the Bitcoin amount and keeps the fiat amount
    @Test
    void thePreferredBitcoinInputSideIsReplacedByTheFiatSideWhileASteppedMethodIsSelected() {
        when(cookieStore.getUseBaseCurrencyForAmountInput(BTC_EUR)).thenReturn(true);
        TakeOfferUseCase useCase = createUseCase(halCash);
        useCase.initialize(offer(new BaseSideRangeAmountSpec(30_000, 190_000), halCash));
        useCase.setFixTradeAmountFromInputAmount(eur(40));

        assertTrue(useCase.isAmountInputSideLocked());
        assertFalse(useCase.getAmountService().getUseBaseCurrencyForAmountInput());
        useCase.setUseBaseCurrencyForAmountInput(true);
        assertFalse(useCase.getAmountService().getUseBaseCurrencyForAmountInput());
        verify(cookieStore, never()).persistUseBaseCurrencyForAmountInput(any(), anyBoolean());

        firePriceUpdate(BTC_EUR, PriceQuote.fromFiatPrice(40_000, "EUR"));
        assertEquals(eur(40), quoteSideOfSelection(useCase));
        assertEquals(Coin.asBtcFromValue(100_000), useCase.getAmountService().getFixTradeAmount().getBaseSideAmount());
    }

    // Rule 8: the stored preference applies again once a method without a step is selected
    @Test
    void theStoredInputSideAppliesAgainForAMethodWithoutAStep() {
        when(cookieStore.getUseBaseCurrencyForAmountInput(BTC_EUR)).thenReturn(true);
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));
        assertTrue(useCase.getAmountService().getUseBaseCurrencyForAmountInput());

        useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);
        assertFalse(useCase.getAmountService().getUseBaseCurrencyForAmountInput());
        assertMultipleOfTen(useCase.getAmountService().getFixTradeAmount());
        assertEquals(eur(20), useCase.getAmountService().getTradeAmountLimits().getMin().getQuoteSideAmount());
        assertEquals(eur(90), useCase.getAmountService().getTradeAmountLimits().getMax().getQuoteSideAmount());

        useCase.getPaymentMethodService().onPaymentMethodSelected(wise);
        assertTrue(useCase.getAmountService().getUseBaseCurrencyForAmountInput());
        assertFalse(useCase.isAmountInputSideLocked());
        verify(cookieStore, never()).persistUseBaseCurrencyForAmountInput(any(), anyBoolean());
        // The range of the method without a step is the untouched range of the offer
        assertEquals(eur(15), useCase.getAmountService().getTradeAmountLimits().getMin().getQuoteSideAmount());
        assertEquals(eur(95), useCase.getAmountService().getTradeAmountLimits().getMax().getQuoteSideAmount());
    }

    // Rule 7: the amount kept from before a method change is snapped
    @Test
    void theAmountKeptFromBeforeTheSelectionOfASteppedMethodIsSnapped() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));
        useCase.getPaymentMethodService().onPaymentMethodSelected(wise);
        useCase.setFixTradeAmountFromInputAmount(eur(37));
        assertEquals(eur(37), quoteSideOfSelection(useCase));

        useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);

        assertEquals(eur(40), quoteSideOfSelection(useCase));
        assertEquals(Optional.empty(), useCase.getHandoffBlockReason());
    }

    // Rule 6: the reason which the screen shows
    @Test
    void theStepIsTheReasonOfAMethodWhoseRangeHoldsNoMultiple() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(11, 19), halCash, wise));

        assertEquals(Optional.of(eur(10)), useCase.findBlockingAmountStep(halCash));
        assertEquals(Optional.empty(), useCase.findBlockingAmountStep(wise));
    }

    // Rules 6 and 9
    @Test
    void theStepIsTheReasonOfAMethodWhoseFixedAmountIsNoMultiple() {
        TakeOfferUseCase notAMultiple = createUseCase(halCash, wise);
        notAMultiple.initialize(offer(new QuoteSideFixedAmountSpec(eur(25).getValue()), halCash, wise));
        assertEquals(Optional.of(eur(10)), notAMultiple.findBlockingAmountStep(halCash));

        TakeOfferUseCase aMultiple = createUseCase(halCash);
        aMultiple.initialize(offer(new QuoteSideFixedAmountSpec(eur(30).getValue()), halCash));
        assertEquals(Optional.empty(), aMultiple.findBlockingAmountStep(halCash));
    }

    // At 1,000 USD per BTC the floor of 10 USD is 500 EUR, so the limits exclude the offer and not the step
    @Test
    void theStepIsNotTheReasonOfAMethodWhichTheLimitsExclude() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));
        assertEquals(Optional.empty(), useCase.findBlockingAmountStep(halCash));

        firePriceUpdate(BTC_USD, PriceQuote.fromFiatPrice(1_000, "USD"));

        assertFalse(useCase.isPaymentMethodAdmissible(halCash));
        assertEquals(Optional.empty(), useCase.findBlockingAmountStep(halCash));
    }

    // Rule 7: the slider moves by one step with the arrow keys. The narrowed range is 20 to 90 EUR.
    @Test
    void oneStepOfTheSelectedMethodAsADistanceOfTheSlider() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));

        useCase.getPaymentMethodService().onPaymentMethodSelected(wise);
        assertEquals(Optional.empty(), useCase.findAmountStepAsSliderDistance());

        useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);
        double distance = useCase.findAmountStepAsSliderDistance().orElseThrow();
        assertEquals(10d / 70, distance, 1e-9);

        useCase.setFixTradeAmountFromInputAmount(eur(40));
        useCase.setFixTradeAmountFromSliderValue(useCase.getAmountService().getFixAmountSliderValue() + distance);
        assertEquals(eur(50), quoteSideOfSelection(useCase));
    }

    @Test
    void theSelectedMethodWithItsStepIsFoundForTheNote() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));
        assertEquals(Optional.empty(), useCase.findSelectedAmountStep());

        useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);
        assertEquals(Optional.of(new PaymentMethodAmountStep(halCash, eur(10))), useCase.findSelectedAmountStep());

        useCase.getPaymentMethodService().onPaymentMethodSelected(wise);
        assertEquals(Optional.empty(), useCase.findSelectedAmountStep());
    }

    // Rule 1: the step of a method, for the screen
    @Test
    void theStepOfAMethodIsTheStepOfItsRail() {
        TakeOfferUseCase useCase = createUseCase(halCash, wise);
        useCase.initialize(offer(quoteSideRange(15, 95), halCash, wise));

        assertEquals(Optional.of(eur(10)), useCase.findAmountStep(halCash));
        assertEquals(Optional.empty(), useCase.findAmountStep(wise));
    }

    // Rule 10: the narrowest range which the create flow accepts can be taken with the stepped method. The range starts
    // just above a multiple, so it holds only one. 10 EUR are whole satoshis at each of the prices.
    @Test
    void aRangeWhichTheCreateFlowAcceptsCanBeTaken() {
        for (PriceSpec priceSpec : List.of(new MarketPriceSpec(),
                new FloatPriceSpec(0.25),
                new FixPriceSpec(PriceQuote.fromFiatPrice(48_828.125, "EUR")))) {
            PriceQuote price = PriceUtil.resolvePriceQuote(priceSpec, PriceQuote.fromFiatPrice(50_000, "EUR"));
            long step = price.toBaseSideMonetary(eur(10)).getValue();
            AmountSpec amountSpec = new BaseSideRangeAmountSpec(2 * step + 1, 3 * step + 1);
            assertEquals(Optional.empty(), AmountStepViolation.find(BTC_EUR, amountSpec, priceSpec,
                    Optional.of(PriceQuote.fromFiatPrice(50_000, "EUR")), List.of(halCash)));
            TakeOfferUseCase useCase = createUseCase(halCash, wise);
            MuSigOffer offer = offer(amountSpec, halCash, wise);
            when(offer.getPriceSpec()).thenReturn(priceSpec);

            useCase.initialize(offer);
            useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);

            assertTrue(useCase.isPaymentMethodAdmissible(halCash), priceSpec::toString);
            assertEquals(eur(30), quoteSideOfSelection(useCase));
            assertEquals(Optional.empty(), useCase.getHandoffBlockReason());
        }
    }

    // Rule 10 at prices whose satoshis are not whole cents, with stored ranges of about one step
    @Test
    void aRangeWhichTheCreateFlowAcceptsCanBeTakenAtAnyPrice() {
        Random random = new Random(4711);
        int accepted = 0;
        int cases = 300;
        for (int i = 0; i < cases; i++) {
            PriceQuote price = PriceQuote.fromPrice(random.nextLong(200_000_000, 1_000_000_000), BTC_EUR);
            long step = price.toBaseSideMonetary(eur(10)).getValue();
            long min = random.nextLong(20_000, 350_000);
            long max = min + step + random.nextLong(-step / 10, step / 10);
            String description = "price=" + price.getValue() + ", min=" + min + ", max=" + max;
            stubMarketPrice(BTC_EUR, price);
            AmountSpec amountSpec = new BaseSideRangeAmountSpec(min, max);
            if (AmountStepViolation.find(BTC_EUR, amountSpec, new MarketPriceSpec(), Optional.of(price), List.of(halCash)).isPresent()) {
                continue;
            }
            accepted++;
            TakeOfferUseCase useCase = createUseCase(halCash, wise);
            useCase.initialize(offer(amountSpec, halCash, wise));
            useCase.getPaymentMethodService().onPaymentMethodSelected(halCash);

            assertTrue(useCase.isPaymentMethodAdmissible(halCash), description);
            assertEquals(Optional.empty(), useCase.getHandoffBlockReason(), description);
            TradeAmount selection = useCase.getAmountService().getFixTradeAmount();
            assertMultipleOfTen(selection);
            long baseSideAmount = selection.getBaseSideAmount().getValue();
            assertTrue(min <= baseSideAmount && baseSideAmount <= max, description);
        }
        assertTrue(accepted > cases / 4 && accepted < cases * 3 / 4, "accepted=" + accepted);
    }

    private TakeOfferUseCase createUseCase(PaymentMethod<?>... methodsWithAccount) {
        List<Account<?, ?>> accounts = Arrays.stream(methodsWithAccount)
                .<Account<?, ?>>map(TakeOfferUseCaseAmountStepTest::accountFor)
                .toList();
        return new TakeOfferUseCase(marketPriceService, identityService, cookieStore, market -> accounts);
    }

    private MuSigOffer offer(AmountSpec amountSpec, PaymentMethod<?>... methods) {
        List<PaymentMethodSpec<?>> quoteSideSpecs = new ArrayList<>();
        List<OfferOption> offerOptions = new ArrayList<>();
        offerOptions.add(new CollateralOption(0.25, 0.25));
        for (PaymentMethod<?> method : methods) {
            quoteSideSpecs.add(specOf(method));
            offerOptions.add(accountOption(method));
        }
        List<PaymentMethodSpec<?>> baseSideSpecs = List.of(specOf(mainChain));
        NetworkId makerNetworkId = mock(NetworkId.class);
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("amount-step-offer");
        when(offer.getMakerNetworkId()).thenReturn(makerNetworkId);
        when(offer.getMarket()).thenReturn(BTC_EUR);
        when(offer.getProtocolTypes()).thenReturn(List.of(TradeProtocolType.MU_SIG));
        when(offer.getDirection()).thenReturn(Direction.SELL);
        when(offer.getPriceSpec()).thenReturn(new MarketPriceSpec());
        when(offer.getQuoteSidePaymentMethodSpecs()).thenReturn(quoteSideSpecs);
        when(offer.getBaseSidePaymentMethodSpecs()).thenReturn(baseSideSpecs);
        when(offer.getOfferOptions()).thenReturn(offerOptions);
        when(offer.getAmountSpec()).thenReturn(amountSpec);
        when(offer.hasAmountRange()).thenReturn(amountSpec instanceof QuoteSideRangeAmountSpec
                || amountSpec instanceof BaseSideRangeAmountSpec);
        return offer;
    }

    private void stubMarketPrice(Market market, PriceQuote quote) {
        MarketPrice marketPrice = marketPrice(quote);
        when(marketPriceService.findMarketPrice(market)).thenReturn(Optional.of(marketPrice));
        when(marketPriceService.findMarketPriceQuote(market)).thenReturn(Optional.of(quote));
    }

    private void firePriceUpdate(Market market, PriceQuote quote) {
        stubMarketPrice(market, quote);
        marketPriceByCurrencyMap.put(market, marketPrice(quote));
    }

    private static MarketPrice marketPrice(PriceQuote quote) {
        MarketPrice marketPrice = mock(MarketPrice.class);
        when(marketPrice.isValidDate()).thenReturn(true);
        when(marketPrice.getPriceQuote()).thenReturn(quote);
        return marketPrice;
    }

    private static QuoteSideRangeAmountSpec quoteSideRange(long minEuros, long maxEuros) {
        return new QuoteSideRangeAmountSpec(eur(minEuros).getValue(), eur(maxEuros).getValue());
    }

    private static Monetary quoteSideOfSelection(TakeOfferUseCase useCase) {
        return useCase.getAmountService().getFixTradeAmount().getQuoteSideAmount();
    }

    private static void assertMultipleOfTen(TradeAmount tradeAmount) {
        assertEquals(0, tradeAmount.getQuoteSideAmount().getValue() % eur(10).getValue(),
                () -> "not a multiple of 10 EUR: " + tradeAmount.getQuoteSideAmount());
    }

    private static Fiat eur(long faceValue) {
        return Fiat.fromFaceValue(faceValue, "EUR");
    }

    private static PaymentMethodSpec<?> specOf(PaymentMethod<?> paymentMethod) {
        PaymentMethodSpec<?> spec = mock(PaymentMethodSpec.class);
        when(spec.getPaymentMethod()).thenAnswer(invocation -> paymentMethod);
        return spec;
    }

    private static OfferOption accountOption(PaymentMethod<?> paymentMethod) {
        AccountOption accountOption = mock(AccountOption.class);
        when(accountOption.getPaymentMethod()).thenAnswer(invocation -> paymentMethod);
        when(accountOption.getAcceptedCountryCodes()).thenReturn(List.of());
        when(accountOption.getAcceptedBanks()).thenReturn(List.of());
        return accountOption;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Account<?, ?> accountFor(PaymentMethod<?> paymentMethod) {
        Account account = mock(Account.class);
        when(account.getPaymentMethod()).thenReturn(paymentMethod);
        return account;
    }
}
