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

package bisq.trade.mu_sig.messages.network;

import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.security.SecurityService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// The fee rate fields of messages A and B (fee-rate-agreement.md, wire format). They carry the peer's values as they
// arrive: the handlers check them, so that a bad value fails the trade with FEE_RATE_NOT_AGREED instead of dropping
// the message
class SetupTradeMessageFeeRatesTest {
    private static final KeyPair KEY_PAIR = KeyGeneration.generateDefaultEcKeyPair();
    private static final MuSigContract CONTRACT =
            MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true).getContract();

    @Test
    void theRangesOfMessageASurviveTheWire() throws Exception {
        SetupTradeMessage_A message = messageA(Optional.of(new Range(250, 450)), Optional.of(new Range(250, 375)));

        SetupTradeMessage_A restored = (SetupTradeMessage_A) TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored).isEqualTo(message);
        assertThat(restored.getDepositTxFeeRateRange()).contains(new Range(250, 450));
        assertThat(restored.getPreparedTxFeeRateRange()).contains(new Range(250, 375));
        bisq.trade.protobuf.TradeMessage tradeMessage = message.resolveValueProto(false);
        bisq.trade.protobuf.SetupTradeMessage_A proto = tradeMessage.getMuSigTradeMessage().getSetupTradeMessageA();
        assertThat(proto.getDepositTxFeeRateRange().getMinSatPerKwu()).isEqualTo(250);
        assertThat(proto.getPreparedTxFeeRateRange().getMaxSatPerKwu()).isEqualTo(375);
    }

    // Values a peer may send are kept as they are, also malformed ones and a missing range
    @Test
    void messageAKeepsAMissingOrMalformedRangeForTheHandlerToRefuse() throws Exception {
        SetupTradeMessage_A message = messageA(Optional.of(new Range(-1, Long.MAX_VALUE)), Optional.empty());

        SetupTradeMessage_A restored = (SetupTradeMessage_A) TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored.getDepositTxFeeRateRange()).contains(new Range(-1, Long.MAX_VALUE));
        assertThat(restored.getPreparedTxFeeRateRange()).isEmpty();
        bisq.trade.protobuf.TradeMessage tradeMessage = message.resolveValueProto(false);
        assertThat(tradeMessage.getMuSigTradeMessage().getSetupTradeMessageA().hasPreparedTxFeeRateRange()).isFalse();
    }

    @Test
    void theRatesOfMessageBSurviveTheWire() throws Exception {
        SetupTradeMessage_B message = messageB(Optional.of(300L), Optional.of(250L));

        SetupTradeMessage_B restored = (SetupTradeMessage_B) TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored).isEqualTo(message);
        assertThat(restored.getDepositTxFeeRate()).contains(300L);
        assertThat(restored.getPreparedTxFeeRate()).contains(250L);
    }

    // An absent rate is not read as 0
    @Test
    void messageBWithoutRatesHasNone() throws Exception {
        SetupTradeMessage_B message = messageB(Optional.empty(), Optional.of(0L));

        SetupTradeMessage_B restored = (SetupTradeMessage_B) TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored.getDepositTxFeeRate()).isEmpty();
        assertThat(restored.getPreparedTxFeeRate()).contains(0L);
    }

    private static SetupTradeMessage_A messageA(Optional<Range> deposit, Optional<Range> prepared) throws Exception {
        return new SetupTradeMessage_A("message-a",
                "trade-id",
                "2.0.0",
                networkId(9998),
                networkId(9999),
                CONTRACT,
                signature(),
                pubKeyShares(),
                deposit,
                prepared);
    }

    private static SetupTradeMessage_B messageB(Optional<Long> deposit, Optional<Long> prepared) throws Exception {
        return new SetupTradeMessage_B("message-b",
                "trade-id",
                "2.0.0",
                networkId(9999),
                networkId(9998),
                CONTRACT,
                signature(),
                pubKeyShares(),
                nonceShares(),
                deposit,
                prepared);
    }

    private static ContractSignatureData signature() throws GeneralSecurityException {
        return new ContractService(mock(SecurityService.class)).signContract(CONTRACT, KEY_PAIR);
    }

    private static PubKeyShares pubKeyShares() throws UnresolvableProtobufException {
        return PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .build());
    }

    private static NonceShares nonceShares() throws UnresolvableProtobufException {
        ByteString nonce = ByteString.copyFrom(MuSigTestKeys.pubNonce());
        return NonceShares.from(NonceSharesMessage.fromProto(bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setClaimTxPayoutAddress(MuSigTestKeys.ADDRESS)
                .setHalfDepositPsbt(ByteString.copyFrom(new byte[1]))
                .setSwapTxInputNonceShare(nonce)
                .setBuyersWarningTxBuyerInputNonceShare(nonce)
                .setBuyersWarningTxSellerInputNonceShare(nonce)
                .setSellersWarningTxBuyerInputNonceShare(nonce)
                .setSellersWarningTxSellerInputNonceShare(nonce)
                .setBuyersRedirectTxInputNonceShare(nonce)
                .setSellersRedirectTxInputNonceShare(nonce)
                .setBuyersClaimTxInputNonceShare(nonce)
                .setSellersClaimTxInputNonceShare(nonce)
                .build()));
    }

    private static NetworkId networkId(int port) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(KEY_PAIR.getPublic(), "key-" + port));
    }
}
