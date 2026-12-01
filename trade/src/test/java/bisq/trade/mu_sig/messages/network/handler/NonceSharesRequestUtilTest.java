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

package bisq.trade.mu_sig.messages.network.handler;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// INV-0008-02
class NonceSharesRequestUtilTest {
    private static final MuSigTradeFee.Schedule FEE_SCHEDULE = new MuSigTradeFee.Schedule(50, 100, 546, 300);
    private static final Rates AGREED = new Rates(3_000, 2_500);

    @ParameterizedTest
    @CsvSource({
            // 0.0123 BTC at 25%, at the floor, at 50%
            "1230000, 0.25, 307500",
            "100000, 0.25, 50000",
            "1230000, 0.5, 615000",
    })
    void makerAndTakerRequestsCarryTheDepositsOfTheProtocolRule(long btcAmount, double fraction, long deposit)
            throws UnresolvableProtobufException {
        MuSigTrade makerTrade = MuSigTestTrades.createTrade(btcAmount, fraction, Direction.SELL, true);
        MuSigTrade takerTrade = MuSigTestTrades.createTrade(btcAmount, fraction, Direction.SELL, false);
        PubKeyShares peersPubKeyShares = pubKeyShares();

        NonceSharesRequest makerRequest = NonceSharesRequestUtil.createNonceSharesRequest(makerTrade, peersPubKeyShares,
                AGREED);
        NonceSharesRequest takerRequest = NonceSharesRequestUtil.createNonceSharesRequest(takerTrade, peersPubKeyShares,
                AGREED);

        // INV-0007-08: both requests carry exactly the values of MuSigDepositParams.fromContract.
        MuSigDepositParams params = MuSigDepositParams.fromContract(makerTrade.getContract());
        for (NonceSharesRequest request : new NonceSharesRequest[]{makerRequest, takerRequest}) {
            assertThat(request.getBuyersSecurityDeposit() + request.getTradeAmount()).isEqualTo(deposit + btcAmount);
            assertThat(request.getSellersSecurityDeposit()).isEqualTo(deposit);
            assertThat(request.getBuyersSecurityDeposit()).isEqualTo(params.getBuyerDeposit());
            assertThat(request.getTradeAmount()).isEqualTo(params.getTradeAmount());
            assertThat(request.getSellersSecurityDeposit()).isEqualTo(params.getSellerDeposit());
            assertThat(request.hasTradeFeeReceiver()).isEqualTo(params.getTradeFeeOutput() > 0);
        }

        MuSigSecurityDeposits deposits = makerTrade.getContract().getSecurityDeposits();
        MuSigMediationPayoutResolver.PayoutContext payoutContext =
                MuSigMediationPayoutResolver.createPayoutContext(makerTrade.getContract()).orElseThrow();
        assertThat(payoutContext.buyerSecurityDeposit()).isEqualTo(deposits.getBuyerSecurityDeposit());
        assertThat(payoutContext.sellerSecurityDeposit()).isEqualTo(deposits.getSellerSecurityDeposit());
        assertThat(payoutContext.tradeAmount()).isEqualTo(btcAmount);
        assertThat(payoutContext.totalPayoutAmount())
                .isEqualTo(makerRequest.getBuyersSecurityDeposit() + makerRequest.getTradeAmount()
                        + makerRequest.getSellersSecurityDeposit());
    }

    // INV-0007-08: with a non-zero schedule both roles give musigd the same request: one fee output of
    // f_b + f_s to the receiver both derive from the snapshot, the buyer fee moved from the trade
    // amount to the buyer deposit, and the escrows of the contract unchanged.
    @ParameterizedTest
    @EnumSource(Direction.class)
    void nonZeroFeeRequestsOfMakerAndTakerAgree(Direction makersDirection) throws UnresolvableProtobufException {
        long btcAmount = 1_230_000;
        long deposit = 307_500;
        // 50 bps of 1,230,000 is 6,150 for the maker, 100 bps is 12,300 for the taker.
        long makerFee = 6_150;
        long takerFee = 12_300;
        long buyerFee = makersDirection.isBuy() ? makerFee : takerFee;
        MuSigTrade makerTrade = MuSigTestTrades.createTrade(btcAmount, 0.25, makersDirection, true);
        MuSigTrade takerTrade = MuSigTestTrades.createPeersTrade(makerTrade);
        PubKeyShares peersPubKeyShares = pubKeyShares();

        NonceSharesRequest makerRequest = NonceSharesRequestUtil.createNonceSharesRequest(makerTrade,
                peersPubKeyShares, FEE_SCHEDULE, AGREED);
        NonceSharesRequest takerRequest = NonceSharesRequestUtil.createNonceSharesRequest(takerTrade,
                peersPubKeyShares, FEE_SCHEDULE, AGREED);

        assertThat(takerRequest).isEqualTo(makerRequest);
        assertThat(makerRequest.getBuyersSecurityDeposit()).isEqualTo(deposit + buyerFee);
        assertThat(makerRequest.getTradeAmount()).isEqualTo(btcAmount - buyerFee);
        assertThat(makerRequest.getSellersSecurityDeposit()).isEqualTo(deposit);
        assertThat(makerRequest.getBuyersSecurityDeposit() + makerRequest.getTradeAmount()).isEqualTo(deposit + btcAmount);
        assertThat(makerRequest.hasTradeFeeReceiver()).isTrue();
        assertThat(makerRequest.getTradeFeeReceiver().getAmount()).isEqualTo(makerFee + takerFee);
        assertThat(makerRequest.getTradeFeeReceiver().getAddress())
                .isEqualTo(MuSigTestTrades.SNAPSHOT.selectTradeFeeReceiver(makerTrade.getId()).getAddress());
        assertThat(MuSigDepositParams.fromContract(makerTrade.getContract(), FEE_SCHEDULE).getTradeFeeOutput())
                .isEqualTo(makerFee + takerFee);
    }

    // bisq-musig ADR-0009 D4, INV-0009-31: a retry rebuilds the request from the stored trade instead of sending stored
    // bytes, so a repeated or restored build must give the same bytes. The rates are an input: the handlers pass the
    // rates of message B, which the trade stores (MuSigFeeRateAgreementPathTest), so no live estimate enters the
    // request
    @Test
    void aRetryAndARestoredTradeBuildTheSameRequestBytes() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_230_000, 0.25, Direction.BUY, true);
        PubKeyShares peersPubKeyShares = pubKeyShares();
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));

        byte[] first = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, FEE_SCHEDULE,
                AGREED).toByteArray();
        byte[] retry = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, FEE_SCHEDULE,
                AGREED).toByteArray();
        byte[] afterRestart = NonceSharesRequestUtil.createNonceSharesRequest(restored, peersPubKeyShares,
                FEE_SCHEDULE, AGREED).toByteArray();
        byte[] production = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, AGREED)
                .toByteArray();
        byte[] productionRetry = NonceSharesRequestUtil.createNonceSharesRequest(restored, peersPubKeyShares, AGREED)
                .toByteArray();

        assertThat(retry).isEqualTo(first);
        assertThat(afterRestart).isEqualTo(first);
        assertThat(productionRetry).isEqualTo(production);
    }

    // INV-0008-05 (bisq2 part): the SwapTx coverage check fails before any nonce is requested.
    @Test
    void requestIsRefusedWhenThePreparedFeeRateExceedsTheSwapTxCoverage() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(100_000, 0.25, Direction.SELL, true);
        PubKeyShares peersPubKeyShares = pubKeyShares();
        // 56,500 sat/kwu (226 sat/vB) is above the 56,306 that a 50,000 sat seller deposit covers.
        for (MuSigTradeFee.Schedule schedule : new MuSigTradeFee.Schedule[]{MuSigTradeFee.SCHEDULE, FEE_SCHEDULE}) {
            assertThatThrownBy(() ->
                    NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, schedule,
                            new Rates(3_000, 56_500)))
                    .isInstanceOf(IllegalArgumentException.class);
            NonceSharesRequest request = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares,
                    schedule, new Rates(3_100, 56_250));
            assertThat(request.getPreparedTxFeeRate()).isEqualTo(56_250);
            assertThat(request.getDepositTxFeeRate()).isEqualTo(3_100);
        }
    }

    // ADR-0003 D4 (e): both traders send the candidate count of the snapshot that the trade fixed at take time, so
    // that musigd sizes the Redirect reserve for every list the trade can later send
    @ParameterizedTest
    @EnumSource(Direction.class)
    void bothRequestsCarryTheRedirectReceiverBoundOfTheTradesSnapshot(Direction makersDirection)
            throws UnresolvableProtobufException {
        MuSigTrade makerTrade = MuSigTestTrades.createTrade(1_230_000, 0.25, makersDirection, true);
        MuSigTrade takerTrade = MuSigTestTrades.createPeersTrade(makerTrade);
        PubKeyShares peersPubKeyShares = pubKeyShares();
        int candidates = MuSigTestTrades.SNAPSHOT.getReceivers().size();

        NonceSharesRequest makerRequest = NonceSharesRequestUtil.createNonceSharesRequest(makerTrade, peersPubKeyShares,
                AGREED);
        NonceSharesRequest takerRequest = NonceSharesRequestUtil.createNonceSharesRequest(takerTrade, peersPubKeyShares,
                AGREED);

        assertThat(makerRequest.getRedirectReceiverBound())
                .isEqualTo(Math.min(candidates, DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS))
                .isBetween(1, DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS);
        assertThat(takerRequest.getRedirectReceiverBound()).isEqualTo(makerRequest.getRedirectReceiverBound());
    }

    // The list of PartialSignaturesRequest comes from the same snapshot after GetNonceShares. Whatever redirection
    // amount the daemon answers, the list is never longer than the bound, which musigd would refuse with
    // INVALID_RECEIVER_LIST after both halves were exchanged
    @ParameterizedTest
    @ValueSource(longs = {50_000_000L, 256_115_000L, 1_000_000_000L, 20_000_000_000L})
    void theRedirectReceiversSentLaterNeverExceedTheBound(long redirectionAmountMsat)
            throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_230_000, 0.25, Direction.SELL, true);
        int bound = NonceSharesRequestUtil.createNonceSharesRequest(trade, pubKeyShares(), AGREED)
                .getRedirectReceiverBound();

        List<ReceiverAddressAndAmount> receivers = new ArrayList<>();
        PartialSignaturesRequestUtil.getBurningMenDPTReceivers(trade, redirectionAmountMsat,
                AGREED.preparedTxFeeRate()).forEach(receivers::add);

        assertThat(receivers).isNotEmpty().hasSizeLessThanOrEqualTo(bound);
    }

    // The bound is write-once per trade in musigd (CONFLICTING_REPLAY): a retry and a restored trade send the same
    // bound, as it comes from the persisted snapshot and never from a recount
    @Test
    void aRetryAndARestoredTradeSendTheSameRedirectReceiverBound() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_230_000, 0.25, Direction.BUY, false);
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        PubKeyShares peersPubKeyShares = pubKeyShares();

        int first = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, AGREED)
                .getRedirectReceiverBound();
        int retry = NonceSharesRequestUtil.createNonceSharesRequest(trade, peersPubKeyShares, AGREED)
                .getRedirectReceiverBound();
        int afterRestart = NonceSharesRequestUtil.createNonceSharesRequest(restored, peersPubKeyShares, AGREED)
                .getRedirectReceiverBound();

        assertThat(first).isPositive();
        assertThat(retry).isEqualTo(first);
        assertThat(afterRestart).isEqualTo(first);
    }

    // Without the snapshot no bound exists, so the request fails before any nonce, also for a trade without a fee
    @Test
    void aTradeWithoutASnapshotGetsNoRequest() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_230_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        MuSigTrade withoutSnapshot = MuSigTrade.fromProto(proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().clearBurningmanSnapshot())
                .build());

        assertThatThrownBy(() -> NonceSharesRequestUtil.createNonceSharesRequest(withoutSnapshot, pubKeyShares(),
                AGREED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no burningman snapshot");
    }

    private static PubKeyShares pubKeyShares() throws UnresolvableProtobufException {
        return PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .build());
    }
}
