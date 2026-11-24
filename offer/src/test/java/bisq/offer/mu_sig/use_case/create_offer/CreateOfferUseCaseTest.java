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

package bisq.offer.mu_sig.use_case.create_offer;

import bisq.account.accounts.Account;
import bisq.account.accounts.fiat.SepaAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.common.observable.map.ObservableHashMap;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.mu_sig.use_case.dependencies.AccountsProvider;
import bisq.offer.mu_sig.use_case.dependencies.CreateOfferDraftCookieStore;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class CreateOfferUseCaseTest {
    private static final PriceQuote TRIGGER = PriceQuote.fromFiatPrice(43_217, "EUR");

    private final Market usdMarket = MarketRepository.getUSDBitcoinMarket();
    private final Market eurMarket = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private final PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
    private final PaymentMethod<?> sepa = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA);
    private final Map<PaymentMethod<?>, Account<?, ?>> accountByMethod = new HashMap<>();
    private final ObservableHashMap<Market, MarketPrice> marketPriceMap = new ObservableHashMap<>();
    private final Map<Market, PriceQuote> quotes = new HashMap<>();

    @Test
    void draftIsNotReadyForReviewUntilTheMarketPriceArrives() {
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPriceMap);
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.getMarketPriceQuoteOrThrow(any())).thenAnswer(invocation -> {
            PriceQuote quote = quotes.get(invocation.getArgument(0, Market.class));
            if (quote == null) {
                throw new IllegalStateException("No market price available");
            }
            return quote;
        });

        CreateOfferUseCase useCase = new CreateOfferUseCase(marketPriceService,
                mock(CreateOfferDraftCookieStore.class),
                mock(AccountsProvider.class));
        useCase.initialize();
        useCase.getMarketSelection().onSetMarket(usdMarket);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);

        assertFalse(useCase.isDraftReadyForReview(),
                "an unpriced draft has no amounts or price quote and must not reach review");

        quotes.put(usdMarket, PriceQuote.fromFiatPrice(100_000, "USD"));
        marketPriceMap.put(usdMarket, mock(MarketPrice.class));

        assertTrue(useCase.isDraftReadyForReview(),
                "the gate must lift on its own once the market price arrives");
        assertNotNull(useCase.captureDraftSnapshot().amountSpec(),
                "a ready draft must materialize into a complete snapshot");
    }

    @Test
    void handoffIsEmptyUntilTheDraftIsReadyForReview() {
        MarketPriceService marketPriceService = marketPriceService();
        CreateOfferUseCase useCase = new CreateOfferUseCase(marketPriceService,
                mock(CreateOfferDraftCookieStore.class),
                mock(AccountsProvider.class));
        useCase.initialize();
        useCase.getMarketSelection().onSetMarket(usdMarket);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);

        assertTrue(useCase.getHandoff().isEmpty(), "an unpriced draft cannot be handed off");

        quotes.put(usdMarket, PriceQuote.fromFiatPrice(100_000, "USD"));
        marketPriceMap.put(usdMarket, mock(MarketPrice.class));

        assertTrue(useCase.getHandoff().isPresent());
    }

    @Test
    void handoffBuildsTheOfferPartsFromOneSnapshot() {
        MarketPriceService marketPriceService = marketPriceService();
        quotes.put(usdMarket, PriceQuote.fromFiatPrice(100_000, "USD"));
        marketPriceMap.put(usdMarket, mock(MarketPrice.class));
        PaymentMethod<?> sepa = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA);
        Account<?, ?> account = sepaAccount("account-1", sepa);
        AccountsProvider accountsProvider = market -> List.of(account);
        CreateOfferUseCase useCase = new CreateOfferUseCase(marketPriceService,
                mock(CreateOfferDraftCookieStore.class),
                accountsProvider);
        useCase.initialize();
        useCase.getMarketSelection().onSetMarket(usdMarket);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(Map.entry(sepa, account));

        CreateOfferUseCase.Handoff handoff = useCase.getHandoff().orElseThrow();

        assertFalse(handoff.offerId().isBlank());
        assertEquals(Direction.BUY, handoff.direction(), "on a Bitcoin-Fiat market the offer direction is the display direction");
        assertEquals(usdMarket, handoff.market());
        assertSame(handoff.snapshot().amountSpec(), handoff.amountSpec());
        assertSame(handoff.snapshot().priceSpec(), handoff.priceSpec());
        assertEquals(List.of(sepa), handoff.paymentMethods());
        CollateralOption collateralOption = OfferOptionUtil.findCollateralOption(handoff.offerOptions()).orElseThrow();
        assertEquals(MuSigOffer.DEFAULT_BUYER_SECURITY_DEPOSIT, collateralOption.getBuyerSecurityDeposit());
        assertEquals(MuSigOffer.DEFAULT_SELLER_SECURITY_DEPOSIT, collateralOption.getSellerSecurityDeposit());
        assertEquals(1, handoff.offerOptions().stream().filter(CollateralOption.class::isInstance).count());
        List<AccountOption> accountOptions = handoff.offerOptions().stream()
                .filter(AccountOption.class::isInstance).map(AccountOption.class::cast).toList();
        assertEquals(1, accountOptions.size());
        assertEquals(OfferOptionUtil.createdSaltedAccountId("account-1", handoff.offerId()),
                accountOptions.get(0).getSaltedAccountId());
        assertEquals(sepa, accountOptions.get(0).getPaymentMethod());

        assertNotEquals(handoff.offerId(), useCase.getHandoff().orElseThrow().offerId(),
                "every handoff is a fresh offer with its own id and salts");
    }

    @Test
    void handoffMirrorsTheDisplayDirectionOnAltcoinMarkets() {
        Market xmrMarket = MarketRepository.getXmrBtcMarket();
        DraftSnapshot snapshot = new DraftSnapshot(xmrMarket, Direction.BUY,
                new BaseSideFixedAmountSpec(1_000_000), new MarketPriceSpec(),
                ImmutableMap.of(), Optional.empty(), Optional.empty(), 0);

        CreateOfferUseCase.Handoff handoff = CreateOfferUseCase.toHandoff(snapshot, "offer-1");

        assertEquals(Direction.SELL, handoff.direction(),
                "buying the altcoin means selling Bitcoin, the offer's base currency");
        assertEquals("offer-1", handoff.offerId());
        assertTrue(handoff.paymentMethods().isEmpty());
    }

    // Rule 10 of payment-method-amount-step.md. The draft starts with a fixed amount of 500 USD, 250 EUR here.
    @Test
    void theDraftWithHalCashNeedsARangeOfOneStep() {
        CreateOfferUseCase useCase = createEurUseCase();
        assertEquals(Optional.empty(), useCase.findSelectedAmountStep());
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());

        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));
        assertEquals(Optional.of(halCash), useCase.findSelectedAmountStep().map(PaymentMethodAmountStep::paymentMethod));
        assertEquals(Optional.of(AmountStepViolation.Reason.FIXED_AMOUNT),
                useCase.findAmountStepViolation().map(AmountStepViolation::reason));

        useCase.getAmountSelection().onSetUseRangeAmount(true);
        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(100));
        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(105));
        assertEquals(Optional.of(AmountStepViolation.Reason.RANGE_TOO_NARROW),
                useCase.findAmountStepViolation().map(AmountStepViolation::reason));
        assertEquals(useCase.findAmountStepViolation(), useCase.captureDraftSnapshot().findAmountStepViolation());

        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(110));
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());

        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(105));
        useCase.getPaymentMethodSelection().onDeselectPaymentMethod(halCash);
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());
        assertEquals(Optional.empty(), useCase.findSelectedAmountStep());
    }

    // The amount step check is for every draft, and without a stepped method it reads nothing which an observer of a
    // transition could find inverted: the minimum which is set before the maximum is dragged along
    @Test
    void withoutASteppedMethodTheCheckReadsNoAmounts() {
        CreateOfferUseCase useCase = createEurUseCase();
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(sepa));
        useCase.getAmountSelection().onSetUseRangeAmount(true);
        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(100));
        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(105));
        List<Throwable> failures = new ArrayList<>();
        Pin pin = useCase.getAmountSelection().minTradeAmountObservable().addObserver(min -> {
            try {
                useCase.findAmountStepViolation();
            } catch (Throwable e) {
                failures.add(e);
            }
        });

        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(150));

        pin.unbind();
        assertEquals(List.of(), failures);
        assertEquals(eur(150), useCase.getAmountSelection().getMaxTradeAmount().getQuoteSideAmount());
    }

    // The stored amounts are what they are without the stepped method
    @Test
    void aSteppedMethodDoesNotChangeTheStoredAmounts() {
        CreateOfferUseCase withHalCash = createEurUseCase();
        withHalCash.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));
        CreateOfferUseCase withoutHalCash = createEurUseCase();

        List.of(withHalCash, withoutHalCash).forEach(useCase -> {
            useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(sepa));
            useCase.getAmountSelection().onSetUseRangeAmount(true);
            useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(33));
            useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(77));
        });

        byte[] bytesWithHalCash = withHalCash.getHandoff().orElseThrow().amountSpec().toProto(true).toByteArray();
        byte[] bytesWithoutHalCash = withoutHalCash.getHandoff().orElseThrow().amountSpec().toProto(true).toByteArray();
        assertArrayEquals(bytesWithoutHalCash, bytesWithHalCash);
        assertEquals(Optional.empty(), withHalCash.findAmountStepViolation());
    }

    @Test
    void aDraftWithoutAMarketPriceIsNotBlockedByTheStep() {
        CreateOfferUseCase useCase = new CreateOfferUseCase(marketPriceService(),
                mock(CreateOfferDraftCookieStore.class),
                market -> List.of(entry(halCash).getValue()));
        useCase.initialize();
        useCase.getMarketSelection().onSetMarket(eurMarket);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));

        assertFalse(useCase.isDraftReadyForReview());
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());
    }

    // Rule 10: the width of the stored amounts decides, whose rounding to whole satoshis can cost a range which was typed
    // one step wide its multiple
    @Test
    void aRangeTypedOneStepWideCanBeTooNarrowOnceItIsStored() {
        CreateOfferUseCase useCase = createEurUseCase(95_123.45);
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));
        useCase.getAmountSelection().onSetUseRangeAmount(true);
        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(100));
        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(110));
        assertEquals(new BaseSideRangeAmountSpec(105_127, 115_639), useCase.captureDraftSnapshot().amountSpec());
        assertEquals(Optional.of(AmountStepViolation.Reason.RANGE_TOO_NARROW),
                useCase.findAmountStepViolation().map(AmountStepViolation::reason));

        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(110.01));
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());
    }

    // 100 to 109 EUR is less than one step wide at the price of the offer, 62,500 EUR. Its Bitcoin range would be wider
    // than one step at a price with the markup twice.
    @Test
    void theRangeIsValuedAtTheFloatingPriceOfTheOffer() {
        CreateOfferUseCase useCase = createEurUseCase();
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));
        useCase.getPriceSelection().onSetPricePercentage(0.25);
        useCase.getAmountSelection().onSetUseRangeAmount(true);
        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(100));
        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(109));
        assertEquals(new FloatPriceSpec(0.25), useCase.captureDraftSnapshot().priceSpec());
        assertEquals(Optional.of(AmountStepViolation.Reason.RANGE_TOO_NARROW),
                useCase.findAmountStepViolation().map(AmountStepViolation::reason));

        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(110));
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());
    }

    // The Bitcoin range of 100 to 109.50 EUR at the fixed price, 45,000 EUR, would be wider than one step at the market
    // price of 50,000 EUR
    @Test
    void theRangeIsValuedAtTheFixedPriceOfTheOffer() {
        CreateOfferUseCase useCase = createEurUseCase();
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(halCash));
        useCase.getPriceSelection().onSetUseFixPrice(true);
        useCase.getPriceSelection().onSetFixedPriceQuote(PriceQuote.fromFiatPrice(45_000, "EUR"));
        useCase.getAmountSelection().onSetUseRangeAmount(true);
        useCase.getAmountSelection().onSetMinTradeAmountFromInputAmount(eur(100));
        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(109.5));
        assertEquals(new FixPriceSpec(PriceQuote.fromFiatPrice(45_000, "EUR")), useCase.captureDraftSnapshot().priceSpec());
        assertEquals(Optional.of(AmountStepViolation.Reason.RANGE_TOO_NARROW),
                useCase.findAmountStepViolation().map(AmountStepViolation::reason));

        useCase.getAmountSelection().onSetMaxTradeAmountFromInputAmount(eur(111));
        assertEquals(Optional.empty(), useCase.findAmountStepViolation());
    }

    // Rule 19 of trigger-price.md, through the use case which owns the selection
    @Test
    void aFixedPriceDraftHasNoTriggerPriceAtThePublish() {
        CreateOfferUseCase useCase = createEurUseCase();
        setTriggerPrice(useCase);

        useCase.getPriceSelection().onSetUseFixPrice(true);
        assertEquals(Optional.empty(), useCase.getTriggerPrice());

        useCase.getPriceSelection().onSetUseFixPrice(false);
        assertEquals(Optional.of(TRIGGER), useCase.getTriggerPrice());
    }

    // The wizard keeps its use case, so a draft which is opened again must not take over the trigger price of an earlier
    // one
    @Test
    void aReopenedDraftStartsWithoutTheTriggerPrice() {
        CreateOfferUseCase useCase = createEurUseCase();
        setTriggerPrice(useCase);

        useCase.dispose();
        // A disposed draft observes nothing. The value is set after the dispose, as a dispose may clear it
        setTriggerPrice(useCase);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.SELL);
        assertEquals(Optional.of(TRIGGER), useCase.getTriggerPrice());

        useCase.initialize();
        assertEquals(Optional.empty(), useCase.getTriggerPrice());

        setTriggerPrice(useCase);
        useCase.getMarketSelection().onSetMarket(usdMarket);
        assertEquals(Optional.empty(), useCase.getTriggerPrice());
    }

    // It is private to the maker. The handoff is what becomes the offer, and it can be logged.
    @Test
    void theHandoffDoesNotHoldTheTriggerPrice() {
        CreateOfferUseCase useCase = createEurUseCase();
        useCase.getPaymentMethodSelection().onAddAccountByPaymentMethodEntry(entry(sepa));
        CreateOfferUseCase.Handoff withoutTriggerPrice = useCase.getHandoff().orElseThrow();
        setTriggerPrice(useCase);

        CreateOfferUseCase.Handoff handoff = useCase.getHandoff().orElseThrow();

        assertEquals(withoutTriggerPrice.snapshot(), handoff.snapshot());
        assertFalse(handoff.toString().contains("43217"));
    }

    private static void setTriggerPrice(CreateOfferUseCase useCase) {
        useCase.getTriggerPriceSelection().onSetTriggerPrice(Optional.of(TRIGGER));
        assertEquals(Optional.of(TRIGGER), useCase.getTriggerPrice());
    }

    private CreateOfferUseCase createEurUseCase() {
        return createEurUseCase(50_000);
    }

    private CreateOfferUseCase createEurUseCase(double eurPrice) {
        quotes.put(usdMarket, PriceQuote.fromFiatPrice(100_000, "USD"));
        quotes.put(eurMarket, PriceQuote.fromFiatPrice(eurPrice, "EUR"));
        CreateOfferUseCase useCase = new CreateOfferUseCase(marketPriceService(),
                mock(CreateOfferDraftCookieStore.class),
                market -> List.of(entry(halCash).getValue(), entry(sepa).getValue()));
        useCase.initialize();
        useCase.getMarketSelection().onSetMarket(eurMarket);
        useCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);
        useCase.getAmountSelection().onSetUseBaseCurrencyForAmountInput(false);
        return useCase;
    }

    private Map.Entry<PaymentMethod<?>, Account<?, ?>> entry(PaymentMethod<?> paymentMethod) {
        return Map.entry(paymentMethod, accountByMethod.computeIfAbsent(paymentMethod, method -> {
            Account<?, ?> account = mock(Account.class);
            when(account.getId()).thenReturn(method.getPaymentRailName());
            when(account.getPaymentMethod()).thenAnswer(invocation -> method);
            when(account.getAccountPayload()).thenAnswer(invocation -> new SepaAccountPayload("payload", "Alice",
                    "DE89370400440532013000", "DEUTDEFF", "DE", List.of("DE")));
            return account;
        }));
    }

    private static Fiat eur(double faceValue) {
        return Fiat.fromFaceValue(faceValue, "EUR");
    }

    private MarketPriceService marketPriceService() {
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPriceMap);
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.getMarketPriceQuoteOrThrow(any())).thenAnswer(invocation -> {
            PriceQuote quote = quotes.get(invocation.getArgument(0, Market.class));
            if (quote == null) {
                throw new IllegalStateException("No market price available");
            }
            return quote;
        });
        return marketPriceService;
    }

    private static Account<?, ?> sepaAccount(String id, PaymentMethod<?> paymentMethod) {
        SepaAccountPayload payload = new SepaAccountPayload(id + "-payload", "Alice",
                "DE89370400440532013000", "DEUTDEFF", "DE", List.of("DE"));
        Account account = mock(Account.class);
        when(account.getId()).thenReturn(id);
        when(account.getPaymentMethod()).thenReturn(paymentMethod);
        when(account.getAccountPayload()).thenReturn(payload);
        return account;
    }
}
