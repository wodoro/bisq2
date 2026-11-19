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

import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.math.LongMath;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.math.RoundingMode;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The four amounts musigd gets for the DepositTx (ADR-0007 D2), and the only way to obtain them.
 * The buyer's fee moves from the trade amount to the buyer deposit, so that on chain BP = B + T and
 * SP = S as without a fee, and one fee output pays f_b + f_s. Checks against the chain or musigd
 * use these mapped values; checks against the contract (payout bounds, UI) use B, S and T.
 */
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigDepositParams {
    // The trade amount musigd gets must stay above the highest dust limit of the allowed output types.
    static final long DUST_LIMIT_SATS = 546;
    // The SwapTx weight: 4 x 94 non-witness bytes (one P2TR key-path input, one P2TR output) plus 68
    // witness bytes, as in bisq-musig protocol/src/transaction.rs. Its presigned fee must not exceed
    // half of the seller deposit (ADR-0008 D2). The RedirectTx base weight has the same value but
    // belongs to another tx (MuSigRedirectReceiverCheck).
    static final long SWAP_TX_WEIGHT = 444;
    // The signed weights of the Warning Tx and of the Claim Tx (a forwarding tx of the SwapTx's shape), and the
    // presigned fee budget of ADR-0003 D2 in basis points of BP + SP, as in bisq-musig protocol/src/transaction.rs and
    // protocol/src/fees.rs (PRESIGNED_FEE_BUDGET_BPS). A re-pin of the musigd protos must re-check them.
    static final long WARNING_TX_WEIGHT = 846;
    static final long CLAIM_TX_WEIGHT = 444;
    static final long PRESIGNED_FEE_BUDGET_BPS = 500;

    private final long buyerDeposit;
    private final long tradeAmount;
    private final long sellerDeposit;
    private final long tradeFeeOutput;

    private MuSigDepositParams(long buyerDeposit, long tradeAmount, long sellerDeposit, long tradeFeeOutput) {
        this.buyerDeposit = buyerDeposit;
        this.tradeAmount = tradeAmount;
        this.sellerDeposit = sellerDeposit;
        this.tradeFeeOutput = tradeFeeOutput;
    }

    /**
     * @throws IllegalArgumentException if the contract has no valid deposits or fees, or the buyer's
     *                                  fee leaves musigd no trade amount above the dust limit
     */
    public static MuSigDepositParams fromContract(MuSigContract contract) {
        return fromContract(contract, MuSigTradeFee.SCHEDULE);
    }

    /**
     * As {@link #fromContract(MuSigContract)} with another fee schedule, so that the fee path can be
     * tested before the schedule is ratified.
     */
    @VisibleForTesting
    public static MuSigDepositParams fromContract(MuSigContract contract, MuSigTradeFee.Schedule schedule) {
        MuSigSecurityDeposits deposits = contract.getSecurityDeposits();
        long tradeAmount = contract.getCheckedBtcSideAmount();
        return fromContract(tradeAmount, deposits, MuSigTradeFee.compute(contract.getOffer(), tradeAmount, schedule));
    }

    static MuSigDepositParams fromContract(long tradeAmount, MuSigSecurityDeposits deposits, MuSigTradeFee fee) {
        long buyerFee = fee.getBuyerFee();
        checkArgument(buyerFee < tradeAmount && tradeAmount - buyerFee > DUST_LIMIT_SATS,
                "The buyer fee " + buyerFee + " leaves no trade amount above the dust limit of " + tradeAmount);
        return new MuSigDepositParams(Math.addExact(deposits.getBuyerSecurityDeposit(), buyerFee),
                tradeAmount - buyerFee,
                deposits.getSellerSecurityDeposit(),
                fee.getTotalFee());
    }

    /**
     * The SwapTx coverage rule: ceil(rate x 444 / 1000) must be at most half of the seller deposit,
     * checked before the first nonce exchange.
     *
     * @throws IllegalArgumentException if the prepared fee rate is too high for the seller deposit
     */
    public void checkSwapTxCoverage(long preparedTxFeeRateSatPerKwu) {
        long swapTxFee = feeAt(preparedTxFeeRateSatPerKwu, SWAP_TX_WEIGHT);
        checkArgument(Math.multiplyExact(swapTxFee, 2) <= sellerDeposit,
                "The SwapTx fee " + swapTxFee + " at " + preparedTxFeeRateSatPerKwu
                        + " sat/kwu exceeds half of the seller deposit " + sellerDeposit);
    }

    /**
     * The presigned fee budget of ADR-0003 D2 (INV-0003-05), as far as it is known before any nonce: the fee of a
     * Warning Tx plus the fee of a Claim Tx at the prepared rate must be at most 5 % of the two payouts BP + SP.
     * musigd checks the larger of the Claim and the Redirect Tx fee instead, and the Redirect Tx fee depends on the
     * receivers, so this is a necessary condition only: musigd refuses every rate refused here.
     *
     * @throws IllegalArgumentException if the prepared fee rate is too high for the payouts
     */
    public void checkPresignedFeeBudget(long preparedTxFeeRateSatPerKwu) {
        long fee = Math.addExact(feeAt(preparedTxFeeRateSatPerKwu, WARNING_TX_WEIGHT),
                feeAt(preparedTxFeeRateSatPerKwu, CLAIM_TX_WEIGHT));
        long payouts = Math.addExact(Math.addExact(buyerDeposit, tradeAmount), sellerDeposit);
        checkArgument(Math.multiplyExact(fee, 10_000) <= Math.multiplyExact(payouts, PRESIGNED_FEE_BUDGET_BPS),
                "The Warning and Claim Tx fees " + fee + " at " + preparedTxFeeRateSatPerKwu
                        + " sat/kwu exceed the presigned fee budget of the payouts " + payouts);
    }

    // ceil(rate x weight / 1000), as musigd rounds a fee
    private static long feeAt(long feeRateSatPerKwu, long weight) {
        checkArgument(feeRateSatPerKwu > 0, "The fee rate must be positive");
        return LongMath.divide(Math.multiplyExact(feeRateSatPerKwu, weight), 1000, RoundingMode.CEILING);
    }
}
