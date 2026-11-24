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

package bisq.desktop.main.content.wallet.send;

import bisq.common.monetary.Coin;
import bisq.i18n.Res;
import bisq.wallet.UnknownOutcomeSend;
import bisq.wallet.WalletException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WalletSendCheckTextsTest {
    private static final String ADDRESS = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq";
    private static final String AMOUNT = "0.50000000 BTC";
    private static final String TX_ID = "a".repeat(64);
    private static final String OTHER_TX_ID = "b".repeat(64);

    @BeforeAll
    static void setUpRes() {
        Res.setAndApplyLanguageTag("en");
    }

    @ParameterizedTest
    @EnumSource(UnknownOutcomeSend.Phase.class)
    void everyTextNamesThePaymentAndLeavesNoPlaceholder(UnknownOutcomeSend.Phase phase) {
        String text = WalletSendCheckTexts.message(send(phase, List.of(TX_ID)));

        assertThat(text).contains(AMOUNT).contains(ADDRESS).doesNotContainPattern("\\{\\d}");
        assertThat(WalletSendCheckTexts.headline(send(phase, List.of()))).doesNotContain("wallet.send");
    }

    @Test
    void aMessageNamesNoOneAndSeveralTransactions() {
        UnknownOutcomeSend.Phase phase = UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN;

        assertThat(WalletSendCheckTexts.message(send(phase, List.of()))).doesNotContain("Transaction ID");
        assertThat(WalletSendCheckTexts.message(send(phase, List.of(TX_ID)))).endsWith("Transaction ID:\n" + TX_ID);
        assertThat(WalletSendCheckTexts.message(send(phase, List.of(TX_ID, OTHER_TX_ID))))
                .endsWith("Transaction IDs:\n" + TX_ID + "\n" + OTHER_TX_ID);
    }

    // The wallet does not hold the transaction which the check found, so there is none to look for
    @Test
    void aPaymentWhichWasNotSentNamesNoTransaction() {
        assertThat(WalletSendCheckTexts.message(send(UnknownOutcomeSend.Phase.NOT_SENT, List.of(TX_ID))))
                .doesNotContain(TX_ID);
    }

    @Test
    void aMessageNamesTheOtherTransactionsApart() {
        UnknownOutcomeSend send = new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(), Optional.empty(),
                UnknownOutcomeSend.Phase.CONFIRMED, List.of(TX_ID), Set.of(TX_ID, OTHER_TX_ID), Optional.empty());

        String text = WalletSendCheckTexts.message(send);

        assertThat(text).containsSubsequence(TX_ID, Res.get("wallet.send.check.otherTxId"), OTHER_TX_ID);
        assertThat(WalletSendCheckTexts.isWarning(send)).isTrue();
        assertThat(WalletSendCheckTexts.allTxIds(send)).containsExactly(TX_ID, OTHER_TX_ID);
    }

    // A check which runs or waits can hold the transactions of its last answer, or of an earlier payment
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"CHECKING", "WAITING_FOR_SYNC", "WAITING_FOR_WAIT_LIMIT"})
    void aPendingCheckNamesNoTransaction(UnknownOutcomeSend.Phase phase) {
        assertThat(WalletSendCheckTexts.txIds(send(phase, List.of(TX_ID)))).isEmpty();
    }

    @Test
    void anAnswerWithTransactionsSaysWhatTheyAre() {
        for (UnknownOutcomeSend.Phase phase : List.of(UnknownOutcomeSend.Phase.CHECK_FAILED,
                UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED,
                UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN)) {
            assertThat(WalletSendCheckTexts.status(send(phase, List.of(TX_ID)))).as(phase.name())
                    .contains("transaction below").doesNotContain("transactions below");
            assertThat(WalletSendCheckTexts.status(send(phase, List.of(TX_ID, OTHER_TX_ID)))).as(phase.name())
                    .contains("transactions below");
        }
        for (UnknownOutcomeSend.Phase phase : List.of(UnknownOutcomeSend.Phase.CHECK_FAILED,
                UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN)) {
            assertThat(WalletSendCheckTexts.status(send(phase, List.of()))).as(phase.name())
                    .doesNotContain("transaction below").doesNotContain("block explorer");
        }
    }

    // It can be broadcast again at any time, so the text says what happened, not what is known now
    @Test
    void aRecordedPaymentMakesNoClaimWhetherItReachedTheNetwork() {
        UnknownOutcomeSend recorded = send(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, List.of(TX_ID));

        assertThat(WalletSendCheckTexts.headline(recorded)).isEqualTo("Last payment may still confirm");
        for (String text : List.of(WalletSendCheckTexts.status(recorded), WalletSendCheckTexts.status(send(
                UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, List.of(TX_ID, OTHER_TX_ID))), confirm(recorded))) {
            assertThat(text).contains("a broadcast of it ended without a known result").doesNotContain("does not know");
        }
    }

    private static String confirm(UnknownOutcomeSend earlier) {
        return WalletSendCheckTexts.confirmSendAgain(earlier, List.of(), ADDRESS, Coin.asBtcFromValue(50_000_000L));
    }

    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class,
            names = {"NOT_SENT", "NO_LONGER_TRACKED", "RECORDED_UNBLOCKED", "OUTCOME_UNKNOWN"})
    void aSettledPaymentSaysThatBisqAsksAgain(UnknownOutcomeSend.Phase phase) {
        for (List<String> candidates : List.of(List.of(TX_ID), List.of(TX_ID, OTHER_TX_ID))) {
            assertThat(WalletSendCheckTexts.status(send(phase, candidates)))
                    .endsWith("Bisq asks you again before it sends.");
        }
    }

    // Who has to decide whether to pay again must know how to find out
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"WAITING_FOR_SYNC", "CHECK_FAILED",
            "SEVERAL_CANDIDATES", "RECORDED", "NOT_SENT", "NO_LONGER_TRACKED", "RECORDED_UNBLOCKED", "OUTCOME_UNKNOWN"})
    void aStateOfUnknownOutcomeSaysHowToFindOut(UnknownOutcomeSend.Phase phase) {
        assertThat(WalletSendCheckTexts.status(send(phase, List.of(TX_ID)))).containsIgnoringCase("ask the receiver");
        assertThat(WalletSendCheckTexts.status(send(phase, List.of(TX_ID))).contains("block explorer"))
                .isEqualTo(!WalletSendCheckTexts.txIds(send(phase, List.of(TX_ID))).isEmpty());
    }

    // With another transaction, or an earlier payment which may still be made, a broadcast is what pays twice
    @Test
    void aBroadcastCannotPayTwiceOnlyIfNoOtherPaymentIsKnown() {
        UnknownOutcomeSend.Phase recorded = UnknownOutcomeSend.Phase.RECORDED;
        UnknownOutcomeSend withOther = new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(), Optional.empty(),
                recorded, List.of(TX_ID), Set.of(TX_ID, OTHER_TX_ID), Optional.empty());
        UnknownOutcomeSend withEarlier = new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(),
                Optional.of(send(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of())), recorded, List.of(TX_ID),
                Set.of(TX_ID), Optional.empty());

        assertThat(WalletSendCheckTexts.status(send(recorded, List.of(TX_ID)))).contains("cannot pay twice");
        for (UnknownOutcomeSend send : List.of(withOther, withEarlier)) {
            assertThat(WalletSendCheckTexts.status(send)).contains(AMOUNT).contains(ADDRESS)
                    .contains("paid more than once").doesNotContain("cannot pay twice").doesNotContain("instead")
                    .contains("you stop waiting, which the send screen offers about a minute after the send");
        }
    }

    // The button to stop waiting is the other way out
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"WAITING_FOR_SYNC", "CHECK_FAILED", "SEVERAL_CANDIDATES",
            "RECORDED"})
    void aBlockWhichTheUserCanEndSaysSo(UnknownOutcomeSend.Phase phase) {
        for (List<String> candidates : List.of(List.<String>of(), List.of(TX_ID), List.of(TX_ID, OTHER_TX_ID))) {
            assertThat(WalletSendCheckTexts.status(send(phase, candidates)))
                    .contains("you stop waiting, which the send screen offers about a minute after the send");
        }
    }

    // No check answered, so nothing is known of what the wallet holds
    @Test
    void anUnknownOutcomeClaimsNothingAboutTheWallet() {
        assertThat(WalletSendCheckTexts.message(send(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of())))
                .contains("Bisq does not know").contains("may still be sent").doesNotContain("wallet");
    }

    // The screen has a fixed height, and a format character can reorder the text around it
    @Test
    void theTextOfTheDaemonHasNoLineBreakOrFormatCharacter() {
        assertThat(failed(WalletException.Reason.DAEMON_ERROR, Optional.of("a\nb\r\nc\u2028d\u202Ee\u0085f")))
                .endsWith(Res.get("wallet.send.check.reason.daemonError", "a b  c d e f"));
    }

    // The daemon's text can be long; the sentence which keeps the user from paying twice comes before it
    @Test
    void theConsequenceComesBeforeTheReasonOfTheDaemonWhichIsBounded() {
        WalletException failure = new WalletException(WalletException.Reason.DAEMON_ERROR, "log line",
                Optional.of("x".repeat(5_000)), null);
        for (List<String> candidates : List.of(List.<String>of(), List.of(TX_ID))) {
            String text = WalletSendCheckTexts.status(send(UnknownOutcomeSend.Phase.CHECK_FAILED, candidates,
                    Optional.of(failure)));

            assertThat(text.indexOf("the same payment could go out twice")).isPositive()
                    .isLessThan(text.indexOf("xxx"));
            assertThat(text).hasSizeLessThan(700).doesNotContain("log line");
        }
    }

    // The texts of a failed send would read wrong here: "try again" next to "sending again could pay twice", or an error
    // "for the transaction"
    @Test
    void theReasonOfAFailedCheckIsAboutTheCheck() {
        assertThat(failed(WalletException.Reason.CALL_TIMED_OUT, Optional.of("deadline")))
                .endsWith(Res.get("wallet.send.check.reason.timedOut")).doesNotContain("try again");
        assertThat(failed(WalletException.Reason.WALLET_NOT_OPEN, Optional.empty()))
                .endsWith(Res.get("wallet.send.check.reason.locked"));
        assertThat(failed(WalletException.Reason.DAEMON_UNAVAILABLE, Optional.empty()))
                .endsWith(Res.get("wallet.protectWallet.error.daemonUnavailable"));
        assertThat(failed(WalletException.Reason.INVALID_REQUEST, Optional.of("bad txid")))
                .endsWith(Res.get("wallet.send.check.reason.daemonError", "bad txid"));
        assertThat(failed(WalletException.Reason.DAEMON_ERROR, Optional.empty()))
                .endsWith(Res.get("wallet.protectWallet.error.daemonError"));
    }

    @Test
    void theConfirmationNamesBothPaymentsAndTheTransactionsWhichCanStillConfirm() {
        for (UnknownOutcomeSend.Phase phase : List.of(UnknownOutcomeSend.Phase.NOT_SENT,
                UnknownOutcomeSend.Phase.NO_LONGER_TRACKED)) {
            String text = WalletSendCheckTexts.confirmSendAgain(send(phase, List.of(TX_ID)), List.of(),
                    "bc1qother", Coin.asBtcFromValue(1_000L));

            assertThat(text).contains(AMOUNT).contains(ADDRESS).endsWith("Send 0.00001000 BTC to bc1qother now?");
            assertThat(text.contains(TX_ID)).isEqualTo(phase == UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        }
    }

    // Paying someone else too can be what the user wants; paying the same receiver again most likely is not
    @Test
    void theConfirmationSaysHowTheTwoPaymentsRelate() {
        UnknownOutcomeSend earlier = send(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of());
        Coin sameAmount = Coin.asBtcFromValue(50_000_000L);
        Coin otherAmount = Coin.asBtcFromValue(1_000L);

        assertThat(WalletSendCheckTexts.confirmSendAgain(earlier, List.of(), ADDRESS, sameAmount))
                .contains("the receiver is paid more than once").endsWith("Send 0.50000000 BTC to " + ADDRESS + " again now?");
        assertThat(WalletSendCheckTexts.confirmSendAgain(earlier, List.of(), ADDRESS, otherAmount))
                .contains("the receiver gets both").endsWith("Send 0.00001000 BTC to " + ADDRESS + " now?");
        assertThat(WalletSendCheckTexts.confirmSendAgain(earlier, List.of(), "bc1qother", sameAmount))
                .contains("both are paid").doesNotContain("twice");
        assertThat(WalletSendCheckTexts.confirmSendAgainHeadline(earlier, ADDRESS)).isEqualTo("This can pay twice");
        assertThat(WalletSendCheckTexts.confirmSendAgainHeadline(earlier, "bc1qother")).doesNotContain("twice");
    }

    @Test
    void theConfirmationWithOtherPaymentsSpeaksOfAllOfThem() {
        UnknownOutcomeSend earlier = send(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of());
        for (long amount : List.of(50_000_000L, 1_000L)) {
            String withOne = WalletSendCheckTexts.confirmSendAgain(earlier, List.of(earlier), ADDRESS,
                    Coin.asBtcFromValue(amount));
            String withTwo = WalletSendCheckTexts.confirmSendAgain(earlier, List.of(earlier, earlier), ADDRESS,
                    Coin.asBtcFromValue(amount));

            assertThat(withOne).contains("Another payment to the same receiver is not resolved either");
            assertThat(withTwo).contains("Other payments to the same receiver are not resolved either");
            for (String text : List.of(withOne, withTwo)) {
                assertThat(text).contains("gets each of the earlier payments").doesNotContain("gets both")
                        .doesNotContain("the earlier one");
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class,
            names = {"WAITING_FOR_SYNC", "CHECK_FAILED", "SEVERAL_CANDIDATES", "RECORDED"})
    void theQuestionToStopWaitingClaimsNoMoreThanIsKnown(UnknownOutcomeSend.Phase phase) {
        String text = WalletSendCheckTexts.stopWaiting(send(phase, List.of(TX_ID, OTHER_TX_ID)));

        assertThat(text).contains(AMOUNT).contains(ADDRESS).contains(TX_ID).contains(OTHER_TX_ID)
                .contains("Bisq does not know whether").contains("may still be sent or confirm")
                .contains("not cancelled").doesNotContain("no longer tracks")
                .contains("before the next payment and before you repeat this one").doesNotContain("each time");
        assertThat(text.contains("The wallet recorded")).isEqualTo(phase == UnknownOutcomeSend.Phase.RECORDED);
    }

    private static String failed(WalletException.Reason reason, Optional<String> detail) {
        return WalletSendCheckTexts.status(send(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(),
                Optional.of(new WalletException(reason, "log line", detail, null))));
    }

    private static UnknownOutcomeSend send(UnknownOutcomeSend.Phase phase, List<String> candidates) {
        return send(phase, candidates, Optional.empty());
    }

    private static UnknownOutcomeSend send(UnknownOutcomeSend.Phase phase, List<String> candidates,
                                           Optional<Throwable> failure) {
        return new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(), Optional.empty(), phase, candidates,
                Set.copyOf(candidates), failure);
    }
}
