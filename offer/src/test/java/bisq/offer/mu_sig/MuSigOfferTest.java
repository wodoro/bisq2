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

package bisq.offer.mu_sig;

import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.util.StringUtils;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which side of a MuSig offer carries the Bitcoin main-chain method and which carries the methods the taker selects
 * from, and the Bitcoin-side roles of maker and taker (create-offer.md, "Direction"; BT-29).
 */
class MuSigOfferTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final PaymentMethod<?> ZELLE = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
    private static final PaymentMethod<?> STRIKE = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.STRIKE);
    private static final PaymentMethod<?> XMR = new CryptoPaymentMethod("XMR");

    @Test
    void btcFiatOfferCarriesTheBitcoinMethodOnTheBaseSide() {
        MuSigOffer offer = offer(BTC_USD, Direction.SELL, List.of(ZELLE, STRIKE));

        assertIsSingleBitcoinMainChainSpec(offer.getBaseSidePaymentMethodSpecs());
        assertThat(methodsOf(offer.getQuoteSidePaymentMethodSpecs())).containsExactlyInAnyOrder(ZELLE, STRIKE);
    }

    @Test
    void altcoinOfferCarriesTheBitcoinMethodOnTheQuoteSide() {
        MuSigOffer offer = offer(XMR_BTC, Direction.SELL, List.of(XMR));

        assertThat(methodsOf(offer.getBaseSidePaymentMethodSpecs())).containsExactly(XMR);
        assertIsSingleBitcoinMainChainSpec(offer.getQuoteSidePaymentMethodSpecs());
    }

    // The maker who buys XMR pays with Bitcoin: the stored direction is SELL from the Bitcoin side, so the maker is the
    // Bitcoin seller, who locks the trade amount plus the seller deposit (INV-0007-08), and the taker is the Bitcoin
    // buyer.
    @Test
    void makerWhoBuysTheAltcoinIsTheBitcoinSeller() {
        Direction offerDirection = Direction.displayDirectionToOfferDirection(Direction.BUY, XMR_BTC);
        MuSigOffer offer = offer(XMR_BTC, offerDirection, List.of(XMR));

        assertThat(offerDirection).isEqualTo(Direction.SELL);
        assertThat(offer.getMakersDirection().isBuy()).isFalse();
        assertThat(offer.getTakersDirection().isBuy()).isTrue();
        assertThat(offer.getDisplayDirection()).isEqualTo(Direction.BUY);
        assertThat(offer.getTakersDisplayDirection()).isEqualTo(Direction.SELL);
    }

    @Test
    void makerWhoSellsTheAltcoinIsTheBitcoinBuyer() {
        Direction offerDirection = Direction.displayDirectionToOfferDirection(Direction.SELL, XMR_BTC);
        MuSigOffer offer = offer(XMR_BTC, offerDirection, List.of(XMR));

        assertThat(offerDirection).isEqualTo(Direction.BUY);
        assertThat(offer.getMakersDirection().isBuy()).isTrue();
        assertThat(offer.getTakersDirection().isBuy()).isFalse();
        assertThat(offer.getDisplayDirection()).isEqualTo(Direction.SELL);
        assertThat(offer.getTakersDisplayDirection()).isEqualTo(Direction.BUY);
    }

    @Test
    void btcFiatDisplayDirectionEqualsTheOfferDirection() {
        for (Direction displayDirection : Direction.values()) {
            Direction offerDirection = Direction.displayDirectionToOfferDirection(displayDirection, BTC_USD);
            MuSigOffer offer = offer(BTC_USD, offerDirection, List.of(ZELLE));

            assertThat(offerDirection).isEqualTo(displayDirection);
            assertThat(offer.getDisplayDirection()).isEqualTo(displayDirection);
            assertThat(offer.getMakersDirection()).isEqualTo(displayDirection);
            assertThat(offer.getTakersDirection()).isEqualTo(displayDirection.mirror());
        }
    }

    @Test
    void sideHelpersSelectTheListsByMarketOnARealOffer() {
        MuSigOffer btcUsd = offer(BTC_USD, Direction.SELL, List.of(ZELLE));
        MuSigOffer xmrBtc = offer(XMR_BTC, Direction.SELL, List.of(XMR));

        assertThat(MuSigOffer.takerSidePaymentMethodSpecs(btcUsd)).isEqualTo(btcUsd.getQuoteSidePaymentMethodSpecs());
        assertThat(MuSigOffer.bitcoinSidePaymentMethodSpecs(btcUsd)).isEqualTo(btcUsd.getBaseSidePaymentMethodSpecs());
        assertThat(MuSigOffer.takerSidePaymentMethodSpecs(xmrBtc)).isEqualTo(xmrBtc.getBaseSidePaymentMethodSpecs());
        assertThat(MuSigOffer.bitcoinSidePaymentMethodSpecs(xmrBtc)).isEqualTo(xmrBtc.getQuoteSidePaymentMethodSpecs());
        assertIsSingleBitcoinMainChainSpec(MuSigOffer.bitcoinSidePaymentMethodSpecs(xmrBtc));
    }

    // Many tests mock MuSigOffer and stub only the market and the two list getters. The helpers are static so that
    // such a mock keeps working: Mockito does not intercept a static method, which reads the stubbed getters.
    @Test
    void sideHelpersWorkOnAMockStubbedOnlyWithMarketAndListGetters() {
        List<PaymentMethodSpec<?>> base = offer(XMR_BTC, Direction.SELL, List.of(XMR)).getBaseSidePaymentMethodSpecs();
        List<PaymentMethodSpec<?>> quote = offer(XMR_BTC, Direction.SELL, List.of(XMR)).getQuoteSidePaymentMethodSpecs();
        MuSigOffer mock = mock(MuSigOffer.class);
        when(mock.getMarket()).thenReturn(XMR_BTC);
        when(mock.getBaseSidePaymentMethodSpecs()).thenReturn(base);
        when(mock.getQuoteSidePaymentMethodSpecs()).thenReturn(quote);

        assertThat(MuSigOffer.takerSidePaymentMethodSpecs(mock)).isEqualTo(base);
        assertThat(MuSigOffer.bitcoinSidePaymentMethodSpecs(mock)).isEqualTo(quote);

        when(mock.getMarket()).thenReturn(BTC_USD);
        assertThat(MuSigOffer.takerSidePaymentMethodSpecs(mock)).isEqualTo(quote);
        assertThat(MuSigOffer.bitcoinSidePaymentMethodSpecs(mock)).isEqualTo(base);
    }

    static MuSigOffer offer(Market market, Direction direction, List<PaymentMethod<?>> paymentMethods) {
        return new MuSigOffer(StringUtils.createUid(),
                createNetworkId(),
                direction,
                market,
                new BaseSideFixedAmountSpec(1_000_000L),
                new MarketPriceSpec(),
                paymentMethods,
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
    }

    private static void assertIsSingleBitcoinMainChainSpec(List<PaymentMethodSpec<?>> specs) {
        assertThat(specs).hasSize(1);
        assertThat(specs.get(0).getPaymentMethod().getPaymentRail()).isEqualTo(BitcoinPaymentRail.MAIN_CHAIN);
    }

    private static List<PaymentMethod<?>> methodsOf(List<PaymentMethodSpec<?>> specs) {
        return specs.stream().<PaymentMethod<?>>map(PaymentMethodSpec::getPaymentMethod).toList();
    }

    private static NetworkId createNetworkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 8888)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "test-key");
        return new NetworkId(addresses, pubKey);
    }
}
