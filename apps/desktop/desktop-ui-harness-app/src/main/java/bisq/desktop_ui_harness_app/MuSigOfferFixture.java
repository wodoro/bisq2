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

package bisq.desktop_ui_harness_app;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountOrigin;
import bisq.account.accounts.fiat.ZelleAccount;
import bisq.account.accounts.fiat.ZelleAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentRail;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.account.timestamp.KeyType;
import bisq.common.encoding.Hex;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.network.Address;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.util.StringUtils;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.cathash.CatHash;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.storage.auth.DefaultAuthenticatedData;
import bisq.offer.Direction;
import bisq.offer.amount.spec.QuoteSideAmountSpec;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.amount.spec.QuoteSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferMessage;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.security.DigestUtil;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.pow.ProofOfWork;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import lombok.extern.slf4j.Slf4j;

import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Puts a MuSig offer of a made-up maker into the offerbook, so that a scenario can take an offer without a second
 * node. Only the harness uses it, and only when the system property names the maker's direction. The maker's
 * address is a local port where nothing listens, so a take request never reaches a peer. With the own property the
 * offer is one of the user's instead, so that a scenario can show the user's offer without publishing it.
 */
@Slf4j
final class MuSigOfferFixture {
    static final String DIRECTION_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer";
    // In the fiat currency of the market, so EUR in the EUR market
    static final String USD_AMOUNT_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.usd";
    // true leaves out the maker's AccountOption, so the take validation refuses the offer as not valid
    static final String MALFORMED_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.malformed";
    // Milliseconds after the offer at which the maker's profile arrives; 0 (default) sends the profile first
    static final String PROFILE_DELAY_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.profileDelayMs";
    // USD (default), EUR or XMR
    static final String MARKET_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.market";
    // true makes the amount a range, so that the take flow shows its amount step
    static final String RANGE_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.range";
    // The minimum of the range in the fiat currency of the market; half of the amount without it. Fiat ranges only
    static final String RANGE_MIN_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.range.min";
    // Names of fiat payment rails of the maker, separated by a comma; ZELLE in USD and SEPA in EUR without it. Fiat
    // markets only
    static final String METHODS_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.methods";
    // A fixed price in USD per BTC instead of the market price; USD market only
    static final String FIXED_PRICE_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.fixedPrice";
    // true makes the offer one of the user's own: its maker is the selected user identity, added once a profile exists
    static final String OWN_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.own";
    // true puts the own offer into My offers deactivated, so it is not in the offerbook; own offers only
    static final String OWN_DEACTIVATED_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.own.deactivated";
    // A trigger price in USD per BTC for the own offer; USD market and market price only
    static final String OWN_TRIGGER_PRICE_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.own.triggerPrice";
    // true leaves the own USD offer without a payment account, as after the account was deleted; own offers only. An
    // own XMR offer never has one, as the fixture makes no Monero account
    static final String OWN_WITHOUT_ACCOUNT_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOffer.own.withoutAccount";
    static final String OWN_ZELLE_ACCOUNT_NAME = "Harness Zelle";
    static final long DEFAULT_USD_AMOUNT = 100;
    static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    // Bitcoin amounts of an XMR offer, a few hundred USD at a market price around 100,000 USD
    static final long XMR_OFFER_SATS = 500_000;
    static final long XMR_OFFER_MIN_SATS = 200_000;
    static final long XMR_OFFER_MAX_SATS = 800_000;
    private static final int UNUSED_LOCAL_PORT = 9;
    private static final long FIAT_PRECISION_FACTOR = 10_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    enum MarketChoice {
        USD,
        EUR,
        XMR
    }

    record Request(Direction makerDirection,
                   long usdAmount,
                   boolean malformed,
                   long profileDelayMs,
                   MarketChoice market,
                   boolean range,
                   OptionalDouble fixedUsdPrice,
                   boolean own,
                   boolean ownDeactivated,
                   OptionalDouble ownTriggerUsdPrice,
                   boolean ownWithoutAccount,
                   OptionalLong rangeMin,
                   List<FiatPaymentRail> rails) {
        Request(Direction makerDirection,
                long usdAmount,
                boolean malformed,
                long profileDelayMs,
                MarketChoice market,
                boolean range,
                OptionalDouble fixedUsdPrice,
                boolean own,
                boolean ownDeactivated,
                OptionalDouble ownTriggerUsdPrice,
                boolean ownWithoutAccount) {
            this(makerDirection, usdAmount, malformed, profileDelayMs, market, range, fixedUsdPrice, own,
                    ownDeactivated, ownTriggerUsdPrice, ownWithoutAccount, OptionalLong.empty(), defaultRails(market));
        }

        Request(Direction makerDirection,
                long usdAmount,
                boolean malformed,
                long profileDelayMs,
                MarketChoice market,
                boolean range,
                OptionalDouble fixedUsdPrice,
                boolean own) {
            this(makerDirection, usdAmount, malformed, profileDelayMs, market, range, fixedUsdPrice, own, false,
                    OptionalDouble.empty(), false);
        }

        Request(Direction makerDirection,
                long usdAmount,
                boolean malformed,
                long profileDelayMs,
                MarketChoice market,
                boolean range) {
            this(makerDirection, usdAmount, malformed, profileDelayMs, market, range, OptionalDouble.empty(), false);
        }

        private static List<FiatPaymentRail> defaultRails(MarketChoice market) {
            return switch (market) {
                case USD -> List.of(FiatPaymentRail.ZELLE);
                case EUR -> List.of(FiatPaymentRail.SEPA);
                case XMR -> List.of();
            };
        }
    }

    private MuSigOfferFixture() {
    }

    static Optional<Request> fromProperties(Function<String, String> propertyReader) {
        String direction = propertyReader.apply(DIRECTION_PROPERTY);
        if (direction == null || direction.isBlank()) {
            return Optional.empty();
        }
        Direction makerDirection;
        try {
            makerDirection = Direction.valueOf(direction.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + DIRECTION_PROPERTY + " (BUY or SELL)", e);
        }
        String usdAmount = propertyReader.apply(USD_AMOUNT_PROPERTY);
        long amount;
        try {
            amount = usdAmount == null || usdAmount.isBlank() ? DEFAULT_USD_AMOUNT : Long.parseLong(usdAmount.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + USD_AMOUNT_PROPERTY, e);
        }
        if (amount <= 0) {
            throw new IllegalStateException("Invalid system property: " + USD_AMOUNT_PROPERTY);
        }
        boolean malformed = Boolean.parseBoolean(propertyReader.apply(MALFORMED_PROPERTY));
        String profileDelay = propertyReader.apply(PROFILE_DELAY_PROPERTY);
        long profileDelayMs;
        try {
            profileDelayMs = profileDelay == null || profileDelay.isBlank() ? 0 : Long.parseLong(profileDelay.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + PROFILE_DELAY_PROPERTY, e);
        }
        if (profileDelayMs < 0) {
            throw new IllegalStateException("Invalid system property: " + PROFILE_DELAY_PROPERTY);
        }
        String market = propertyReader.apply(MARKET_PROPERTY);
        MarketChoice marketChoice;
        try {
            marketChoice = market == null || market.isBlank()
                    ? MarketChoice.USD
                    : MarketChoice.valueOf(market.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + MARKET_PROPERTY + " (USD, EUR or XMR)", e);
        }
        boolean range = Boolean.parseBoolean(propertyReader.apply(RANGE_PROPERTY));
        OptionalLong rangeMin = readRangeMin(propertyReader, range, marketChoice, amount);
        List<FiatPaymentRail> rails = readRails(propertyReader, marketChoice);
        String fixedPrice = propertyReader.apply(FIXED_PRICE_PROPERTY);
        OptionalDouble fixedUsdPrice;
        try {
            fixedUsdPrice = fixedPrice == null || fixedPrice.isBlank()
                    ? OptionalDouble.empty()
                    : OptionalDouble.of(Double.parseDouble(fixedPrice.trim()));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + FIXED_PRICE_PROPERTY, e);
        }
        if (fixedUsdPrice.isPresent() && (marketChoice != MarketChoice.USD
                || !Double.isFinite(fixedUsdPrice.getAsDouble()) || fixedUsdPrice.getAsDouble() <= 0)) {
            throw new IllegalStateException("Invalid system property: " + FIXED_PRICE_PROPERTY
                    + " (a positive USD price, USD market only)");
        }
        boolean own = Boolean.parseBoolean(propertyReader.apply(OWN_PROPERTY));
        if (own && (marketChoice == MarketChoice.EUR || !rails.equals(Request.defaultRails(marketChoice)))) {
            throw new IllegalStateException("Invalid system property: " + OWN_PROPERTY
                    + " (the account of an own offer is a Zelle account)");
        }
        boolean ownDeactivated = Boolean.parseBoolean(propertyReader.apply(OWN_DEACTIVATED_PROPERTY));
        if (ownDeactivated && !own) {
            throw new IllegalStateException("Invalid system property: " + OWN_DEACTIVATED_PROPERTY + " (own offers only)");
        }
        String triggerPrice = propertyReader.apply(OWN_TRIGGER_PRICE_PROPERTY);
        OptionalDouble ownTriggerUsdPrice;
        try {
            ownTriggerUsdPrice = triggerPrice == null || triggerPrice.isBlank()
                    ? OptionalDouble.empty()
                    : OptionalDouble.of(Double.parseDouble(triggerPrice.trim()));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + OWN_TRIGGER_PRICE_PROPERTY, e);
        }
        if (ownTriggerUsdPrice.isPresent() && (!own || marketChoice != MarketChoice.USD || fixedUsdPrice.isPresent()
                || !Double.isFinite(ownTriggerUsdPrice.getAsDouble()) || ownTriggerUsdPrice.getAsDouble() <= 0)) {
            throw new IllegalStateException("Invalid system property: " + OWN_TRIGGER_PRICE_PROPERTY
                    + " (a positive USD price of an own USD offer at the market price)");
        }
        boolean ownWithoutAccount = Boolean.parseBoolean(propertyReader.apply(OWN_WITHOUT_ACCOUNT_PROPERTY));
        if (ownWithoutAccount && !own) {
            throw new IllegalStateException("Invalid system property: " + OWN_WITHOUT_ACCOUNT_PROPERTY
                    + " (own offers only)");
        }
        return Optional.of(new Request(makerDirection, amount, malformed, profileDelayMs, marketChoice, range,
                fixedUsdPrice, own, ownDeactivated, ownTriggerUsdPrice, ownWithoutAccount, rangeMin, rails));
    }

    private static OptionalLong readRangeMin(Function<String, String> propertyReader,
                                             boolean range,
                                             MarketChoice market,
                                             long max) {
        String value = propertyReader.apply(RANGE_MIN_PROPERTY);
        if (value == null || value.isBlank()) {
            return OptionalLong.empty();
        }
        try {
            long min = Long.parseLong(value.trim());
            if (range && market != MarketChoice.XMR && min > 0 && min < max) {
                return OptionalLong.of(min);
            }
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + RANGE_MIN_PROPERTY, e);
        }
        throw new IllegalStateException("Invalid system property: " + RANGE_MIN_PROPERTY
                + " (a positive fiat amount below the amount of a range offer)");
    }

    private static List<FiatPaymentRail> readRails(Function<String, String> propertyReader, MarketChoice market) {
        String value = propertyReader.apply(METHODS_PROPERTY);
        if (value == null || value.isBlank()) {
            return Request.defaultRails(market);
        }
        if (market == MarketChoice.XMR) {
            throw new IllegalStateException("Invalid system property: " + METHODS_PROPERTY + " (fiat markets only)");
        }
        try {
            return Arrays.stream(value.split(",")).map(name -> FiatPaymentRail.valueOf(name.trim())).toList();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + METHODS_PROPERTY, e);
        }
    }

    static MuSigOffer createOffer(NetworkId makerNetworkId, Request request) {
        return createOffer(makerNetworkId, request, Optional.empty());
    }

    // At the market price. USD and EUR: a fiat amount paid with the methods of the request. XMR: a Bitcoin amount paid
    // in XMR, as the create offer screen makes it (the amount of a crypto market is on its Bitcoin side, the quote side
    // of XMR/BTC). With an account of the maker, the AccountOption is made from it as the create offer screen does, so
    // that the maker finds the account again; without one, it stands for an account which does not exist: its salted ID
    // and hash are random.
    static MuSigOffer createOffer(NetworkId makerNetworkId,
                                  Request request,
                                  Optional<? extends Account<?, ?>> makerAccount) {
        boolean isXmr = request.market() == MarketChoice.XMR;
        List<PaymentMethod<?>> paymentMethods = isXmr
                ? List.of(new CryptoPaymentMethod("XMR"))
                : request.rails().stream().<PaymentMethod<?>>map(FiatPaymentMethod::fromPaymentRail).toList();
        String offerId = StringUtils.createUid();
        List<OfferOption> offerOptions = new ArrayList<>();
        if (!request.malformed()) {
            paymentMethods.forEach(paymentMethod -> offerOptions.add(makerAccount
                    .map(account -> OfferOptionUtil.createAccountOption(account, offerId))
                    .orElseGet(() -> new AccountOption(paymentMethod,
                            Hex.encode(randomHash()),
                            countryCode(request.market()),
                            List.of(),
                            Optional.empty(),
                            List.of(),
                            randomHash()))));
        }
        offerOptions.add(new CollateralOption(MuSigOffer.DEFAULT_BUYER_SECURITY_DEPOSIT,
                MuSigOffer.DEFAULT_SELLER_SECURITY_DEPOSIT));
        return new MuSigOffer(offerId,
                makerNetworkId,
                request.makerDirection(),
                market(request.market()),
                createAmountSpec(request),
                createPriceSpec(request),
                paymentMethods,
                offerOptions,
                MuSigProtocol.VERSION);
    }

    private static Market market(MarketChoice market) {
        return switch (market) {
            case USD -> BTC_USD;
            case EUR -> BTC_EUR;
            case XMR -> MarketRepository.getXmrBtcMarket();
        };
    }

    private static Optional<String> countryCode(MarketChoice market) {
        return switch (market) {
            case USD -> Optional.of("US");
            case EUR -> Optional.of("ES");
            case XMR -> Optional.empty();
        };
    }

    private static PriceSpec createPriceSpec(Request request) {
        return request.fixedUsdPrice().isPresent()
                ? new FixPriceSpec(PriceQuote.fromFiatPrice(request.fixedUsdPrice().getAsDouble(), "USD"))
                : new MarketPriceSpec();
    }

    private static QuoteSideAmountSpec createAmountSpec(Request request) {
        if (request.market() == MarketChoice.XMR) {
            return request.range()
                    ? new QuoteSideRangeAmountSpec(XMR_OFFER_MIN_SATS, XMR_OFFER_MAX_SATS)
                    : new QuoteSideFixedAmountSpec(XMR_OFFER_SATS);
        }
        long usdAmount = Math.multiplyExact(request.usdAmount(), FIAT_PRECISION_FACTOR);
        long rangeMin = request.rangeMin().isPresent()
                ? Math.multiplyExact(request.rangeMin().getAsLong(), FIAT_PRECISION_FACTOR)
                : usdAmount / 2;
        return request.range()
                ? new QuoteSideRangeAmountSpec(rangeMin, usdAmount)
                : new QuoteSideFixedAmountSpec(usdAmount);
    }

    // The Zelle account of the own USD offer, made as the payment account screen makes one. A second start with the
    // same data directory finds it by its name.
    static Account<? extends PaymentMethod<?>, ?> findOrAddOwnZelleAccount(AccountService accountService) {
        Optional<Account<? extends PaymentMethod<?>, ?>> existing = accountService.findAccount(OWN_ZELLE_ACCOUNT_NAME);
        if (existing.isPresent()) {
            return existing.get();
        }
        ZelleAccount account = new ZelleAccount(StringUtils.createUid(),
                System.currentTimeMillis(),
                OWN_ZELLE_ACCOUNT_NAME,
                new ZelleAccountPayload(StringUtils.createUid(), "Harness User", "harness.user@example.com"),
                KeyGeneration.generateDefaultEcKeyPair(),
                KeyType.EC,
                AccountOrigin.BISQ2_NEW);
        accountService.addPaymentAccount(account);
        log.info("Harness fixture: payment account {} added for the own offer", OWN_ZELLE_ACCOUNT_NAME);
        return account;
    }

    private static byte[] randomHash() {
        byte[] seed = new byte[32];
        RANDOM.nextBytes(seed);
        return DigestUtil.hash(seed);
    }

    static NetworkId createMakerNetworkId() {
        return createNetworkId(KeyGeneration.generateDefaultEcKeyPair());
    }

    // A made-up node: nothing listens on the port, so a message to it is not delivered
    static NetworkId createNetworkId(KeyPair keyPair) {
        Address address = Address.from("127.0.0.1", UNUSED_LOCAL_PORT);
        return new NetworkId(new AddressByTransportTypeMap(Map.of(address.getTransportType(), address)),
                new PubKey(keyPair.getPublic(), "harness-maker"));
    }

    // The data arrives as if from the network, through the listeners which the data service calls
    static void inject(ServiceProvider serviceProvider, Request request) {
        if (request.own()) {
            injectOwnOnceAProfileExists(serviceProvider, request);
            return;
        }
        NetworkId makerNetworkId = createMakerNetworkId();
        ProofOfWork proofOfWork = serviceProvider.getUserService().getUserIdentityService()
                .mintNymProofOfWork(makerNetworkId.getPubKeyHash());
        UserProfile maker = UserProfile.createNew("HarnessMaker",
                proofOfWork,
                CatHash.currentAvatarsVersion(),
                makerNetworkId,
                "",
                "");
        MuSigOffer offer = createOffer(makerNetworkId, request);
        Runnable addProfile = () -> {
            serviceProvider.getUserService().getUserProfileService()
                    .onAuthenticatedDataAdded(new DefaultAuthenticatedData(maker));
            log.info("Harness fixture: the profile of maker {} arrived", maker.getUserName());
        };
        Runnable addOffer = () -> {
            serviceProvider.getOfferService().getMuSigOfferService().getMuSigOfferbookService()
                    .onAuthenticatedDataAdded(new DefaultAuthenticatedData(new MuSigOfferMessage(offer)));
            log.info("Harness fixture: MuSig offer {} of maker {} ({} BTC, market {}, {}, malformed={}) arrived",
                    offer.getShortId(), maker.getUserName(), request.makerDirection(), offer.getMarket().getMarketCodes(),
                    offer.getAmountSpec(), request.malformed());
        };
        addInOrder(request.profileDelayMs(), addProfile, addOffer,
                CompletableFuture.delayedExecutor(request.profileDelayMs(), TimeUnit.MILLISECONDS));
    }

    // The user's profile is created in the onboarding of the scenario. My offers lists the offers of the own offers
    // store, so the offer goes there; it is not published, but arrives in the offerbook as if from the network, as the
    // user's offer does after a restart. A deactivated offer stays out of the offerbook. The account is added before
    // the offer, as My offers checks it when the row is added.
    private static void injectOwnOnceAProfileExists(ServiceProvider serviceProvider, Request request) {
        ReadOnlyObservable<UserIdentity> selectedUserIdentity =
                serviceProvider.getUserService().getUserIdentityService().getSelectedUserIdentityObservable();
        ObserveOnce.runOnceWhen(selectedUserIdentity, Objects::nonNull, userIdentity -> {
            boolean withAccount = !request.ownWithoutAccount() && request.market() == MarketChoice.USD;
            Optional<Account<? extends PaymentMethod<?>, ?>> account = !withAccount
                    ? Optional.empty()
                    : Optional.of(findOrAddOwnZelleAccount(serviceProvider.getAccountService()));
            MuSigOffer offer = createOffer(userIdentity.getUserProfile().getNetworkId(), request, account);
            MuSigOfferService muSigOfferService = serviceProvider.getOfferService().getMuSigOfferService();
            muSigOfferService.getMyMuSigOffersService().addOffer(offer);
            request.ownTriggerUsdPrice().ifPresent(usdPrice -> {
                try {
                    muSigOfferService.getTriggerPriceService().setTriggerPrice(offer,
                            PriceQuote.fromFiatPrice(usdPrice, "USD"));
                } catch (RuntimeException e) {
                    log.error("Harness fixture: the trigger price of the own offer was refused", e);
                }
            });
            if (request.ownDeactivated()) {
                muSigOfferService.getMyMuSigOffersService().deactivateOffer(offer);
                log.info("Harness fixture: own MuSig offer {} is in My offers, deactivated", offer.getShortId());
                return;
            }
            serviceProvider.getOfferService().getMuSigOfferService().getMuSigOfferbookService()
                    .onAuthenticatedDataAdded(new DefaultAuthenticatedData(new MuSigOfferMessage(offer)));
            log.info("Harness fixture: own MuSig offer {} ({} BTC, market {}, {}, account={}) arrived",
                    offer.getShortId(), request.makerDirection(), offer.getMarket().getMarketCodes(),
                    offer.getPriceSpec(), account.isPresent());
        });
    }

    // Offer and profile are separate network data. Usually the profile is known first; with a delay the offer arrives
    // first, as it can after a start, and the profile follows on the later executor.
    static void addInOrder(long profileDelayMs, Runnable addProfile, Runnable addOffer, Executor later) {
        if (profileDelayMs == 0) {
            addProfile.run();
            addOffer.run();
            return;
        }
        addOffer.run();
        later.execute(() -> {
            try {
                addProfile.run();
            } catch (RuntimeException e) {
                log.error("Harness fixture: the profile of the maker could not be added", e);
            }
        });
    }
}
