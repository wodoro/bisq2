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

package bisq.trade.exceptions;

import bisq.common.proto.ProtoEnum;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import lombok.Getter;

public enum TradeProtocolFailure implements ProtoEnum {
    UNKNOWN(true),
    PRICE_DEVIATION(false),
    NO_MATCHING_OFFER_FOUND(false),
    MEDIATORS_NOT_MATCHING(false),
    OFFER_NOT_AVAILABLE(false),
    CHANNEL_DATA_MISMATCH(false),
    SELLER_REPUTATION_TOO_LOW(false),
    // The maker does not hold the taker's burningman snapshot among its two newest; a retry with
    // another snapshot can succeed.
    BURNINGMAN_SNAPSHOT_NOT_ACCEPTED(false),
    PROTOCOL_VERSION_MISMATCH(false),
    SETUP_ALREADY_PENDING(false),
    // The MuSig traders found no common fee rate, or the peer sent fee rate ranges or rates which break the rules of
    // the agreement (bisq-musig ADR-0003 D2). A new take at another fee market can succeed.
    FEE_RATE_NOT_AGREED(false),
    // musigd reclaimed the trader's deposit inputs after the deposit deadline (ADR-0005 D7): a final spend conflicts
    // with the DepositTx, which can never confirm. No funds stay in the trade.
    DEPOSIT_TIMED_OUT(false),
    // musigd could not fund the deposit, its fee and the Redirect reserve (ADR-0003 D4 (e)) within an hour of its first
    // try (UNFUNDED_SETUP_GRACE), or before the MuSig setup expired (SETUP_TTL). Nothing was signed; a new take
    // with more wallet funds can succeed.
    INSUFFICIENT_FUNDS(false),
    // The MuSig setup did not reach the commit point within SETUP_TTL and was ended, the take request was already
    // older than SETUP_TTL when the maker received it, or the maker's node restarted before it handled the request
    // (mu-sig-pending-setups.md). Nothing was signed; a new take can succeed.
    SETUP_EXPIRED(false);

    @Getter
    private final boolean isUnexpected;

    TradeProtocolFailure(boolean isUnexpected) {
        this.isUnexpected = isUnexpected;
    }

    @Override
    public bisq.trade.protobuf.TradeProtocolFailure toProtoEnum() {
        return bisq.trade.protobuf.TradeProtocolFailure.valueOf(getProtobufEnumPrefix() + name());
    }

    public static TradeProtocolFailure fromProto(bisq.trade.protobuf.TradeProtocolFailure proto)
            throws UnresolvableProtobufException {
        return ProtobufUtils.enumFromProto(TradeProtocolFailure.class, proto.name(), UNKNOWN);
    }
}
