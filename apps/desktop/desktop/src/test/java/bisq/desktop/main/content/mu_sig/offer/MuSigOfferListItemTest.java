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

package bisq.desktop.main.content.mu_sig.offer;

import bisq.account.AccountService;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.locale.LocaleRepository;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.TradeTermsOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BU-34: the offer list showed a fixed "15%" deposit and threw for an offer whose maker profile was not known yet.
// BU-24: the amounts of the offer list (create-offer.md, "Amount display precision").
class MuSigOfferListItemTest {
    // 100,000.0000 per BTC: a BTC amount in satoshis gives the quote amount with four decimals, for example
    // 12,345,678 sat give 12,345.6780.
    private static final long PRICE_VALUE = 1_000_000_000L;

    private Locale previousLocale;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void useUsLocale() {
        // The formatters read the separators from LocaleRepository, which an earlier test of the JVM may have changed.
        previousLocale = LocaleRepository.getDefaultLocale();
        LocaleRepository.setDefaultLocale(Locale.US);
    }

    @AfterEach
    void restoreLocale() {
        LocaleRepository.setDefaultLocale(previousLocale);
    }

    @ParameterizedTest
    @ValueSource(strings = {"USD", "CNY"})
    void aFixedOfferShowsTheQuoteAmountWithTwoDecimalsAndTheBitcoinAmountWithEight(String quoteCurrency) {
        MuSigOfferListItem item = item(btcMarket(quoteCurrency), new BaseSideFixedAmountSpec(12_345_678L));

        assertThat(item.getQuoteAmountAsString()).isEqualTo("12345.68");
        assertThat(item.getQuoteAmountWithSymbol()).isEqualTo("12345.68 " + quoteCurrency);
        assertThat(item.getBaseAmountAsString()).isEqualTo("0.12345678");
        item.dispose();
    }

    // Each end of a range is rounded to the cent on its own, so two ends inside the same dollar stay apart.
    @ParameterizedTest
    @ValueSource(strings = {"USD", "CNY"})
    void aRangeOfferShowsBothQuoteEndsRoundedToTheCent(String quoteCurrency) {
        // 34,767.761 and 34,767.768
        MuSigOfferListItem item = item(btcMarket(quoteCurrency), new BaseSideRangeAmountSpec(34_767_761L, 34_767_768L));

        assertThat(item.getQuoteAmountAsString()).isEqualTo("34767.76 - 34767.77");
        item.dispose();
    }

    // DecimalFormat rounds an exact half cent to the even cent (HALF_EVEN), not always up.
    @Test
    void anExactHalfCentRoundsToTheEvenCent() {
        Market btcUsd = btcMarket("USD");

        MuSigOfferListItem down = item(btcUsd, new BaseSideFixedAmountSpec(1_000_125L));
        MuSigOfferListItem up = item(btcUsd, new BaseSideFixedAmountSpec(1_000_375L));

        assertThat(down.getQuoteAmountAsString()).isEqualTo("1000.12");
        assertThat(up.getQuoteAmountAsString()).isEqualTo("1000.38");
        down.dispose();
        up.dispose();
    }

    @Test
    void theDepositIsTheOneOfTheOffer() {
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new CollateralOption(0.25, 0.25)))).isEqualTo("25%");
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new CollateralOption(0.3, 0.15)))).isEqualTo("30% / 15%");
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new TradeTermsOption("terms"))))
                .isEqualTo(Res.get("data.na"));
    }

    @Test
    void aKnownMakerGivesAnItemWithTheDepositOfTheOffer() {
        MuSigOffer offer = MuSigDesktopTestTrades.takersTrade("list-item-offer").getOffer();
        UserProfile maker = mock(UserProfile.class);
        when(maker.getUserName()).thenReturn("maker");
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile(offer.getMakersUserProfileId())).thenReturn(Optional.of(maker));

        Optional<MuSigOfferListItem> item = MuSigOfferListItem.create(offer,
                mock(MarketPriceService.class, RETURNS_DEEP_STUBS),
                userProfileService,
                mock(IdentityService.class, RETURNS_DEEP_STUBS),
                mock(ReputationService.class, RETURNS_DEEP_STUBS),
                mock(AccountService.class, RETURNS_DEEP_STUBS));

        assertThat(item).isPresent();
        assertThat(item.get().getDeposit()).isEqualTo("25%");
        assertThat(item.get().getMakerUserProfile()).isSameAs(maker);
        assertThat(item.get().getMaker()).isEqualTo("maker");
        item.get().dispose();
    }

    @Test
    void anOfferOfAnUnknownMakerIsNotListedYet() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMakersUserProfileId()).thenReturn("unknown-maker");
        when(offer.getShortId()).thenReturn("abc");
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile("unknown-maker")).thenReturn(Optional.empty());

        assertThat(MuSigOfferListItem.create(offer,
                mock(MarketPriceService.class),
                userProfileService,
                mock(IdentityService.class),
                mock(ReputationService.class),
                mock(AccountService.class))).isEmpty();
    }

    private static Market btcMarket(String quoteCurrency) {
        return new Market("BTC", quoteCurrency, "Bitcoin", quoteCurrency);
    }

    private static MuSigOfferListItem item(Market market, AmountSpec amountSpec) {
        MuSigOffer offer = new MuSigOffer("amount-display-" + market.getQuoteCurrencyCode(),
                networkId(),
                Direction.SELL,
                market,
                amountSpec,
                new FixPriceSpec(PriceQuote.fromPrice(PRICE_VALUE, market)),
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK)),
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile(offer.getMakersUserProfileId()))
                .thenReturn(Optional.of(mock(UserProfile.class)));
        return MuSigOfferListItem.create(offer,
                mock(MarketPriceService.class, RETURNS_DEEP_STUBS),
                userProfileService,
                mock(IdentityService.class, RETURNS_DEEP_STUBS),
                mock(ReputationService.class, RETURNS_DEEP_STUBS),
                mock(AccountService.class, RETURNS_DEEP_STUBS)).orElseThrow();
    }

    private static NetworkId networkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9996)));
        return new NetworkId(addresses, new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "key-9996"));
    }
}
