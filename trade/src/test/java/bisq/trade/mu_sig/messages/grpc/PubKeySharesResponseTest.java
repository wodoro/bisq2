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

package bisq.trade.mu_sig.messages.grpc;

import bisq.offer.Direction;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.protobuf.FeeRateBounds;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// The taker checks message B against the ranges its daemon gave in InitTrade. The stored response keeps them, so that
// the check also holds after a restart between A and B
class PubKeySharesResponseTest {
    @Test
    void theTakersRangesSurviveTheStore() throws Exception {
        PubKeySharesResponse response = PubKeySharesResponse.fromProto(base()
                .setDepositTxFeeRateRange(bounds(250, 450))
                .setPreparedTxFeeRateRange(bounds(250, 375))
                .build());

        PubKeySharesResponse restored = PubKeySharesResponse.fromProto(response.toProto(false));

        assertThat(restored).isEqualTo(response);
        assertThat(restored.getDepositTxFeeRateRange()).contains(new Range(250, 450));
        assertThat(restored.getPreparedTxFeeRateRange()).contains(new Range(250, 375));
        assertThat(restored.getDepositTxFeeRate()).isEmpty();
        assertThat(restored.getPreparedTxFeeRate()).isEmpty();
    }

    @Test
    void theMakersRatesSurviveTheStore() throws Exception {
        PubKeySharesResponse response = PubKeySharesResponse.fromProto(base()
                .setDepositTxFeeRate(1_200)
                .setPreparedTxFeeRate(1_000)
                .build());

        PubKeySharesResponse restored = PubKeySharesResponse.fromProto(response.toProto(false));

        assertThat(restored).isEqualTo(response);
        assertThat(restored.getDepositTxFeeRate()).contains(1_200L);
        assertThat(restored.getPreparedTxFeeRate()).contains(1_000L);
        assertThat(restored.getDepositTxFeeRateRange()).isEmpty();
    }

    // The trade party persists the response with the rest of the trade
    @Test
    void theRangesSurviveTheTradeParty() throws Exception {
        MuSigTradeParty party = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false).getMyself();
        party.setMyPubKeySharesResponse(PubKeySharesResponse.fromProto(base()
                .setDepositTxFeeRateRange(bounds(250, 450))
                .setPreparedTxFeeRateRange(bounds(250, 375))
                .build()));

        MuSigTradeParty restored = MuSigTradeParty.fromProto(party.toProto(false));

        assertThat(restored.getMyPubKeySharesResponse().orElseThrow().getPreparedTxFeeRateRange())
                .contains(new Range(250, 375));
    }

    @Test
    void responsesWithOtherRangesDiffer() throws Exception {
        PubKeySharesResponse first = PubKeySharesResponse.fromProto(base()
                .setDepositTxFeeRateRange(bounds(250, 450)).build());
        PubKeySharesResponse second = PubKeySharesResponse.fromProto(base()
                .setDepositTxFeeRateRange(bounds(250, 451)).build());

        assertThat(first).isNotEqualTo(second);
    }

    private static bisq.trade.protobuf.PubKeySharesResponse.Builder base() {
        return bisq.trade.protobuf.PubKeySharesResponse.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .setCurrentBlockHeight(840_000);
    }

    private static FeeRateBounds bounds(long min, long max) {
        return FeeRateBounds.newBuilder().setMinSatPerKwu(min).setMaxSatPerKwu(max).build();
    }
}
