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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.offer.Direction;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

// closed-trades.md rule 13g, record BT-40
class MuSigAccountDataRedactionTest {
    private static final int NUM_DAYS = 90;
    // The take offer date of MuSigTestTrades, so that the age of a trade without a completed date is set by now
    private static final long TAKE_OFFER_DATE = 1_700_000_000_000L;
    private static final long NOW = TAKE_OFFER_DATE + TimeUnit.DAYS.toMillis(400);
    private static final long OLD = NOW - TimeUnit.DAYS.toMillis(NUM_DAYS) - 1;

    // The final states whose data the rule may remove, and the final states which keep it. A state which is not final
    // keeps its data (isDue reads MuSigTradeState.isFinalState), so a new final state needs a decision in one of them
    private static final Set<MuSigTradeState> REDACTABLE = EnumSet.of(
            MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
            MuSigTradeState.FAILED,
            MuSigTradeState.FAILED_AT_PEER);
    private static final Set<MuSigTradeState> FINAL_KEEPS_DATA = EnumSet.of(
            MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PENALTY_CLOSED_TRADE);

    @ParameterizedTest
    @EnumSource(MuSigTradeState.class)
    void everyStateHasADecisionWhetherItsDataCanBeRemoved(MuSigTradeState state) {
        MuSigTrade trade = trade(state, Optional.of(OLD));

        assertThat(MuSigAccountDataRedaction.isDue(trade, NUM_DAYS, NOW)).isEqualTo(REDACTABLE.contains(state));
        if (state.isFinalState()) {
            assertThat(REDACTABLE.contains(state) != FINAL_KEEPS_DATA.contains(state))
                    .as("one decision for the final state %s", state).isTrue();
        }
        if (REDACTABLE.contains(state)) {
            assertThat(state.isFinalState()).isTrue();
            assertThat(state.isWarningPathClosure()).isFalse();
        }
    }

    @Test
    void aCompletedTradeIsDueOnlyOnceItsCompletedDateIsOlderThanTheSetting() {
        long limit = NOW - TimeUnit.DAYS.toMillis(NUM_DAYS);

        assertThat(isDue(MuSigTradeState.BUYER_CLOSED_TRADE, limit - 1)).isTrue();
        assertThat(isDue(MuSigTradeState.BUYER_CLOSED_TRADE, limit)).isFalse();
        assertThat(isDue(MuSigTradeState.BUYER_CLOSED_TRADE, limit + TimeUnit.DAYS.toMillis(1))).isFalse();
        // The completed date counts, not the older take offer date
        assertThat(isDue(MuSigTradeState.BUYER_CLOSED_TRADE, NOW - TimeUnit.DAYS.toMillis(10))).isFalse();
    }

    // A trade which never completed has no completed date; its take offer date counts with the setting held between
    // 45 and 90 days, as for Bisq Easy
    @ParameterizedTest
    @CsvSource({"30, 45", "60, 60", "90, 90", "200, 90", "365, 90"})
    void aTradeWithoutCompletedDateIsDueAfterTheClampedDaysFromItsTakeOfferDate(int numDays, int clampedDays) {
        MuSigTrade failed = trade(MuSigTradeState.FAILED, Optional.empty());
        long limit = TAKE_OFFER_DATE + TimeUnit.DAYS.toMillis(clampedDays);

        assertThat(MuSigAccountDataRedaction.isDue(failed, numDays, limit)).isFalse();
        assertThat(MuSigAccountDataRedaction.isDue(failed, numDays, limit + 1)).isTrue();
    }

    @Test
    void disputeEvidenceIsNeverDue() {
        MuSigTrade committedFailed = trade(MuSigTradeState.FAILED, Optional.empty());
        committedFailed.markDepositSigningStarted(TAKE_OFFER_DATE);
        MuSigTrade committedFailedAtPeer = trade(MuSigTradeState.FAILED_AT_PEER, Optional.empty());
        committedFailedAtPeer.markDepositSigningStarted(TAKE_OFFER_DATE);
        // The peer's report of a reclaim is not a chain fact
        MuSigTrade reclaimedAtPeer = trade(MuSigTradeState.FAILED_AT_PEER, Optional.empty());
        reclaimedAtPeer.markDepositSigningStarted(TAKE_OFFER_DATE);
        reclaimedAtPeer.setPeersErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "", "reclaimed");

        assertThat(MuSigAccountDataRedaction.isDue(committedFailed, NUM_DAYS, NOW)).isFalse();
        assertThat(MuSigAccountDataRedaction.isDue(committedFailedAtPeer, NUM_DAYS, NOW)).isFalse();
        assertThat(MuSigAccountDataRedaction.isDue(reclaimedAtPeer, NUM_DAYS, NOW)).isFalse();
        for (MuSigTradeState closure : EnumSet.of(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)) {
            assertThat(MuSigAccountDataRedaction.isDue(trade(closure, Optional.of(OLD)), NUM_DAYS, NOW)).isFalse();
            assertThat(MuSigAccountDataRedaction.isDue(replaced(closure), NUM_DAYS, NOW)).isFalse();
        }
    }

    // Its own daemon reclaimed the deposit inputs, so its DepositTx can never be on chain
    @Test
    void aCommittedTradeWhoseOwnDaemonReclaimedTheDepositIsDue() {
        MuSigTrade reclaimed = trade(MuSigTradeState.FAILED, Optional.empty());
        reclaimed.markDepositSigningStarted(TAKE_OFFER_DATE);
        reclaimed.setErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "", "reclaimed");

        assertThat(MuSigAccountDataRedaction.isDue(reclaimed, NUM_DAYS, NOW)).isTrue();
    }

    // A closure of the Warning path keeps its data, also the own Claim and the Penalty, which are no evidence
    @Test
    void aClosureOfTheWarningPathIsNeverDue() {
        for (MuSigTradeState closure : EnumSet.of(MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
                MuSigTradeState.PENALTY_CLOSED_TRADE)) {
            MuSigTrade replaced = replaced(closure);

            assertThat(MuSigClosedTrade.isDisputeEvidence(replaced)).isFalse();
            assertThat(MuSigAccountDataRedaction.isDue(replaced, NUM_DAYS, NOW)).isFalse();
            assertThat(MuSigAccountDataRedaction.needsClosureRead(replaced)).isFalse();
        }
    }

    // The status of an earlier read can only exclude a trade, never let it through
    @Test
    void aStatusOnTheWarningPathFromAnEarlierReadExcludesTheTrade() {
        MuSigTrade trade = trade(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(OLD));
        trade.setDaemonTradeStatus(status(MuSigDaemonTradeStatus.Status.LIVE, "SellersWarning", Optional.empty(),
                true));

        assertThat(MuSigAccountDataRedaction.isDue(trade, NUM_DAYS, NOW)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(MuSigDisputeState.class)
    void anOpenOrRequestedDisputeKeepsTheData(MuSigDisputeState disputeState) {
        MuSigTrade trade = trade(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, Optional.of(OLD));
        trade.getTradeDispute().setDisputeState(disputeState);
        boolean due = EnumSet.of(MuSigDisputeState.NO_DISPUTE, MuSigDisputeState.MEDIATION_CLOSED,
                MuSigDisputeState.ARBITRATION_CLOSED).contains(disputeState);

        assertThat(MuSigAccountDataRedaction.isDue(trade, NUM_DAYS, NOW)).isEqualTo(due);
    }

    // A trader who rejected the result of a closed mediation can still ask for arbitration
    // (MuSigTradeDisputeService.requestArbitration), whose arbitrator asks both traders for the payment details. The
    // closed arbitration ends that
    @ParameterizedTest
    @CsvSource({"MEDIATION_CLOSED, true, false, false",
            "MEDIATION_CLOSED, false, true, false",
            "MEDIATION_CLOSED, false, false, true",
            "ARBITRATION_CLOSED, true, true, true",
            "NO_DISPUTE, false, false, true"})
    void aRejectedResultOfAClosedMediationKeepsTheDataUntilTheArbitrationClosed(MuSigDisputeState disputeState,
                                                                                boolean iRejected,
                                                                                boolean peerRejected,
                                                                                boolean due) {
        MuSigTrade trade = trade(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, Optional.of(OLD));
        trade.getTradeDispute().setDisputeState(disputeState);
        if (iRejected) {
            trade.getMyself().setMediationResultRejected();
        }
        if (peerRejected) {
            trade.getPeer().setMediationResultRejected();
        }

        assertThat(MuSigAccountDataRedaction.isDue(trade, NUM_DAYS, NOW)).isEqualTo(due);
    }

    @Test
    void aTradeIsDueOnlyWhileItHoldsAPayloadOrAQueuedMessage() {
        MuSigTrade nothing = trade(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(OLD));
        nothing.getMyself().redactAccountPayload();
        nothing.getPeer().redactAccountPayload();
        MuSigTrade ownOnly = trade(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(OLD));
        ownOnly.getPeer().redactAccountPayload();
        MuSigTrade queueOnly = withQueuedMessage(MuSigTradeState.BUYER_CLOSED_TRADE);
        queueOnly.getMyself().redactAccountPayload();
        queueOnly.getPeer().redactAccountPayload();

        assertThat(MuSigAccountDataRedaction.isDue(nothing, NUM_DAYS, NOW)).isFalse();
        assertThat(MuSigAccountDataRedaction.isDue(ownOnly, NUM_DAYS, NOW)).isTrue();
        assertThat(queueOnly.getEventQueue()).hasSize(1);
        assertThat(MuSigAccountDataRedaction.isDue(queueOnly, NUM_DAYS, NOW)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(MuSigTradeState.class)
    void onlyAClosureWhichMusigdCanStillReplaceNeedsARead(MuSigTradeState state) {
        assertThat(MuSigAccountDataRedaction.needsClosureRead(trade(state, Optional.of(OLD))))
                .isEqualTo(MuSigDaemonClosure.mayChangeClosure(state));
    }

    @Test
    void aClosureWhichMusigdReplacedNeedsNoRead() {
        assertThat(MuSigAccountDataRedaction.needsClosureRead(replaced(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)))
                .isFalse();
    }

    @ParameterizedTest
    @MethodSource("closureReports")
    void onlyAPositiveReportLetsAChangeableClosureLoseItsData(MuSigDaemonTradeStatus status, boolean positive) {
        assertThat(MuSigAccountDataRedaction.isPositiveClosureReport(status)).isEqualTo(positive);
    }

    private static Stream<Arguments> closureReports() {
        MuSigDaemonTradeStatus.Status live = MuSigDaemonTradeStatus.Status.LIVE;
        return Stream.of(
                Arguments.of(status(live, "TradeClosed:Cooperative", Optional.empty(), true), true),
                Arguments.of(status(live, "TradeClosed:Forced", Optional.empty(), true), true),
                Arguments.of(status(live, "TradeClosed:Custom", Optional.empty(), true), true),
                // Both payouts unspent, a Warning Tx waiting for its answer, no snapshot yet or an older daemon
                Arguments.of(status(live, "TradeClosed:Cooperative", Optional.empty(), false), false),
                Arguments.of(status(live, "TradeClosed:Forced", Optional.empty(), false), false),
                Arguments.of(status(live, "TradeClosed:Custom", Optional.empty(), false), false),
                // A daemon without GetTradeStatus
                Arguments.of(MuSigDaemonTradeStatus.unknown(), false),
                Arguments.of(status(MuSigDaemonTradeStatus.Status.UNLOADABLE, "", Optional.empty(), true), false),
                Arguments.of(status(MuSigDaemonTradeStatus.Status.ABORTED, "", Optional.empty(), true), false),
                Arguments.of(status(MuSigDaemonTradeStatus.Status.DEGRADED, "TradeClosed:Cooperative",
                        Optional.empty(), true), false),
                Arguments.of(status(MuSigDaemonTradeStatus.Status.SETUP, "TradeClosed:Cooperative",
                        Optional.empty(), true), false),
                Arguments.of(status(MuSigDaemonTradeStatus.Status.UNKNOWN, "TradeClosed:Cooperative",
                        Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed:SomethingNew", Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed", Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed:Cooperative", Optional.of("Reorged"), true), false),
                Arguments.of(status(live, "TradeClosed:Cooperative", Optional.of("StaleStore"), true), false),
                Arguments.of(status(live, "TradeClosed:Forced", Optional.of("ConflictingSwap"), true), false),
                Arguments.of(status(live, "BuyersWarning", Optional.empty(), true), false),
                Arguments.of(status(live, "SellersWarning", Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed:BuyersRedirect", Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed:SellersClaim", Optional.empty(), true), false),
                Arguments.of(status(live, "TradeClosed:Penalty", Optional.empty(), true), false),
                Arguments.of(status(live, "Deposit", Optional.empty(), true), false));
    }

    private static boolean isDue(MuSigTradeState state, long completedDate) {
        return MuSigAccountDataRedaction.isDue(trade(state, Optional.of(completedDate)), NUM_DAYS, NOW);
    }

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status,
                                                 String state,
                                                 Optional<String> errorState,
                                                 boolean warningObligationsEnded) {
        return new MuSigDaemonTradeStatus(status, state, errorState, 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE,
                0, Optional.empty(), warningObligationsEnded);
    }

    // A buyer's trade whose closure musigd replaced with a closure of the Warning path
    private static MuSigTrade replaced(MuSigTradeState closure) {
        MuSigTrade trade = trade(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(OLD));
        trade.setWarningPathClosure(closure);
        return trade;
    }

    // The buyer as maker, with the account data of both traders, as after the deposit messages
    private static MuSigTrade trade(MuSigTradeState state, Optional<Long> completedDate) {
        try {
            MuSigTrade created = MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true);
            MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder().setState(state.name()).build());
            completedDate.ifPresent(trade::setTradeCompletedDate);
            trade.getMyself().setAccountPayload(accountPayload("my-account"));
            trade.getPeer().setAccountPayload(accountPayload("peer-account"));
            return trade;
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MuSigTrade withQueuedMessage(MuSigTradeState state) {
        try {
            MuSigTrade created = trade(state, Optional.of(OLD));
            CooperativeClosureMessage_G queued = new CooperativeClosureMessage_G("queued-message",
                    created.getId(),
                    MuSigProtocol.VERSION,
                    created.getPeer().getNetworkId(),
                    created.getMyself().getNetworkId(),
                    new ByteArray(MuSigTestKeys.scalar(5)));
            MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                    .addQueuedTradeMessages(queued.toValueProto(false))
                    .build());
            return trade;
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static NationalBankAccountPayload accountPayload(String id) {
        return new NationalBankAccountPayload(id, "DE", "EUR", Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), "DE902", Optional.empty(), Optional.empty());
    }
}
