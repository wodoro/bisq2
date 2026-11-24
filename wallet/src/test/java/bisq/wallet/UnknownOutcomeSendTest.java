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

package bisq.wallet;

import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// wallet-state.md, Broadcast failure of a send rule 8: which listed transaction can be the payment
class UnknownOutcomeSendTest {
    private static final String ADDRESS = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080";
    private static final long AMOUNT = 10_000;
    private static final long START = 1_800_000_000L;

    @Test
    void aBech32AddressMatchesInAnyCaseAndABase58OneOnlyExactly() {
        String base58 = "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn";
        UnknownOutcomeSend upper = send(ADDRESS.toUpperCase(), Set.of());
        UnknownOutcomeSend legacy = send(base58, Set.of());

        assertEquals(List.of("a"), txIds(upper, List.of(tx("a", ADDRESS, AMOUNT, START, false))));
        assertEquals(List.of(), txIds(legacy, List.of(tx("b", base58.toLowerCase(), AMOUNT, START, false))));
        assertEquals(List.of("b"), txIds(legacy, List.of(tx("b", base58, AMOUNT, START, false))));
    }

    @Test
    void anIncomingPaymentAnotherValueAndAListedOneAreNoCandidates() {
        UnknownOutcomeSend send = send(ADDRESS, Set.of("listed"));

        List<String> candidates = txIds(send, List.of(
                tx("incoming", ADDRESS, AMOUNT, START, true),
                tx("other-value", ADDRESS, AMOUNT + 1, START, false),
                tx("listed", ADDRESS, AMOUNT, START, false),
                tx("z", ADDRESS, AMOUNT, START, false),
                tx("y", ADDRESS, AMOUNT, START, false)));

        assertEquals(List.of("y", "z"), candidates, "sorted");
    }

    // A confirmed transaction is dated by its block, which can lie before the start of the send, and 0 is no date
    @Test
    void theDateOfATransactionIsNotRead() {
        UnknownOutcomeSend send = send(ADDRESS, Set.of());

        List<String> candidates = txIds(send, List.of(
                tx("earlier", ADDRESS, AMOUNT, START - 7200, false),
                tx("undated", ADDRESS, AMOUNT, 0, false)));

        assertEquals(List.of("earlier", "undated"), candidates);
    }

    @Test
    void onlyAPendingOrBlockedCheckBlocksASend() {
        for (UnknownOutcomeSend.Phase phase : UnknownOutcomeSend.Phase.values()) {
            boolean blocks = switch (phase) {
                case CHECKING, WAITING_FOR_SYNC, WAITING_FOR_WAIT_LIMIT, CHECK_FAILED, SEVERAL_CANDIDATES, RECORDED -> true;
                case NOT_SENT, NO_LONGER_TRACKED, RECORDED_UNBLOCKED, OUTCOME_UNKNOWN, SENT, CONFIRMED -> false;
            };
            assertEquals(blocks, phase.blocksSend(), phase.name());
        }
        assertTrue(UnknownOutcomeSend.Phase.RECORDED.isCheckable());
        assertTrue(UnknownOutcomeSend.Phase.CHECK_FAILED.isCheckable());
        assertTrue(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES.isCheckable(), "one of them can be gone later");
        assertFalse(UnknownOutcomeSend.Phase.CHECKING.isAnswered());
    }

    // A check which runs, or waits for the daemon's wait limit, ends by itself
    @Test
    void theUserCanEndTheWaitOfABlockedCheckAndOfOneWhichWaitsForTheSync() {
        for (UnknownOutcomeSend.Phase phase : UnknownOutcomeSend.Phase.values()) {
            boolean canStop = switch (phase) {
                case WAITING_FOR_SYNC, CHECK_FAILED, SEVERAL_CANDIDATES, RECORDED -> true;
                case CHECKING, WAITING_FOR_WAIT_LIMIT, NOT_SENT, NO_LONGER_TRACKED, RECORDED_UNBLOCKED,
                     OUTCOME_UNKNOWN, SENT, CONFIRMED -> false;
            };
            assertEquals(canStop, phase.canStopWaiting(), phase.name());
        }
    }

    // One which left the list, and those of the earlier send, can still confirm
    @Test
    void theOtherTransactionsAreThoseOfNoCurrentCandidate() {
        UnknownOutcomeSend earlier = new UnknownOutcomeSend(1, ADDRESS, AMOUNT, 0, Set.of(), Optional.empty(),
                UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of("c"), Set.of("c"), Optional.empty());
        UnknownOutcomeSend send = new UnknownOutcomeSend(2, ADDRESS, AMOUNT, 0, Set.of(), Optional.of(earlier),
                UnknownOutcomeSend.Phase.SENT, List.of("b"), Set.of("a", "b"), Optional.empty());

        assertEquals(List.of("a", "c"), send.otherTxIds());
        assertEquals(List.of("a", "b", "c"), send.knownTxIds());
        assertEquals(List.of(), earlier.otherTxIds());
    }

    // The record of the retry says nothing of the earlier payment
    @Test
    void aRecordedRetryOfAPaymentOfUnknownOutcomeStaysOfUnknownOutcome() {
        UnknownOutcomeSend stopped = send(ADDRESS, Set.of()).outcomeUnknown();

        UnknownOutcomeSend held = stopped.withRecordedRetry(2, "b");

        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of("b"), held.candidateTxIds());
        assertEquals(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED,
                send(ADDRESS, Set.of()).noLongerTracked(List.of("a")).withRecordedRetry(2, "b").phase());
    }

    private static UnknownOutcomeSend send(String address, Set<String> txIdsBefore) {
        return UnknownOutcomeSend.startCheck(1, address, AMOUNT, 0, txIdsBefore);
    }

    private static List<String> txIds(UnknownOutcomeSend send, List<Transaction> listed) {
        return send.findCandidates(listed).stream().map(Transaction::getTxId).toList();
    }

    private static Transaction tx(String txId, String address, long value, long epochSecond, boolean incoming) {
        return new Transaction(txId, List.of(), List.of(new TransactionOutput(value, address, new byte[0], false)), 0,
                0, new Date(epochSecond * 1000), 0, value + 141, incoming);
    }
}
