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


package bisq.trade.mu_sig.protocol;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import org.junit.jupiter.api.Test;
import com.google.protobuf.ByteString;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt.Decision.KEEP;
import static bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt.Decision.KEEP_AND_FORGET_ABSENT_READ;
import static bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt.Decision.KEEP_AS_FIRST_ABSENT_READ;
import static bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt.Decision.RELEASE;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class MuSigAcceptanceDoubtTest {
    private static final MuSigDaemonProblem RECORD = new MuSigDaemonProblem(
            MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED,
            MuSigStepDecision.RECONCILE, 1, 1_000, 1_000, Optional.empty());

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status, String state) {
        return new MuSigDaemonTradeStatus(status, state, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }

    private static MuSigDaemonTradeStatus live(String state) {
        return status(MuSigDaemonTradeStatus.Status.LIVE, state);
    }

    private static MuSigAcceptanceDoubt.Read read(MuSigDaemonTradeStatus status,
                                                  long sentSeconds,
                                                  long answeredSeconds) {
        return new MuSigAcceptanceDoubt.Read(status, SECONDS.toNanos(sentSeconds), SECONDS.toNanos(answeredSeconds), 3,
                false);
    }

    private static Optional<MuSigAcceptanceDoubt.AbsentRead> firstAnsweredAt(long seconds) {
        return Optional.of(new MuSigAcceptanceDoubt.AbsentRead(SECONDS.toNanos(seconds), 3, RECORD));
    }

    @Test
    void aFirstAbsentReadInASignableStateStartsARun() {
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 0, 1), RECORD, 3, false, Optional.empty()))
                .isEqualTo(KEEP_AS_FIRST_ABSENT_READ);
        assertThat(MuSigAcceptanceDoubt.decide(read(live("BuyerReadyToRelease"), 0, 1), RECORD, 3, false,
                Optional.empty())).isEqualTo(KEEP_AS_FIRST_ABSENT_READ);
    }

    // The second read must be sent 75 s after the answer of the first: a call which musigd had received when it
    // answered reached its handler within 15 s and signs within 60 s of that, or never
    @Test
    void theSecondReadReleasesFromSeventyFiveSecondsAfterTheFirstAnswer() {
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 124, 125), RECORD, 3, false, firstAnsweredAt(50)))
                .isEqualTo(KEEP);
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 125, 126), RECORD, 3, false, firstAnsweredAt(50)))
                .isEqualTo(RELEASE);
    }

    // A first read which took 50 s: its send at 0 does not count, its answer at 50 does
    @Test
    void theWaitCountsFromTheAnswerOfTheFirstReadNotFromItsSend() {
        MuSigAcceptanceDoubt.Read first = read(live("Deposit"), 0, 50);
        assertThat(MuSigAcceptanceDoubt.decide(first, RECORD, 3, false, Optional.empty()))
                .isEqualTo(KEEP_AS_FIRST_ABSENT_READ);

        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 100, 101), RECORD, 3, false, firstAnsweredAt(50)))
                .isEqualTo(KEEP);
    }

    // The trade service keeps the first read of a run: a read which replaced it at every 60 s tick would always be
    // younger than 75 s, and nothing would ever be released
    @Test
    void aKeptRunStaysWithItsFirstRead() {
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 60, 61), RECORD, 3, false, firstAnsweredAt(1)))
                .isEqualTo(KEEP);
    }

    @Test
    void anAcceptanceWhichRanOrARewrittenRecordEndsTheRun() {
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 200, 201), RECORD, 4, false, firstAnsweredAt(1)))
                .as("an acceptance entered the protocol since the first read")
                .isEqualTo(KEEP_AND_FORGET_ABSENT_READ);
        MuSigDaemonProblem rewritten = RECORD.withAnotherAttempt(2_000);
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 200, 201), rewritten, 3, false,
                firstAnsweredAt(1))).as("the record changed since the first read")
                .isEqualTo(KEEP_AS_FIRST_ABSENT_READ);
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 200, 201), RECORD, 3, true, firstAnsweredAt(1)))
                .as("an acceptance is pending")
                .isEqualTo(KEEP_AND_FORGET_ABSENT_READ);
    }

    // A read during which an acceptance ran or was pending cannot start a run
    @Test
    void aReadDuringAnAcceptanceStartsNoRun() {
        MuSigAcceptanceDoubt.Read whilePending = new MuSigAcceptanceDoubt.Read(live("Deposit"), 0, 1, 3, true);
        assertThat(MuSigAcceptanceDoubt.decide(whilePending, RECORD, 3, false, Optional.empty()))
                .isEqualTo(KEEP_AND_FORGET_ABSENT_READ);
        assertThat(MuSigAcceptanceDoubt.decide(read(live("Deposit"), 0, 1), RECORD, 4, false, Optional.empty()))
                .isEqualTo(KEEP_AND_FORGET_ABSENT_READ);
    }

    @Test
    void aPayoutKeepsTheDoubtAndEndsTheRun() {
        MuSigDaemonTradeStatus withPayout = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "CustomPayoutSigned", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout("tx", 1, 1, 1, false,
                        MuSigDaemonTradeStatus.SendState.SIGNED)));
        assertThat(MuSigAcceptanceDoubt.decide(read(withPayout, 200, 201), RECORD, 3, false, firstAnsweredAt(1)))
                .isEqualTo(KEEP_AND_FORGET_ABSENT_READ);
    }

    // setup, unloadable states aside: a status other than live or degraded, such as "unsettled" of a stored row in
    // doubt (UNKNOWN to bisq2), is no read and breaks no run
    @Test
    void aStatusOtherThanLiveOrDegradedIsNoRead() {
        for (MuSigDaemonTradeStatus.Status other : new MuSigDaemonTradeStatus.Status[]{
                MuSigDaemonTradeStatus.Status.UNKNOWN, MuSigDaemonTradeStatus.Status.SETUP}) {
            assertThat(MuSigAcceptanceDoubt.decide(read(status(other, "Deposit"), 200, 201), RECORD, 3, false,
                    firstAnsweredAt(1))).as(other.name()).isEqualTo(KEEP);
        }
        assertThat(MuSigAcceptanceDoubt.decide(read(status(MuSigDaemonTradeStatus.Status.DEGRADED, "Deposit"), 200,
                201), RECORD, 3, false, firstAnsweredAt(1))).isEqualTo(RELEASE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SellerReadyToRelease", "BuyersWarning", "SellersWarning", "TradeClosed:Cooperative",
            "TradeClosed:Forced", "TradeClosed:SellersRedirect"})
    void oneReadWithoutAPayoutPastTheSignableStatesReleases(String state) {
        assertThat(MuSigAcceptanceDoubt.decide(read(live(state), 0, 1), RECORD, 3, false, Optional.empty()))
                .isEqualTo(RELEASE);
    }

    // Fail closed: an empty state (a daemon without the field), Init, or a state which bisq2 does not know
    @ParameterizedTest
    @ValueSource(strings = {"", "Init", "CustomPayoutSigned", "ANewState", "TradeClosed"})
    void aStateWhichIsNotKnownAsSignableOrUnsignableIsNoRead(String state) {
        assertThat(MuSigAcceptanceDoubt.decide(read(live(state), 200, 201), RECORD, 3, false, firstAnsweredAt(1)))
                .isEqualTo(KEEP);
    }
    // The rows which end the doubt without a daemon fact. Each makes a signature of this acceptance impossible for
    // good, so an earlier signing call can no longer be used by the trade
    @Test
    void eachRowWhichMakesTheAcceptanceImpossibleForGoodReleases() throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigSettlementDriver.Role role = MuSigSettlementDriver.Role.BUYER_AS_TAKER;

        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(
                driver.newMediatedTrade(role, MuSigTradeState.CUSTOM_PAYOUT_SIGNED)))
                .as("past the signing states").isTrue();

        MuSigTrade ownRejection = driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        ownRejection.getMyself().setMediationResultRejected();
        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(ownRejection)).as("own rejection").isTrue();

        MuSigTrade peerRejection = driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        peerRejection.getPeer().setMediationResultRejected();
        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(peerRejection)).as("peer rejection").isTrue();

        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(withOwnCustomPayoutPsbt(
                driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT)))).as("own PSBT").isTrue();

        MuSigTrade withoutResult = driver.newTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        withoutResult.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(withoutResult))
                .as("closed mediation whose result cannot be signed").isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = MuSigDisputeState.class, names = {"ARBITRATION_REQUESTED", "ARBITRATION_OPEN",
            "ARBITRATION_CLOSED"})
    void anArbitrationMakesTheAcceptanceImpossibleForGood(MuSigDisputeState disputeState) throws Exception {
        MuSigTrade trade = new MuSigSettlementDriver().newMediatedTrade(MuSigSettlementDriver.Role.SELLER_AS_MAKER,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        trade.getTradeDispute().setDisputeState(disputeState);

        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(trade)).isTrue();
    }

    // A signable closed mediation, an open one and a reopened one can still lead to a signature of this result: the
    // reopened mediation can close again with the stored result, so it does not end the doubt
    @ParameterizedTest
    @EnumSource(value = MuSigDisputeState.class, names = {"MEDIATION_CLOSED", "MEDIATION_OPEN", "MEDIATION_RE_OPENED"})
    void aMediationWhichCanStillBeSignedDoesNotEndTheDoubt(MuSigDisputeState disputeState) throws Exception {
        MuSigTrade trade = new MuSigSettlementDriver().newMediatedTrade(MuSigSettlementDriver.Role.BUYER_AS_MAKER,
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getTradeDispute().setDisputeState(disputeState);

        assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(trade)).isFalse();
    }

    // The own PSBT of a custom payout, as a completed acceptance stores it
    private static MuSigTrade withOwnCustomPayoutPsbt(MuSigTrade trade) throws Exception {
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder();
        bisq.trade.protobuf.TradeParty.Builder myself = trade.isMaker()
                ? builder.getMakerBuilder()
                : builder.getTakerBuilder();
        bisq.trade.protobuf.CustomPayoutPsbt psbt = bisq.trade.protobuf.CustomPayoutPsbt.newBuilder()
                .setPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .setTxId(MuSigTestPsbts.TX_ID)
                .setBuyersPayoutAmountIncludingFee(MuSigTestPsbts.BUYER_OUTPUT)
                .setSellersPayoutAmountIncludingFee(MuSigTestPsbts.SELLER_OUTPUT)
                .build();
        myself.getMuSigTradePartyBuilder().setCustomPayoutData(
                bisq.trade.protobuf.MuSigCustomPayoutPartyData.newBuilder().setMyCustomPayoutPsbt(psbt));
        MuSigTrade restored = MuSigTrade.fromProto(builder.build());
        assertThat(restored.getMyself().getCustomPayoutData()).isPresent();
        return restored;
    }
}
