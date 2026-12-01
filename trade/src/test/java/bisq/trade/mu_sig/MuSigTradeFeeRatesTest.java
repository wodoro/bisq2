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

package bisq.trade.mu_sig;

import bisq.offer.Direction;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// bisq-musig ADR-0003 D2 and D7: the agreed fee rates are stored with the trade, and every later step reads them from
// there
class MuSigTradeFeeRatesTest {
    @Test
    void theAgreedRatesSurviveARestart() throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        trade.setAgreedFeeRates(new Rates(1_200, 1_000));

        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        MuSigTrade restored = MuSigTrade.fromProto(proto);

        assertThat(proto.getMuSigTrade().getAgreedDepositTxFeeRate()).isEqualTo(1_200);
        assertThat(proto.getMuSigTrade().getAgreedPreparedTxFeeRate()).isEqualTo(1_000);
        assertThat(restored.getAgreedFeeRates()).contains(new Rates(1_200, 1_000));
        assertThat(restored.getFeeRates()).isEqualTo(new Rates(1_200, 1_000));
    }

    // A trade stored before the agreement existed was set up with the constant rates, so its later steps use them
    @Test
    void aTradeWithoutAgreedRatesUsesTheConstantRatesOfItsSetup() throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        assertThat(proto.getMuSigTrade().hasAgreedDepositTxFeeRate()).isFalse();
        assertThat(proto.getMuSigTrade().hasAgreedPreparedTxFeeRate()).isFalse();

        MuSigTrade restored = MuSigTrade.fromProto(proto);

        assertThat(restored.getAgreedFeeRates()).isEmpty();
        assertThat(restored.getFeeRates()).isEqualTo(new Rates(MuSigFeeRateProvider.getDepositTxFeeRate(),
                MuSigFeeRateProvider.getPreparedTxFeeRate()));
    }

    // The two fields are written together. A store with one of them, or with a rate which is not positive, is damaged.
    // The trade still loads, so that it stays visible, but every step which reads its rates fails instead of using the
    // constants, also after the trade was written again
    @ParameterizedTest(name = "{0}")
    @MethodSource("damagedStores")
    void aStoredTradeWithDamagedRatesFailsEveryReaderOfItsRates(String name, bisq.trade.protobuf.Trade damaged)
            throws Exception {
        MuSigTrade loaded = MuSigTrade.fromProto(damaged);
        MuSigTrade writtenAgain = MuSigTrade.fromProto(loaded.toProto(false));

        for (MuSigTrade restored : List.of(loaded, writtenAgain)) {
            assertThat(restored.getAgreedFeeRates()).isEmpty();
            assertThatThrownBy(restored::getFeeRates).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> restored.setAgreedFeeRates(new Rates(1_200, 1_000)))
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(loaded.toProto(false).getMuSigTrade()).isEqualTo(damaged.getMuSigTrade());
    }

    static Stream<Arguments> damagedStores() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        return Stream.of(
                Arguments.of("one rate only", proto.toBuilder()
                        .setMuSigTrade(proto.getMuSigTrade().toBuilder().setAgreedPreparedTxFeeRate(1_000))
                        .build()),
                Arguments.of("a rate of zero", proto.toBuilder()
                        .setMuSigTrade(proto.getMuSigTrade().toBuilder()
                                .setAgreedDepositTxFeeRate(0)
                                .setAgreedPreparedTxFeeRate(1_000))
                        .build()));
    }

    // Write-once: a retried step sets the same rates again, never other ones
    @Test
    void theAgreedRatesAreSetOnce() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        trade.setAgreedFeeRates(new Rates(1_200, 1_000));

        trade.setAgreedFeeRates(new Rates(1_200, 1_000));

        assertThatThrownBy(() -> trade.setAgreedFeeRates(new Rates(1_200, 1_001)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(trade.getAgreedFeeRates()).contains(new Rates(1_200, 1_000));
    }

    @Test
    void ratesOutsideTheBoundsAreNotStored() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);

        assertThatThrownBy(() -> trade.setAgreedFeeRates(new Rates(249, 1_000)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> trade.setAgreedFeeRates(new Rates(1_000, 250_001)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(trade.getAgreedFeeRates()).isEmpty();
    }
}
