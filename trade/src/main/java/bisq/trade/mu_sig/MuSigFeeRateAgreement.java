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

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.protobuf.FeeRateBounds;
import bisq.trade.protobuf.FeeRateNegotiation;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.StatusRuntimeException;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The checks of the fee rate agreement at the setup messages (fee-rate-agreement.md). musigd computes the ranges and
 * the accepted rates from its own fee estimate; bisq2 checks every value which a peer or the daemon hands over before
 * it is used or passed on. Each refusal is a {@link TradeProtocolException} with
 * {@link TradeProtocolFailure#FEE_RATE_NOT_AGREED}, so that the failed trade and the peer's error report name it.
 */
public final class MuSigFeeRateAgreement {
    private static final String MISSING_AGREEMENT_HINT = "A peer on a build of MuSig protocol " + MuSigProtocol.VERSION
            + " or a musigd from before the fee rate agreement sends none.";

    private MuSigFeeRateAgreement() {
    }

    /**
     * The taker's two ranges, as message A carries them or as the taker's daemon gave them.
     *
     * @throws TradeProtocolException if a range is missing, or is empty or outside [floor, cap]
     */
    public static Ranges toRanges(Optional<Range> depositTxFeeRateRange, Optional<Range> preparedTxFeeRateRange) {
        if (depositTxFeeRateRange.isEmpty() || preparedTxFeeRateRange.isEmpty()) {
            // The 2.0.0 builds before the agreement send none, and their version check passes (MuSigProtocol.VERSION)
            throw notAgreed("The fee rate ranges of the DepositTx and the prepared txs are both required. "
                    + MISSING_AGREEMENT_HINT);
        }
        Range deposit = depositTxFeeRateRange.get();
        Range prepared = preparedTxFeeRateRange.get();
        if (!deposit.isWellFormed() || !prepared.isWellFormed()) {
            throw notAgreed("A fee rate range is empty or outside the floor and the cap: deposit " + deposit
                    + ", prepared " + prepared);
        }
        return new Ranges(deposit, prepared);
    }

    /**
     * The maker's accepted rates, as message B carries them or as the maker's daemon gave them, checked against the
     * taker's ranges. Both ends of a range belong to it.
     *
     * @throws TradeProtocolException if a rate is missing or lies outside its range
     */
    public static Rates toRatesInRanges(Ranges takersRanges,
                                        Optional<Long> depositTxFeeRate,
                                        Optional<Long> preparedTxFeeRate) {
        if (depositTxFeeRate.isEmpty() || preparedTxFeeRate.isEmpty()) {
            throw notAgreed("The accepted fee rates of the DepositTx and the prepared txs are both required. "
                    + MISSING_AGREEMENT_HINT);
        }
        Rates rates = new Rates(depositTxFeeRate.get(), preparedTxFeeRate.get());
        if (!MuSigFeeRateNegotiation.areRatesInRanges(rates, takersRanges)) {
            throw notAgreed("The accepted fee rates " + rates + " are not inside the taker's ranges " + takersRanges);
        }
        return rates;
    }

    /**
     * The fees of the prepared txs at a prepared tx rate must fit the trade: the seller deposit covers the SwapTx fee
     * (INV-0008-05), and the Warning and Claim Tx fees stay within the presigned fee budget (INV-0003-05). A refusal
     * means that the rate does not fit the trade, so it is reported as no agreement.
     *
     * @throws TradeProtocolException if a fee at this rate does not fit the trade
     */
    public static void checkFeesFit(MuSigDepositParams depositParams, long preparedTxFeeRate) {
        try {
            depositParams.checkSwapTxCoverage(preparedTxFeeRate);
            depositParams.checkPresignedFeeBudget(preparedTxFeeRate);
        } catch (IllegalArgumentException e) {
            throw new TradeProtocolException(e.getMessage(), TradeProtocolFailure.FEE_RATE_NOT_AGREED, e);
        }
    }

    /**
     * The fees grow with the rate, so if they do not fit the trade at the bottom of the taker's prepared range, no
     * agreed rate can fit: the setup can end before InitTrade of the maker, and before message A of the taker.
     *
     * @throws TradeProtocolException if the fees do not fit the trade at the lowest rate of the range
     */
    public static void checkFeesFitSomeRate(MuSigDepositParams depositParams, Ranges takersRanges) {
        checkFeesFit(depositParams, takersRanges.preparedTxFeeRateRange().min());
    }

    /**
     * The negotiation of the maker's InitTrade: the taker's ranges, mapped to the daemon's unsigned fields. The ranges
     * must have passed {@link #toRanges}, so every value is positive.
     */
    public static FeeRateNegotiation toMakersNegotiation(Ranges takersRanges) {
        return FeeRateNegotiation.newBuilder()
                .setPeersDepositTxFeeRateRange(toBounds(takersRanges.depositTxFeeRateRange()))
                .setPeersPreparedTxFeeRateRange(toBounds(takersRanges.preparedTxFeeRateRange()))
                .build();
    }

    /**
     * The negotiation of the taker's InitTrade: no peer ranges, so the daemon answers with the taker's own ranges.
     * bisq2 has no setting for a user maximum, so none is sent and the cap applies.
     */
    public static FeeRateNegotiation toTakersNegotiation() {
        return FeeRateNegotiation.newBuilder().build();
    }

    /**
     * Runs a daemon call and reports its refusals for one of the given reasons as no agreement. The daemon's error
     * stays the cause, so the failure policy still decides by its outcome.
     */
    public static <T> T refusingDisagreement(String rpcName, Set<MusigdReason> reasons, Supplier<T> call) {
        try {
            return call.get();
        } catch (StatusRuntimeException e) {
            MusigdException error = MusigdErrors.toMusigdException(rpcName, e, true);
            if (reasons.contains(error.getReason())) {
                throw new TradeProtocolException(rpcName + " found no fee rate both traders accept: "
                        + error.getSummary(), TradeProtocolFailure.FEE_RATE_NOT_AGREED, e);
            }
            throw e;
        }
    }

    private static FeeRateBounds toBounds(Range range) {
        return FeeRateBounds.newBuilder().setMinSatPerKwu(range.min()).setMaxSatPerKwu(range.max()).build();
    }

    private static TradeProtocolException notAgreed(String message) {
        return new TradeProtocolException(message, TradeProtocolFailure.FEE_RATE_NOT_AGREED);
    }
}
