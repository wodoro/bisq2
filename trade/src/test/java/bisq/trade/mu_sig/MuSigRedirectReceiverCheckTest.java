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

import bisq.burningman.AuthorizedBurningmanListByBlock;
import bisq.burningman.BurningmanData;
import bisq.burningman.mu_sig.BurningmanReceiver;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.burningman.mu_sig.BurningmanSnapshots;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.trade.mu_sig.MuSigRedirectReceiverCheck.ReceiverOutput;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// INV-0007-12 (unit part): the arbitrator recomputes the Redirect receivers from its own snapshot
// and the confirmed tx, and accepts only an exact match.
class MuSigRedirectReceiverCheckTest {
    // The bounds of bisq-musig ADR-0003 (FEE_RATE_FLOOR, FEE_RATE_CAP) in sat/kwu.
    private static final long MIN_RATE = 250;
    private static final long MAX_RATE = 250_000;
    private static final long REDIRECT_INPUT_SATS = 1_000_000;
    private static final long RATE = 2_500;
    private static final BurningmanSnapshot SNAPSHOT = MuSigTestTrades.SNAPSHOT;

    @Test
    void redirectThatPaysTheComputedListIsAccepted() {
        List<ReceiverOutput> outputs = paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE);
        assertThat(outputs).hasSize(3);
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, MIN_RATE, MAX_RATE)).isTrue();
    }

    // The rounding correction of computeReceivers goes to the largest receiver, so one more sat to
    // the largest one is the honest list of a slightly lower rate; it pays the burningmen more.
    @Test
    void receiverPaidOneSatMoreIsFlagged() {
        List<ReceiverOutput> outputs = new ArrayList<>(paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE));
        ReceiverOutput smallest = outputs.get(2);
        outputs.set(2, new ReceiverOutput(smallest.scriptPubKey(), smallest.amount() + 1));
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, MIN_RATE, MAX_RATE)).isFalse();
    }

    @Test
    void addressNotInTheSnapshotIsFlagged() {
        List<ReceiverOutput> outputs = new ArrayList<>(paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE));
        ReceiverOutput second = outputs.get(1);
        byte[] foreign = second.scriptPubKey();
        foreign[foreign.length - 1] ^= 1;
        outputs.set(1, new ReceiverOutput(foreign, second.amount()));
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, MIN_RATE, MAX_RATE)).isFalse();

        List<ReceiverOutput> swapped = new ArrayList<>(paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE));
        swapped.set(0, outputs.get(2));
        swapped.set(2, paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE).get(0));
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, swapped, MIN_RATE, MAX_RATE)).isFalse();
    }

    @Test
    void listThatIsCorrectOnlyForARateTheRedirectDidNotPayIsFlagged() {
        // The list of 2,500 sat/kwu includes the 10% receiver. In a tx with 175,000 sat more input the
        // derived rate is about 204,000 sat/kwu, where that receiver is below the minimum output amount.
        List<ReceiverOutput> outputs = paidOutputs(SNAPSHOT, 300_000, RATE);
        assertThat(outputs).hasSize(3);
        assertThat(check(SNAPSHOT, 300_000, outputs, MIN_RATE, MAX_RATE)).isTrue();
        assertThat(check(SNAPSHOT, 475_000, outputs, MIN_RATE, MAX_RATE)).isFalse();
    }

    @Test
    void derivedRateOutsideTheBoundsIsFlagged() {
        List<ReceiverOutput> outputs = paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE);
        long fee = REDIRECT_INPUT_SATS - MuSigRedirectReceiverCheck.ANCHOR_OUTPUT_SATS
                - outputs.stream().mapToLong(ReceiverOutput::amount).sum();
        // 444 + 172 (P2TR) + 124 (P2WPKH) + 128 (P2SH) wu.
        List<Long> candidates = MuSigRedirectReceiverCheck.feeRateCandidates(fee, 868).boxed().toList();
        assertThat(candidates).contains(RATE).hasSizeBetween(1, 2);
        long lowest = candidates.get(0);
        long highest = candidates.get(candidates.size() - 1);

        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, MIN_RATE, lowest - 1)).isFalse();
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, highest + 1, MAX_RATE)).isFalse();
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, outputs, RATE, RATE)).isTrue();
    }

    @Test
    void emptyOrOverspentRedirectIsFlagged() {
        assertThat(check(SNAPSHOT, REDIRECT_INPUT_SATS, List.of(), MIN_RATE, MAX_RATE)).isFalse();
        List<ReceiverOutput> outputs = paidOutputs(SNAPSHOT, REDIRECT_INPUT_SATS, RATE);
        assertThat(check(SNAPSHOT, 1_000, outputs, MIN_RATE, MAX_RATE)).isFalse();
    }

    // A one-receiver Redirect with two rate candidates is accepted when either reproduces it.
    @Test
    void oneReceiverRedirectWithTwoRateCandidatesIsAcceptedByEither() {
        //noinspection SpellCheckingInspection
        AuthorizedBurningmanListByBlock list = new AuthorizedBurningmanListByBlock(false, 5, List.of(
                new BurningmanData("bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0", 1.0)));
        long now = System.currentTimeMillis();
        list.setPublishDate(now);
        BurningmanSnapshot single = BurningmanSnapshots.toUsableSnapshot(list, BitcoinNetwork.REGTEST, now).orElseThrow();
        // P2TR output: 444 + 4 x (34 + 9) = 616 wu. A fee of 1,542 sat fits 2,502 and 2,503 sat/kwu.
        assertThat(MuSigRedirectReceiverCheck.feeRateCandidates(1_542, 616).boxed().toList()).containsExactly(2_502L, 2_503L);
        List<ReceiverOutput> outputs = paidOutputs(single, 200_000, 2_502);
        assertThat(outputs).extracting(ReceiverOutput::amount).containsExactly(198_128L);
        assertThat(paidOutputs(single, 200_000, 2_503)).extracting(ReceiverOutput::amount).containsExactly(198_128L);

        assertThat(check(single, 200_000, outputs, 2_502, 2_502)).isTrue();
        assertThat(check(single, 200_000, outputs, 2_503, 2_503)).isTrue();
        assertThat(check(single, 200_000, outputs, MIN_RATE, 2_501)).isFalse();
        assertThat(check(single, 200_000, outputs, 2_504, MAX_RATE)).isFalse();
    }

    private static boolean check(BurningmanSnapshot snapshot, long input, List<ReceiverOutput> outputs,
                                 long minRate, long maxRate) {
        return MuSigRedirectReceiverCheck.isPaidAsComputed(snapshot, input, outputs, minRate, maxRate);
    }

    // The receiver outputs an honest client signs for this input and rate.
    private static List<ReceiverOutput> paidOutputs(BurningmanSnapshot snapshot, long input, long rate) {
        long availableMsat = (input - MuSigRedirectReceiverCheck.ANCHOR_OUTPUT_SATS) * 1000
                - rate * MuSigRedirectReceiverCheck.REDIRECT_TX_BASE_WEIGHT;
        Map<String, BurningmanReceiver> byAddress = snapshot.getReceivers().stream()
                .collect(Collectors.toMap(BurningmanReceiver::getAddress, Function.identity()));
        List<ReceiverAddressAndAmount> receivers = DelayedPayoutTxReceiverService.computeReceivers(
                snapshot.getReceivers(), availableMsat, rate);
        return receivers.stream()
                .map(receiver -> new ReceiverOutput(byAddress.get(receiver.getAddress()).getScriptPubKey(),
                        receiver.getAmount()))
                .toList();
    }
}
