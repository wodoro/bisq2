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
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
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
     * SwapTx coverage rule is checked before any nonce is requested.
     *
     * @throws IllegalArgumentException if the contract's amounts cannot start a trade
     */
    public static NonceSharesRequest createNonceSharesRequest(MuSigTrade trade, PubKeyShares peersPubKeyShares) {
        return createNonceSharesRequest(trade, peersPubKeyShares, MuSigTradeFee.SCHEDULE, getPreparedTxFeeRate());
    }

    // The schedule and the rate are parameters so that tests reach the fee output before the
    // schedule is ratified, without changing the static fee rate.
    @VisibleForTesting
    static NonceSharesRequest createNonceSharesRequest(MuSigTrade trade,
                                                       PubKeyShares peersPubKeyShares,
                                                       MuSigTradeFee.Schedule feeSchedule,
                                                       long preparedTxFeeRate) {
        MuSigDepositParams depositParams = MuSigDepositParams.fromContract(trade.getContract(), feeSchedule);
        depositParams.checkSwapTxCoverage(preparedTxFeeRate);
        NonceSharesRequest.Builder builder = NonceSharesRequest.newBuilder()
                .setTradeId(trade.getId())
                .setBuyerOutputPeersPubKeyShare(ByteString.copyFrom(peersPubKeyShares.getBuyerOutputPubKeyShare()))
                .setSellerOutputPeersPubKeyShare(ByteString.copyFrom(peersPubKeyShares.getSellerOutputPubKeyShare()))
                .setPeersMultisigScriptKey(ByteString.copyFrom(peersPubKeyShares.getMultisigScriptKey()))
                .setDepositTxFeeRate(getDepositTxFeeRate())
                .setPreparedTxFeeRate(preparedTxFeeRate)
                .setTradeAmount(depositParams.getTradeAmount())
                .setBuyersSecurityDeposit(depositParams.getBuyerDeposit())
                .setSellersSecurityDeposit(depositParams.getSellerDeposit());
        if (depositParams.getTradeFeeOutput() > 0) {
            // An absent fee receiver means no fee (ADR-0007 D1).
            builder.setTradeFeeReceiver(getTradeFeeReceiver(trade, depositParams.getTradeFeeOutput()));
        }
        return builder.build();
    }

    public static long getDepositTxFeeRate() {
        return MuSigFeeRateProvider.getDepositTxFeeRate();
    }

    // Not agreed between the peers yet, see the TODO at MuSigFeeRateProvider.getPreparedTxFeeRate.
    public static long getPreparedTxFeeRate() {
        return MuSigFeeRateProvider.getPreparedTxFeeRate();
    }

    // Both traders pick the same receiver from the snapshot the trade fixed at take time (ADR-0007 D3).
    @VisibleForTesting
    static ReceiverAddressAndAmount getTradeFeeReceiver(MuSigTrade trade, long amount) {
        BurningmanSnapshot snapshot = trade.getBurningmanSnapshot()
                .orElseThrow(() -> new IllegalStateException("The trade holds no burningman snapshot. tradeId=" + trade.getId()));
        return ReceiverAddressAndAmount.newBuilder()
                .setAddress(snapshot.selectTradeFeeReceiver(trade.getId()).getAddress())
                .setAmount(amount)
                .build();
    }
}
