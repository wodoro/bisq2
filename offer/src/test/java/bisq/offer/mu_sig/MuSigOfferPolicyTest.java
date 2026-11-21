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

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.offer.options.CollateralOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigOfferPolicyTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();

    private static final List<Market> NOT_BTC_FIAT_MARKETS = List.of(XMR_BTC,
            new Market("ETH", "BTC", "Ethereum", "Bitcoin"),
            new Market("BSQ", "BTC", "BSQ", "Bitcoin"),
            new Market("BTC", "USDT", "Bitcoin", "Tether USD"),
            new Market("BTC", "USDC", "Bitcoin", "USD Coin"),
            new Market("BTC", "DAI", "Bitcoin", "Dai"));

    // INV-0008-07: BETA and GA allow BTC/fiat markets only; DEV allows every market with a Bitcoin leg for tests.
    @ParameterizedTest
    @EnumSource(value = MuSigReleasePhase.class, names = {"BETA", "GA"})
    void betaAndGaAllowOnlyBtcFiatMarkets(MuSigReleasePhase phase) {
        assertThat(MuSigOfferPolicy.isMarketAllowed(BTC_USD, phase)).isTrue();
        assertThat(MuSigOfferPolicy.isMarketAllowed(new Market("BTC", "EUR", "Bitcoin", "Euro"), phase)).isTrue();
        NOT_BTC_FIAT_MARKETS.forEach(market ->
                assertThat(MuSigOfferPolicy.isMarketAllowed(market, phase)).as(market.getMarketCodes()).isFalse());
    }

    @Test
    void devAllowsEveryMarketWithABitcoinLeg() {
        assertThat(MuSigOfferPolicy.isMarketAllowed(BTC_USD, MuSigReleasePhase.DEV)).isTrue();
        NOT_BTC_FIAT_MARKETS.forEach(market ->
                assertThat(MuSigOfferPolicy.isMarketAllowed(market, MuSigReleasePhase.DEV)).as(market.getMarketCodes())
                        .isTrue());
    }

    @ParameterizedTest
    @EnumSource(MuSigReleasePhase.class)
    void marketWithoutABitcoinLegIsRefusedInEveryPhase(MuSigReleasePhase phase) {
        Market xmrUsd = new Market("XMR", "USD", "Monero", "US Dollar");
        assertThat(MuSigOfferPolicy.isMarketAllowed(xmrUsd, phase)).isFalse();
        assertThat(MuSigOfferPolicy.findRejection(offer(xmrUsd, List.of(new CollateralOption(0.25, 0.25))), phase))
                .contains(MuSigOfferPolicy.Rejection.MARKET_NOT_SUPPORTED);
    }

    @Test
    void betaAndGaRefuseAnAltcoinOfferWithATypedRejection() {
        MuSigOffer offer = offer(XMR_BTC, List.of(new CollateralOption(0.25, 0.25)));
        assertThat(MuSigOfferPolicy.findRejection(offer, MuSigReleasePhase.BETA))
                .contains(MuSigOfferPolicy.Rejection.MARKET_NOT_SUPPORTED);
        assertThat(MuSigOfferPolicy.findRejection(offer, MuSigReleasePhase.GA))
                .contains(MuSigOfferPolicy.Rejection.MARKET_NOT_SUPPORTED);
        assertThat(MuSigOfferPolicy.findRejection(offer, MuSigReleasePhase.DEV)).isEmpty();
    }

    // INV-0008-04: BETA accepts exactly 25%.
    @ParameterizedTest
    @ValueSource(doubles = {0.0, 0.01, 0.2499, 0.2501, 0.3, 0.5})
    void betaRefusesEveryFractionButTwentyFivePercent(double fraction) {
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(fraction, fraction), MuSigReleasePhase.BETA))
                .isFalse();
    }

    // INV-0008-04: GA accepts [25%, 50%] in whole basis points; DEV keeps the GA range.
    @ParameterizedTest
    @EnumSource(value = MuSigReleasePhase.class, names = {"DEV", "GA"})
    void gaRangeIsTwentyFiveToFiftyPercentInWholeBasisPoints(MuSigReleasePhase phase) {
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.25, 0.25), phase)).isTrue();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.3333, 0.3333), phase)).isTrue();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.5, 0.5), phase)).isTrue();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.2499, 0.2499), phase)).isFalse();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.5001, 0.5001), phase)).isFalse();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.01, 0.01), phase)).isFalse();
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.25005, 0.25005), phase)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(MuSigReleasePhase.class)
    void asymmetricDepositsAreRefusedInEveryPhase(MuSigReleasePhase phase) {
        assertThat(MuSigOfferPolicy.isDepositAllowed(new CollateralOption(0.25, 0.3), phase)).isFalse();
    }

    // INV-0008-04: a 25% offer is accepted by a BETA and a GA client alike.
    @Test
    void twentyFivePercentOffersAreAcceptedAcrossPhases() {
        MuSigOffer offer = offer(BTC_USD, List.of(new CollateralOption(0.25, 0.25)));
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(MuSigOfferPolicy.findRejection(offer, phase)).isEmpty();
        }
    }

    // INV-0008-04: a 1% offer still parses (CollateralOption accepts [0, 1]) but is refused.
    @Test
    void onePercentOfferParsesButIsRefused() throws UnresolvableProtobufException {
        CollateralOption parsed = CollateralOption.fromProto(new CollateralOption(0.01, 0.01).toProto(false)
                .getCollateralOption());
        MuSigOffer offer = offer(BTC_USD, List.of(parsed));
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(MuSigOfferPolicy.findRejection(offer, phase))
                    .isEqualTo(Optional.of(MuSigOfferPolicy.Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED));
        }
    }

    @Test
    void offerWithoutCollateralOptionIsRefused() {
        assertThat(MuSigOfferPolicy.findRejection(offer(BTC_USD, List.of()), MuSigReleasePhase.GA))
                .contains(MuSigOfferPolicy.Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED);
    }

    @Test
    void validateThrowsTheTypedException() {
        MuSigOffer offer = offer(BTC_USD, List.of(new CollateralOption(0.01, 0.01)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MuSigOfferPolicy.validate(offer))
                .isInstanceOf(MuSigOfferPolicyException.class)
                .extracting(e -> ((MuSigOfferPolicyException) e).getRejection())
                .isEqualTo(MuSigOfferPolicy.Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED);
    }

    private static MuSigOffer offer(Market market, List<CollateralOption> options) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        when(offer.getMarket()).thenReturn(market);
        when(offer.getOfferOptions()).thenAnswer(invocation -> List.copyOf(options));
        return offer;
    }
}
