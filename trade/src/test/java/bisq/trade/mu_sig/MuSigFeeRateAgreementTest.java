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

import bisq.common.mu_sig.MusigdReason;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.offer.options.CollateralOption;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.protobuf.FeeRateNegotiation;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_CAP;
import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// fee-rate-agreement.md rules 3 and 5: the values of messages A and B and of the daemon's answers, at and past their
// boundaries. Every refusal names FEE_RATE_NOT_AGREED
class MuSigFeeRateAgreementTest {
    private static final Range DEPOSIT = new Range(1_000, 1_800);
    private static final Range PREPARED = new Range(800, 1_500);
    private static final Ranges RANGES = new Ranges(DEPOSIT, PREPARED);

    @Test
    void rangesAtTheFloorAndTheCapAreAccepted() {
        Ranges ranges = MuSigFeeRateAgreement.toRanges(Optional.of(new Range(FEE_RATE_FLOOR, FEE_RATE_CAP)),
                Optional.of(new Range(FEE_RATE_FLOOR, FEE_RATE_FLOOR)));

        assertThat(ranges).isEqualTo(new Ranges(new Range(FEE_RATE_FLOOR, FEE_RATE_CAP),
                new Range(FEE_RATE_FLOOR, FEE_RATE_FLOOR)));
    }

    @Test
    void malformedRangesAreRefused() {
        for (Range malformed : new Range[]{
                new Range(FEE_RATE_FLOOR - 1, 1_000),
                new Range(1_000, FEE_RATE_CAP + 1),
                new Range(1_001, 1_000),
                new Range(-1, 1_000),
                new Range(Long.MIN_VALUE, Long.MAX_VALUE)}) {
            assertNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.of(malformed), Optional.of(PREPARED)));
            assertNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.of(DEPOSIT), Optional.of(malformed)));
        }
    }

    // A take request of a build before the agreement has no ranges; the maker refuses it instead of using a default
    @Test
    void aMissingRangeIsRefused() {
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.empty(), Optional.empty()));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.of(DEPOSIT), Optional.empty()));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.empty(), Optional.of(PREPARED)));
        // Both 2.0.0 flavours pass the version check, so the text names the likely cause
        assertThat(catchNotAgreed(() -> MuSigFeeRateAgreement.toRanges(Optional.empty(), Optional.empty())))
                .hasMessageContaining("before the fee rate agreement");
    }

    @Test
    void ratesAtBothEndsOfTheRangesAreAccepted() {
        assertThat(MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_000L), Optional.of(800L)))
                .isEqualTo(new Rates(1_000, 800));
        assertThat(MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_800L), Optional.of(1_500L)))
                .isEqualTo(new Rates(1_800, 1_500));
    }

    @Test
    void ratesOnePastTheRangesAreRefused() {
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(999L), Optional.of(800L)));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_801L), Optional.of(800L)));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_000L), Optional.of(799L)));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_000L), Optional.of(1_501L)));
        // A daemon's uint64 above Long.MAX_VALUE reads as negative
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(-1L), Optional.of(800L)));
    }

    // A message B of a maker without the agreement has no rates
    @Test
    void missingRatesAreRefused() {
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.empty(), Optional.empty()));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.of(1_000L), Optional.empty()));
        assertNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.empty(), Optional.of(800L)));
        assertThat(catchNotAgreed(() -> MuSigFeeRateAgreement.toRatesInRanges(RANGES, Optional.empty(),
                Optional.empty()))).hasMessageContaining("before the fee rate agreement");
    }

    @Test
    void theMakersNegotiationCarriesTheTakersRangesAndTheTakersNone() {
        FeeRateNegotiation makers = MuSigFeeRateAgreement.toMakersNegotiation(RANGES);

        assertThat(makers.getPeersDepositTxFeeRateRange().getMinSatPerKwu()).isEqualTo(1_000);
        assertThat(makers.getPeersDepositTxFeeRateRange().getMaxSatPerKwu()).isEqualTo(1_800);
        assertThat(makers.getPeersPreparedTxFeeRateRange().getMinSatPerKwu()).isEqualTo(800);
        assertThat(makers.getPeersPreparedTxFeeRateRange().getMaxSatPerKwu()).isEqualTo(1_500);
        assertThat(makers.hasMaxFeeRate()).isFalse();

        FeeRateNegotiation takers = MuSigFeeRateAgreement.toTakersNegotiation();
        assertThat(takers.hasPeersDepositTxFeeRateRange()).isFalse();
        assertThat(takers.hasPeersPreparedTxFeeRateRange()).isFalse();
        assertThat(takers.hasMaxFeeRate()).isFalse();
    }

    // The daemon's refusal becomes no agreement for the trade, and the failure policy still sees the daemon's
    // permanent outcome, so the setup fails instead of being retried
    @Test
    void aDaemonFeeRateMismatchFailsTheSetupAsNotAgreed() {
        StatusRuntimeException mismatch = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_FEE_RATE_MISMATCH, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        Throwable thrown = catchNotAgreed(() -> MuSigFeeRateAgreement.refusingDisagreement("InitTrade",
                Set.of(MusigdReason.FEE_RATE_MISMATCH), () -> {
                    throw mismatch;
                }));

        assertThat(thrown).hasCause(mismatch);
        assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.BEFORE_COMMIT_POINT, thrown, false))
                .isEqualTo(MuSigStepDecision.FAIL);
        // Only a found daemon error gives RECONCILE after the marker; without it the decision would be ALERT
        assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.MARKER_WRITTEN, thrown, false))
                .isEqualTo(MuSigStepDecision.RECONCILE);
    }

    // Another reason, for example a retryable one, keeps its own decision
    @Test
    void anotherDaemonErrorPassesUnchanged() {
        StatusRuntimeException retryable = MusigdTestFailures.retryable();

        assertThatThrownBy(() -> MuSigFeeRateAgreement.refusingDisagreement("InitTrade",
                Set.of(MusigdReason.FEE_RATE_MISMATCH), () -> {
                    throw retryable;
                })).isSameAs(retryable);
        assertThat(MuSigFeeRateAgreement.refusingDisagreement("InitTrade", Set.of(MusigdReason.FEE_RATE_MISMATCH),
                () -> "answer")).isEqualTo("answer");
    }

    // Rules 4 and 5: a prepared rate whose fees do not fit the trade is no agreement. BP + SP is 200,000 sat and the
    // seller deposit 50,000 sat (MuSigDepositParamsTest has the boundaries)
    @Test
    void ratesWhoseFeesDoNotFitTheTradeAreNotAgreed() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.25)));
        MuSigDepositParams depositParams = MuSigDepositParams.fromContract(100_000,
                MuSigSecurityDeposits.compute(offer, 100_000),
                MuSigTradeFee.compute(100_000, true, MuSigTradeFee.SCHEDULE));

        MuSigFeeRateAgreement.checkFeesFit(depositParams, 7_751);
        // Over the presigned fee budget
        assertThat(catchNotAgreed(() -> MuSigFeeRateAgreement.checkFeesFit(depositParams, 7_752)))
                .hasCauseInstanceOf(IllegalArgumentException.class);
        // Over the budget and over half of the seller deposit for the SwapTx fee
        assertNotAgreed(() -> MuSigFeeRateAgreement.checkFeesFit(depositParams, 56_307));
    }

    private static void assertNotAgreed(ThrowingCallable callable) {
        catchNotAgreed(callable);
    }

    private static Throwable catchNotAgreed(ThrowingCallable callable) {
        Throwable[] thrown = new Throwable[1];
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(TradeProtocolException.class, e -> {
                    assertThat(e.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
                    thrown[0] = e;
                });
        return thrown[0];
    }
}
