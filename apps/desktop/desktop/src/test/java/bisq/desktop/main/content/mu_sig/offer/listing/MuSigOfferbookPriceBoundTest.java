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

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.account.AccountService;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProvider;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceRequestService;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TorAddress;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.common.observable.map.ReadOnlyObservableMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferUtil;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.mu_sig.MuSigService;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.settings.SettingsService;
import bisq.settings.SettingsStore;
import bisq.user.UserService;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationService;
import javafx.collections.ListChangeListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-23#1: the offerbook lists no offer of another user whose price is outside the bound of take-offer.md ("Price"),
// as the take would refuse it. The user's own offers are always listed. Without a market price the bound is not
// decided and does not hide an offer. The market list counts the listed offers. BT-23#2: the own offers outside the
// bound carry a marker.
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigOfferbookPriceBoundTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");

    private final FakeMarketPriceService marketPriceService = new FakeMarketPriceService();
    private final ObservableSet<MuSigOffer> offers = new ObservableSet<>();
    private final Set<NetworkId> ownNetworkIds = new HashSet<>();
    // Identities of the user which are retired: found by findAnyIdentityById only
    private final Set<NetworkId> retiredNetworkIds = new HashSet<>();
    private final Set<String> ownUserProfileIds = new HashSet<>();
    private MuSigOfferbookController controller;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void activateTheOfferbookOnBtcUsd() {
        setMarketPrice(100_000);
        controller = controller();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.onActivate();
            controller.onSelectMarketType(MarketType.FIAT);
            controller.onSelectMarketItem(marketItem(BTC_USD));
            controller.getModel().getSelectedMuSigOffersFilter().set(MuSigFilters.MuSigOffersFilter.ALL);
        });
    }

    @AfterEach
    void deactivate() {
        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);
    }

    @Test
    void anOfferInsideTheBoundAndAtItsEdgesIsListedAndOneTickOutsideIsNot() {
        MuSigOffer atMarket = addForeignOffer("at-market", Direction.SELL, fixedUsd(100_000));
        MuSigOffer atUpperEdge = addForeignOffer("at-upper-edge", Direction.SELL, fixedUsd(150_000));
        MuSigOffer aboveUpperEdge = addForeignOffer("above-upper-edge", Direction.SELL,
                new FixPriceSpec(PriceQuote.fromPrice(PriceQuote.fromFiatPrice(150_000, "USD").getValue() + 1, BTC_USD)));
        MuSigOffer atLowerEdge = addForeignOffer("at-lower-edge", Direction.SELL, fixedUsd(90_000));
        MuSigOffer belowLowerEdge = addForeignOffer("below-lower-edge", Direction.SELL,
                new FixPriceSpec(PriceQuote.fromPrice(PriceQuote.fromFiatPrice(90_000, "USD").getValue() - 1, BTC_USD)));

        assertThat(visibleOfferIds()).containsExactlyInAnyOrder(atMarket.getId(), atUpperEdge.getId(), atLowerEdge.getId())
                .doesNotContain(aboveUpperEdge.getId(), belowLowerEdge.getId());
    }

    @Test
    void aFloatingOfferOutsideTheBoundIsNeverListed() {
        MuSigOffer floatInside = addForeignOffer("float-0.5", Direction.SELL, new FloatPriceSpec(0.5));
        addForeignOffer("float-0.6", Direction.SELL, new FloatPriceSpec(0.6));

        assertThat(visibleOfferIds()).containsExactly(floatInside.getId());

        setMarketPriceOnFxThread(10_000);
        assertThat(visibleOfferIds()).containsExactly(floatInside.getId());
    }

    @Test
    void anOfferIsListedAgainWhenTheMarketPriceComesCloserAndHiddenWhenItMovesAway() {
        MuSigOffer offer = addForeignOffer("fixed-200000", Direction.SELL, fixedUsd(200_000));
        assertThat(visibleOfferIds()).isEmpty();
        assertThat(numOffersOfTheMarketList()).isZero();

        setMarketPriceOnFxThread(140_000);
        assertThat(visibleOfferIds()).containsExactly(offer.getId());
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);

        setMarketPriceOnFxThread(100_000);
        assertThat(visibleOfferIds()).isEmpty();
        assertThat(numOffersOfTheMarketList()).isZero();
    }

    @Test
    void theUsersOwnOfferOutsideTheBoundIsListed() {
        MuSigOffer own = addOwnOffer("own-200000", Direction.SELL, fixedUsd(200_000));
        addForeignOffer("foreign-200000", Direction.SELL, fixedUsd(200_000));

        assertThat(visibleOfferIds()).containsExactly(own.getId());
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
    }

    // The take refuses an offer of any own identity (OWN_OFFER), so such an offer is never hidden by the bound. Only
    // an active identity gets the marker, as the list item counts only those as the user's offers.
    @Test
    void anOutOfBoundOfferOfARetiredOwnIdentityIsListedWithoutMarker() {
        NetworkId retired = networkId();
        retiredNetworkIds.add(retired);
        MuSigOffer offer = addOffer(offer("retired-200000", Direction.SELL, fixedUsd(200_000), retired));

        assertThat(visibleOfferIds()).containsExactly(offer.getId());
        assertThat(markedOfferIds()).isEmpty();
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
    }

    // The identity got new addresses when the user added a transport; the offer keeps the network ID of its creation.
    // The same key makes it the user's offer, so the bound does not hide it from its maker.
    @Test
    void anOwnOfferWhoseNetworkIdHasEarlierAddressesIsListed() {
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "key-9996");
        NetworkId withEarlierAddresses = new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9996))), pubKey);
        NetworkId withCurrentAddresses = new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9996),
                TransportType.TOR, new TorAddress("a".repeat(56) + ".onion", 1000))), pubKey);
        assertThat(withCurrentAddresses).isNotEqualTo(withEarlierAddresses);
        ownNetworkIds.add(withCurrentAddresses);

        MuSigOffer offer = addOffer(offer("own-200000", Direction.SELL, fixedUsd(200_000), withEarlierAddresses));

        assertThat(visibleOfferIds()).containsExactly(offer.getId());
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
        // The row agrees with the listing and the take: the user's offer, with the marker and no take button
        assertThat(markedOfferIds()).containsExactly(offer.getId());
        assertThat(isMyOffer(offer.getId())).isTrue();
    }

    // The bound is not decided without a market price; the take fails closed then (NO_MARKET_PRICE)
    @Test
    void withoutAMarketPriceTheBoundHidesNoFixedPriceOffer() {
        MuSigOffer offer = addForeignOffer("fixed-200000", Direction.SELL, fixedUsd(200_000));
        assertThat(visibleOfferIds()).isEmpty();

        JavaFxToolkitExtension.runOnFxThread(marketPriceService.marketPriceByMarket::clear);
        assertThat(visibleOfferIds()).containsExactly(offer.getId());
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
    }

    // A persisted price of a node which was offline can be far from the market; it leaves the bound undecided
    @Test
    void aMarketPriceOlderThanTwelveHoursHidesNoOffer() {
        MuSigOffer offer = addForeignOffer("fixed-200000", Direction.SELL, fixedUsd(200_000));
        assertThat(visibleOfferIds()).isEmpty();

        long thirteenHoursAgo = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(13);
        JavaFxToolkitExtension.runOnFxThread(() -> setMarketPrice(100_000, thirteenHoursAgo));

        assertThat(visibleOfferIds()).containsExactly(offer.getId());
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
    }

    // The offerbook counts the offers for the market items it shows; a replaced item keeps no observer
    @Test
    void aMarketItemWhichANewActivationReplacesNoLongerCountsOffers() {
        MuSigMarketItem replacedItem = marketItem(BTC_USD);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.onDeactivate();
            controller.onActivate();
        });
        assertThat(marketItem(BTC_USD)).isNotSameAs(replacedItem);

        addForeignOffer("at-market", Direction.SELL, fixedUsd(100_000));

        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
        long[] numOffersOfTheReplacedItem = new long[1];
        JavaFxToolkitExtension.runOnFxThread(() -> numOffersOfTheReplacedItem[0] = replacedItem.getNumOffers().get());
        assertThat(numOffersOfTheReplacedItem[0]).isZero();
    }

    // The count observes the offers only while the offerbook is shown
    @Test
    void aDeactivatedOfferbookNoLongerCountsOffers() {
        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);

        addForeignOffer("at-market", Direction.SELL, fixedUsd(100_000));
        assertThat(numOffersOfTheMarketList()).isZero();

        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        assertThat(numOffersOfTheMarketList()).isEqualTo(1);
    }

    // The market filter reads the counts, so the counts must follow the market price before the market list is filtered
    @Test
    void withTheWithOffersFilterAMarketIsShownAsSoonAsAMarketPriceMoveListsItsOffer() {
        addForeignOffer("fixed-200000", Direction.SELL, fixedUsd(200_000));
        JavaFxToolkitExtension.runOnFxThread(() ->
                controller.getModel().getSelectedMarketsFilter().set(MuSigFilters.MarketFilter.WITH_OFFERS));
        assertThat(filteredMarkets()).doesNotContain(BTC_USD);

        setMarketPriceOnFxThread(140_000);

        assertThat(filteredMarkets()).contains(BTC_USD);
    }

    // A refilter replaces the table rows and resets the selection, so a market price update which hides or lists no
    // offer must not refilter
    @Test
    void aMarketPriceUpdateWhichChangesNoListedOfferKeepsTheTableRows() {
        addForeignOffer("at-market", Direction.SELL, fixedUsd(100_000));
        int[] changes = new int[1];
        ListChangeListener<MuSigOfferListItem> listener = change -> changes[0]++;
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMuSigOfferListItems().addListener(listener));

        setMarketPriceOnFxThread(101_000);
        assertThat(changes[0]).isZero();

        // 100,000 is more than 10% below 120,000
        setMarketPriceOnFxThread(120_000);
        assertThat(changes[0]).isPositive();
        assertThat(visibleOfferIds()).isEmpty();
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMuSigOfferListItems().removeListener(listener));
    }

    // The refilter follows the hidden offers of the shown market only
    @Test
    void aBoundCrossingInAMarketWhichIsNotShownKeepsTheTableRows() {
        addForeignOffer("at-market", Direction.SELL, fixedUsd(100_000));
        addOffer(offer("eur-100000", Direction.SELL, new FixPriceSpec(PriceQuote.fromFiatPrice(100_000, "EUR")),
                networkId(), BTC_EUR, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA)));
        JavaFxToolkitExtension.runOnFxThread(() -> setMarketPrice(BTC_EUR, 100_000, System.currentTimeMillis()));
        int[] changes = new int[1];
        ListChangeListener<MuSigOfferListItem> listener = change -> changes[0]++;
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMuSigOfferListItems().addListener(listener));

        // 100,000 is more than 10% below 120,000
        JavaFxToolkitExtension.runOnFxThread(() -> setMarketPrice(BTC_EUR, 120_000, System.currentTimeMillis()));

        assertThat(changes[0]).isZero();
        assertThat(visibleOfferIds()).containsExactly("at-market");
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMuSigOfferListItems().removeListener(listener));
    }

    @Test
    void theBoundComposesWithTheOfferFilters() {
        MuSigOffer foreignSellInside = addForeignOffer("foreign-sell-inside", Direction.SELL, fixedUsd(100_000));
        MuSigOffer foreignBuyInside = addForeignOffer("foreign-buy-inside", Direction.BUY, fixedUsd(100_000));
        addForeignOffer("foreign-sell-outside", Direction.SELL, fixedUsd(200_000));
        addForeignOffer("foreign-buy-outside", Direction.BUY, fixedUsd(200_000));
        MuSigOffer ownSellOutside = addOwnOffer("own-sell-outside", Direction.SELL, fixedUsd(200_000));
        MuSigOffer ownBuyInside = addOwnOffer("own-buy-inside", Direction.BUY, fixedUsd(100_000));

        assertThat(visibleOfferIds(MuSigFilters.MuSigOffersFilter.ALL)).containsExactlyInAnyOrder(
                foreignSellInside.getId(), foreignBuyInside.getId(), ownSellOutside.getId(), ownBuyInside.getId());
        assertThat(visibleOfferIds(MuSigFilters.MuSigOffersFilter.SELL)).containsExactlyInAnyOrder(
                foreignSellInside.getId(), ownSellOutside.getId());
        assertThat(visibleOfferIds(MuSigFilters.MuSigOffersFilter.BUY)).containsExactlyInAnyOrder(
                foreignBuyInside.getId(), ownBuyInside.getId());
        assertThat(visibleOfferIds(MuSigFilters.MuSigOffersFilter.MINE)).containsExactlyInAnyOrder(
                ownSellOutside.getId(), ownBuyInside.getId());
        // The market list counts the offers of every filter of the table
        assertThat(numOffersOfTheMarketList()).isEqualTo(4);
    }

    // BT-23#2: the maker sees which of their offers others cannot see; the marker follows the market price
    @Test
    void theUsersOwnOfferOutsideTheBoundIsMarkedWhileTheMarketPriceIsFarFromIt() {
        addOwnOffer("own-200000", Direction.SELL, fixedUsd(200_000));
        addOwnOffer("own-100000", Direction.SELL, fixedUsd(100_000));
        addForeignOffer("foreign-140000", Direction.SELL, fixedUsd(140_000));

        assertThat(markedOfferIds()).containsExactly("own-200000");

        // +42.9% and -28.6%
        setMarketPriceOnFxThread(140_000);
        assertThat(markedOfferIds()).containsExactly("own-100000");
    }

    @Test
    void theMarkerTextSaysWhatTheClientsOfOtherUsersDoAndNamesTheBound() {
        String text = MuSigOfferUtil.getPriceOutsideBoundTooltip();

        // The maker validator does not check the bound, so the text promises only what the taking clients do
        assertThat(text).isEqualTo(Res.get("muSig.offer.listing.priceOutsideBounds", "10%", "50%"))
                .contains("more than 10% below", "more than 50% above")
                .contains("hide this offer and refuse to take it", "a modified or older client can still take the offer")
                .doesNotContain("cannot see or take", "{", "}", "''");
    }

    private boolean isMyOffer(String offerId) {
        boolean[] isMyOffer = new boolean[1];
        JavaFxToolkitExtension.runOnFxThread(() -> isMyOffer[0] = controller.getModel().getMuSigOfferListItems().stream()
                .filter(item -> item.getOffer().getId().equals(offerId))
                .findFirst()
                .orElseThrow()
                .isMyOffer());
        return isMyOffer[0];
    }

    private List<String> markedOfferIds() {
        List<String> ids = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getMuSigOfferListItems().stream()
                .filter(item -> item.getOwnOfferPriceOutsideBound().get())
                .map(item -> item.getOffer().getId())
                .forEach(ids::add));
        return ids;
    }

    private MuSigOffer addForeignOffer(String id, Direction direction, PriceSpec priceSpec) {
        return addOffer(offer(id, direction, priceSpec, networkId()));
    }

    private MuSigOffer addOwnOffer(String id, Direction direction, PriceSpec priceSpec) {
        NetworkId networkId = networkId();
        ownNetworkIds.add(networkId);
        MuSigOffer offer = offer(id, direction, priceSpec, networkId);
        ownUserProfileIds.add(offer.getMakersUserProfileId());
        return addOffer(offer);
    }

    private MuSigOffer addOffer(MuSigOffer offer) {
        JavaFxToolkitExtension.runOnFxThread(() -> offers.add(offer));
        return offer;
    }

    private List<String> visibleOfferIds(MuSigFilters.MuSigOffersFilter filter) {
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getSelectedMuSigOffersFilter().set(filter));
        return visibleOfferIds();
    }

    private List<String> visibleOfferIds() {
        List<String> ids = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMuSigOfferListItems().stream()
                .map(MuSigOfferListItem::getOffer)
                .map(MuSigOffer::getId)
                .forEach(ids::add));
        return ids;
    }

    private long numOffersOfTheMarketList() {
        long[] numOffers = new long[1];
        JavaFxToolkitExtension.runOnFxThread(() -> numOffers[0] = marketItem(BTC_USD).getNumOffers().get());
        return numOffers[0];
    }

    private List<Market> filteredMarkets() {
        List<Market> markets = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> controller.getModel().getFilteredMarketItems().stream()
                .map(MuSigMarketItem::getMarket)
                .forEach(markets::add));
        return markets;
    }

    private MuSigMarketItem marketItem(Market market) {
        return controller.getModel().getMarketItems().stream()
                .filter(item -> item.getMarket().equals(market))
                .findAny()
                .orElseThrow();
    }

    private void setMarketPriceOnFxThread(double usd) {
        JavaFxToolkitExtension.runOnFxThread(() -> setMarketPrice(usd));
    }

    private void setMarketPrice(double usd) {
        setMarketPrice(usd, System.currentTimeMillis());
    }

    private void setMarketPrice(double usd, long timestamp) {
        setMarketPrice(BTC_USD, usd, timestamp);
    }

    private void setMarketPrice(Market market, double price, long timestamp) {
        marketPriceService.marketPriceByMarket.put(market,
                new MarketPrice(PriceQuote.fromFiatPrice(price, market.getQuoteCurrencyCode()),
                        timestamp,
                        new MarketPriceProviderInfo(MarketPriceProvider.BISQAGGREGATE)));
    }

    private static FixPriceSpec fixedUsd(double usd) {
        return new FixPriceSpec(PriceQuote.fromFiatPrice(usd, "USD"));
    }

    private static MuSigOffer offer(String id, Direction direction, PriceSpec priceSpec, NetworkId makerNetworkId) {
        return offer(id, direction, priceSpec, makerNetworkId, BTC_USD, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE));
    }

    private static MuSigOffer offer(String id,
                                    Direction direction,
                                    PriceSpec priceSpec,
                                    NetworkId makerNetworkId,
                                    Market market,
                                    FiatPaymentMethod paymentMethod) {
        return new MuSigOffer(id,
                makerNetworkId,
                direction,
                market,
                new BaseSideFixedAmountSpec(1_000_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
    }

    private static NetworkId networkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9996)));
        return new NetworkId(addresses, new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "key-9996"));
    }

    private MuSigOfferbookController controller() {
        MuSigService muSigService = mock(MuSigService.class);
        when(muSigService.getObservableOffers()).thenReturn(offers);
        when(muSigService.getOffers()).thenAnswer(invocation -> new HashSet<>(offers.getUnmodifiableSet()));
        when(muSigService.getSelectedMuSigOffer()).thenReturn(new Observable<>());
        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        when(bondedRolesService.getMarketPriceService()).thenReturn(marketPriceService);
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.getUserProfileById()).thenReturn(new ObservableHashMap<>());
        when(userProfileService.getIgnoredUserProfileIds()).thenReturn(new ObservableSet<>());
        when(userProfileService.findUserProfile(any())).thenAnswer(invocation -> {
            UserProfile maker = mock(UserProfile.class);
            when(maker.getId()).thenReturn(invocation.getArgument(0));
            when(maker.getUserName()).thenReturn("maker");
            return Optional.of(maker);
        });
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.getMyUserProfileIds()).thenReturn(ownUserProfileIds);
        UserService userService = mock(UserService.class);
        when(userService.getUserProfileService()).thenReturn(userProfileService);
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
        when(userService.getReputationService()).thenReturn(mock(ReputationService.class, RETURNS_DEEP_STUBS));
        IdentityService identityService = mock(IdentityService.class);
        when(identityService.findAnyIdentityById(any())).thenAnswer(invocation ->
                Stream.concat(ownNetworkIds.stream(), retiredNetworkIds.stream())
                        .anyMatch(networkId -> networkId.getId().equals(invocation.<String>getArgument(0)))
                        ? Optional.of(mock(Identity.class))
                        : Optional.empty());
        when(identityService.findActiveIdentityById(any())).thenAnswer(invocation ->
                ownNetworkIds.stream().anyMatch(networkId -> networkId.getId().equals(invocation.<String>getArgument(0)))
                        ? Optional.of(mock(Identity.class))
                        : Optional.empty());
        when(identityService.findActiveIdentity(any(NetworkId.class))).thenAnswer(invocation ->
                ownNetworkIds.contains(invocation.<NetworkId>getArgument(0))
                        ? Optional.of(mock(Identity.class))
                        : Optional.empty());
        SettingsService settingsService = settingsService();
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        when(serviceProvider.getBondedRolesService()).thenReturn(bondedRolesService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getIdentityService()).thenReturn(identityService);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getAccountService()).thenReturn(mock(AccountService.class, RETURNS_DEEP_STUBS));
        MuSigOfferbookController[] controller = new MuSigOfferbookController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new MuSigOfferbookController(serviceProvider));
        return controller[0];
    }

    @SuppressWarnings("unchecked")
    private static SettingsService settingsService() {
        Persistence<SettingsStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.SETTINGS), any(PersistableStore.class)))
                .thenReturn((Persistence) persistence);
        SettingsService settingsService = new SettingsService(persistenceService);
        settingsService.initialize().join();
        return settingsService;
    }

    private static final class FakeMarketPriceService implements MarketPriceService {
        private final ObservableHashMap<Market, MarketPrice> marketPriceByMarket = new ObservableHashMap<>();
        private final Observable<Market> selectedMarket = new Observable<>();

        @Override
        public void setSelectedMarket(Market market) {
            selectedMarket.set(market);
        }

        @Override
        public ReadOnlyObservable<Market> getSelectedMarket() {
            return selectedMarket;
        }

        @Override
        public Optional<MarketPrice> findMarketPrice(Market market) {
            return Optional.ofNullable(marketPriceByMarket.get(market));
        }

        @Override
        public Optional<PriceQuote> findMarketPriceQuote(Market market) {
            return findMarketPrice(market).map(MarketPrice::getPriceQuote);
        }

        @Override
        public PriceQuote getMarketPriceQuoteOrThrow(Market market) {
            return findMarketPriceQuote(market).orElseThrow();
        }

        @Override
        public ReadOnlyObservableMap<Market, MarketPrice> getMarketPriceByCurrencyMap() {
            return marketPriceByMarket;
        }

        @Override
        public boolean hasMarketPrice(Market market) {
            return marketPriceByMarket.containsKey(market);
        }

        @Override
        public Optional<MarketPriceRequestService> getMarketPriceRequestService() {
            return Optional.empty();
        }

        @Override
        public Optional<AuthorizedBondedRole> getMarketPriceProvidingOracle() {
            return Optional.empty();
        }
    }
}
