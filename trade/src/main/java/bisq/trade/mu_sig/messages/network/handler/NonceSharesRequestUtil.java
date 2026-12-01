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

import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import com.google.common.annotations.VisibleForTesting;
import com.google.protobuf.ByteString;

public class NonceSharesRequestUtil {
    /**
     * The one builder of the NonceSharesRequest for both setup handlers, so that maker and taker
     * pass musigd the same amounts. The amounts come only from {@link MuSigDepositParams}, and the
     * SwapTx coverage rule is checked before any nonce is requested. The rates are the ones agreed
     * in messages A and B, so that both traders pass musigd the same rates (bisq-musig ADR-0003 D2). The
     * redirect receiver bound comes from the snapshot which the trade fixed at take time, the one
     * that later gives the Redirect receivers, so a retry or a restored trade sends the same bound
     * and the list is never longer (ADR-0003 D4 (e)).
     *
     * @throws IllegalArgumentException if the contract's amounts cannot start a trade, or the
     *                                  SwapTx fee at the agreed prepared tx rate is not covered
     * @throws IllegalStateException    if the trade holds no burningman snapshot
     */
    public static NonceSharesRequest createNonceSharesRequest(MuSigTrade trade,
                                                              PubKeyShares peersPubKeyShares,
                                                              Rates agreedFeeRates) {
        return createNonceSharesRequest(trade, peersPubKeyShares, MuSigTradeFee.SCHEDULE, agreedFeeRates);
    }

    // The schedule is a parameter so that tests reach the fee output before the schedule is ratified.
    @VisibleForTesting
    static NonceSharesRequest createNonceSharesRequest(MuSigTrade trade,
                                                       PubKeyShares peersPubKeyShares,
                                                       MuSigTradeFee.Schedule feeSchedule,
                                                       Rates agreedFeeRates) {
        MuSigDepositParams depositParams = MuSigDepositParams.fromContract(trade.getContract(), feeSchedule);
        depositParams.checkSwapTxCoverage(agreedFeeRates.preparedTxFeeRate());
        BurningmanSnapshot snapshot = getBurningmanSnapshot(trade);
        NonceSharesRequest.Builder builder = NonceSharesRequest.newBuilder()
                .setTradeId(trade.getId())
                .setBuyerOutputPeersPubKeyShare(ByteString.copyFrom(peersPubKeyShares.getBuyerOutputPubKeyShare()))
                .setSellerOutputPeersPubKeyShare(ByteString.copyFrom(peersPubKeyShares.getSellerOutputPubKeyShare()))
                .setPeersMultisigScriptKey(ByteString.copyFrom(peersPubKeyShares.getMultisigScriptKey()))
                .setDepositTxFeeRate(agreedFeeRates.depositTxFeeRate())
                .setPreparedTxFeeRate(agreedFeeRates.preparedTxFeeRate())
                .setTradeAmount(depositParams.getTradeAmount())
                .setBuyersSecurityDeposit(depositParams.getBuyerDeposit())
                .setSellersSecurityDeposit(depositParams.getSellerDeposit())
                .setRedirectReceiverBound(DelayedPayoutTxReceiverService.redirectReceiverBound(snapshot.getReceivers()));
        if (depositParams.getTradeFeeOutput() > 0) {
            // An absent fee receiver means no fee (ADR-0007 D1).
            builder.setTradeFeeReceiver(getTradeFeeReceiver(trade, depositParams.getTradeFeeOutput()));
        }
        return builder.build();
    }

    // Both traders pick the same receiver from the snapshot the trade fixed at take time (ADR-0007 D3).
    @VisibleForTesting
    static ReceiverAddressAndAmount getTradeFeeReceiver(MuSigTrade trade, long amount) {
        BurningmanSnapshot snapshot = getBurningmanSnapshot(trade);
        return ReceiverAddressAndAmount.newBuilder()
                .setAddress(snapshot.selectTradeFeeReceiver(trade.getId()).getAddress())
                .setAmount(amount)
                .build();
    }

    private static BurningmanSnapshot getBurningmanSnapshot(MuSigTrade trade) {
        return trade.getBurningmanSnapshot()
                .orElseThrow(() -> new IllegalStateException("The trade holds no burningman snapshot. tradeId=" + trade.getId()));
    }
}
