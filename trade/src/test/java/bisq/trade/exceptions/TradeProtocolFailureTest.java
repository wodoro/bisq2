/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.exceptions;

import bisq.common.proto.UnresolvableProtobufException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TradeProtocolFailureTest {
    @Test
    void setupAlreadyPendingRoundTripsThroughProtoAsAnExpectedFailure() throws UnresolvableProtobufException {
        bisq.trade.protobuf.TradeProtocolFailure proto = TradeProtocolFailure.SETUP_ALREADY_PENDING.toProtoEnum();

        assertThat(proto).isEqualTo(bisq.trade.protobuf.TradeProtocolFailure.TRADEPROTOCOLFAILURE_SETUP_ALREADY_PENDING);
        assertThat(TradeProtocolFailure.fromProto(proto)).isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        assertThat(TradeProtocolFailure.SETUP_ALREADY_PENDING.isUnexpected()).isFalse();
    }

    // fee-rate-agreement.md: the maker refuses a take without a common fee rate, the taker a B outside its ranges
    @Test
    void feeRateNotAgreedRoundTripsThroughProtoAsAnExpectedFailure() throws UnresolvableProtobufException {
        bisq.trade.protobuf.TradeProtocolFailure proto = TradeProtocolFailure.FEE_RATE_NOT_AGREED.toProtoEnum();

        assertThat(proto).isEqualTo(bisq.trade.protobuf.TradeProtocolFailure.TRADEPROTOCOLFAILURE_FEE_RATE_NOT_AGREED);
        assertThat(proto.getNumber()).isEqualTo(11);
        assertThat(TradeProtocolFailure.fromProto(proto)).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        assertThat(TradeProtocolFailure.FEE_RATE_NOT_AGREED.isUnexpected()).isFalse();
    }

    // mu-sig-pending-setups.md rule 5: a setup which did not reach the commit point within SETUP_TTL, or a take request
    // already older than SETUP_TTL, ends with this expected failure; nothing was signed
    @Test
    void setupExpiredRoundTripsThroughProtoAsAnExpectedFailureWithTheNextFreeNumber()
            throws UnresolvableProtobufException {
        bisq.trade.protobuf.TradeProtocolFailure proto = TradeProtocolFailure.SETUP_EXPIRED.toProtoEnum();

        assertThat(proto).isEqualTo(bisq.trade.protobuf.TradeProtocolFailure.TRADEPROTOCOLFAILURE_SETUP_EXPIRED);
        assertThat(proto.getNumber()).isEqualTo(14);
        assertThat(TradeProtocolFailure.fromProto(proto)).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        assertThat(TradeProtocolFailure.SETUP_EXPIRED.isUnexpected()).isFalse();
        // Appended: the values before it keep their numbers
        assertThat(TradeProtocolFailure.INSUFFICIENT_FUNDS.toProtoEnum().getNumber()).isEqualTo(13);
        assertThat(TradeProtocolFailure.values()[TradeProtocolFailure.values().length - 1])
                .isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
    }

    @Test
    void valueUnknownToThisClientFallsBackToUnknown() throws UnresolvableProtobufException {
        // An older client receiving an appended value sees UNRECOGNIZED and must degrade to
        // UNKNOWN instead of failing to decode the report.
        assertThat(TradeProtocolFailure.fromProto(bisq.trade.protobuf.TradeProtocolFailure.UNRECOGNIZED))
                .isEqualTo(TradeProtocolFailure.UNKNOWN);
    }
}
