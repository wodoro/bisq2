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

package bisq.burningman.mu_sig;

import bisq.burningman.AuthorizedBurningmanListByBlock;
import bisq.burningman.BurningmanData;
import bisq.common.bitcoin.BitcoinNetwork;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class BurningmanSnapshotsTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final BitcoinNetwork REGTEST = BitcoinNetwork.REGTEST;
    //noinspection SpellCheckingInspection
    private static final String P2TR = "bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0";
    //noinspection SpellCheckingInspection
    private static final String P2WPKH = "bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k";
    private static final String P2SH = "2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM";
    // A mainnet address does not decode on regtest.
    private static final String MAINNET_P2PKH = "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2";

    private static final List<BurningmanData> FIXTURE = List.of(
            new BurningmanData(P2TR, 0.6), new BurningmanData(P2WPKH, 0.3), new BurningmanData(P2SH, 0.1));

    // INV-0007-02: known answer computed with an independent Python implementation.
    @Test
    void snapshotHashMatchesTheKnownAnswer() {
        assertThat(hex(BurningmanSnapshots.computeHash(850_000, FIXTURE).orElseThrow()))
                .isEqualTo("b93b8ac8733f0cfec43d38245e670f3cf798552aab09f247db37f3a38177fb93");
    }

    @Test
    void snapshotHashIgnoresEntryOrderButNotHeightAddressOrShare() {
        byte[] hash = BurningmanSnapshots.computeHash(850_000, FIXTURE).orElseThrow();
        List<BurningmanData> reversed = new ArrayList<>(FIXTURE);
        Collections.reverse(reversed);
        assertThat(BurningmanSnapshots.computeHash(850_000, reversed)).hasValueSatisfying(h -> assertThat(h).isEqualTo(hash));
        assertThat(BurningmanSnapshots.computeHash(850_001, FIXTURE).orElseThrow()).isNotEqualTo(hash);
        List<BurningmanData> otherShare = List.of(new BurningmanData(P2TR, Math.nextUp(0.6)), FIXTURE.get(1), FIXTURE.get(2));
        assertThat(BurningmanSnapshots.computeHash(850_000, otherShare).orElseThrow()).isNotEqualTo(hash);
        List<BurningmanData> otherAddress = List.of(new BurningmanData(P2TR.replace('0', '2'), 0.6), FIXTURE.get(1), FIXTURE.get(2));
        assertThat(BurningmanSnapshots.computeHash(850_000, otherAddress).orElseThrow()).isNotEqualTo(hash);
    }

    @Test
    void snapshotHashRequiresAPositiveHeight() {
        assertThat(BurningmanSnapshots.computeHash(0, FIXTURE)).isEmpty();
        assertThat(BurningmanSnapshots.computeHash(-1, FIXTURE)).isEmpty();
    }

    // INV-0007-01: entry rule and computation order.
    @Test
    void usableEntriesAreInComputationOrderWithFloorWeights() {
        BurningmanSnapshot snapshot = usable(FIXTURE).orElseThrow();
        assertThat(snapshot.getReceivers()).extracting(BurningmanReceiver::getAddress).containsExactly(P2TR, P2WPKH, P2SH);
        assertThat(snapshot.getReceivers()).extracting(BurningmanReceiver::getWeight).containsExactly(6000, 3000, 1000);
        assertThat(snapshot.getTotalWeight()).isEqualTo(10_000);
    }

    @Test
    void equalSharesAreOrderedByScriptPubKeyBytes() {
        BurningmanSnapshot snapshot = usable(List.of(new BurningmanData(P2TR, 0.5), new BurningmanData(P2SH, 0.5))).orElseThrow();
        // 0x51.. (P2TR) sorts before 0xa9.. (P2SH) as unsigned bytes.
        assertThat(snapshot.getReceivers()).extracting(BurningmanReceiver::getAddress).containsExactly(P2TR, P2SH);
    }

    @Test
    void zeroSharesAndWrongNetworkAddressesAreExcludedAndTheRestStaysUsable() {
        List<BurningmanData> entries = List.of(new BurningmanData(P2TR, 0.6), new BurningmanData(P2WPKH, 0.35),
                new BurningmanData(P2SH, 0.0), new BurningmanData(P2SH, -0.0), new BurningmanData(MAINNET_P2PKH, 0.04));
        BurningmanSnapshot snapshot = usable(entries).orElseThrow();
        assertThat(snapshot.getReceivers()).extracting(BurningmanReceiver::getAddress).containsExactly(P2TR, P2WPKH);
    }

    @Test
    void badChecksumMixedCaseAndDisallowedWitnessVersionsAreExcluded() {
        //noinspection SpellCheckingInspection
        List<BurningmanData> entries = List.of(new BurningmanData(P2TR, 0.95),
                new BurningmanData(P2WPKH.substring(0, P2WPKH.length() - 1) + "l", 0.01),
                new BurningmanData("bcrt1qWk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k", 0.01),
                new BurningmanData("2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJN", 0.01));
        assertThat(usable(entries).orElseThrow().getReceivers()).extracting(BurningmanReceiver::getAddress).containsExactly(P2TR);
    }

    @Test
    void entriesWithOneScriptPubKeyAreMerged() {
        List<BurningmanData> entries = List.of(new BurningmanData(P2TR, 0.3), new BurningmanData(P2WPKH, 0.4),
                new BurningmanData(P2TR, 0.3));
        BurningmanSnapshot snapshot = usable(entries).orElseThrow();
        assertThat(snapshot.getReceivers()).hasSize(2);
        assertThat(snapshot.getReceivers().get(0).getAddress()).isEqualTo(P2TR);
        assertThat(snapshot.getReceivers().get(0).getShare()).isEqualTo(0.6);
        assertThat(snapshot.getReceivers().get(0).getWeight()).isEqualTo(6000);
    }

    // INV-0007-01: list rule.
    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.1})
    void listWithAnInvalidShareIsUnusable(double share) {
        assertThat(usable(List.of(new BurningmanData(P2TR, 0.95), new BurningmanData(P2WPKH, share)))).isEmpty();
    }

    @Test
    void emptyListIsUnusable() {
        assertThat(usable(List.of())).isEmpty();
    }

    @Test
    void weightsAboveTheScaleMakeTheListUnusable() {
        assertThat(usable(List.of(new BurningmanData(P2TR, 0.6), new BurningmanData(P2WPKH, 0.41)))).isEmpty();
    }

    @Test
    void staleOrUndatedListIsUnusable() {
        long maxAge = BurningmanSnapshots.MAX_SNAPSHOT_AGE_MS;
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, FIXTURE, NOW - maxAge, NOW, REGTEST, Optional.empty(), 0.9)).isPresent();
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, FIXTURE, NOW - maxAge - 1, NOW, REGTEST, Optional.empty(), 0.9)).isEmpty();
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, FIXTURE, 0, NOW, REGTEST, Optional.empty(), 0.9)).isEmpty();
    }

    // INV-0007-17: bound and remainder.
    @ParameterizedTest
    @ValueSource(doubles = {0.5, 0.9, 0.95})
    void withoutRemainderAListBelowTheBoundIsUnusable(double bound) {
        int belowBound = (int) Math.ceil(bound * 10_000) - 1;
        List<BurningmanData> below = List.of(new BurningmanData(P2TR, belowBound / 10_000d));
        List<BurningmanData> atBound = List.of(new BurningmanData(P2TR, Math.ceil(bound * 10_000) / 10_000d));
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, below, NOW, NOW, REGTEST, Optional.empty(), bound)).isEmpty();
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, atBound, NOW, NOW, REGTEST, Optional.empty(), bound)).isPresent();
    }

    @Test
    void remainderTakesTheCapGapAndTheWeightsOfExcludedEntries() {
        List<BurningmanData> entries = List.of(new BurningmanData(P2TR, 0.5), new BurningmanData(MAINNET_P2PKH, 0.2),
                new BurningmanData(P2WPKH, 0.25));
        BurningmanSnapshot snapshot = BurningmanSnapshots.toUsableSnapshot(1, entries, NOW, NOW, REGTEST,
                Optional.of(P2SH), 0.9).orElseThrow();
        assertThat(snapshot.getTotalWeight()).isEqualTo(10_000);
        BurningmanReceiver remainder = snapshot.getReceivers().stream()
                .filter(receiver -> receiver.getAddress().equals(P2SH))
                .findFirst()
                .orElseThrow();
        // 500 cap gap + 2000 of the excluded mainnet entry.
        assertThat(remainder.getWeight()).isEqualTo(2_500);
        assertThat(remainder.getShare()).isEqualTo(0.25);
        // Without the remainder the same list sums to 7,500 and is below the bound.
        assertThat(BurningmanSnapshots.toUsableSnapshot(1, entries, NOW, NOW, REGTEST, Optional.empty(), 0.9)).isEmpty();
    }

    @Test
    void noNetworkHasARemainderReceiverYet() {
        for (BitcoinNetwork network : BitcoinNetwork.values()) {
            assertThat(BurningmanSnapshots.getRemainderReceiver(network)).isEmpty();
        }
    }

    // INV-0007-01: conflict rule.
    @Test
    void twoListsAtOneHeightWithDifferentHashesMakeTheHeightUnusable() {
        AuthorizedBurningmanListByBlock a = list(10, FIXTURE);
        AuthorizedBurningmanListByBlock b = list(10, List.of(new BurningmanData(P2TR, 0.7), FIXTURE.get(1)));
        AuthorizedBurningmanListByBlock other = list(11, FIXTURE);
        NavigableMap<Integer, BurningmanSnapshot> usable =
                BurningmanSnapshots.findUsableSnapshotsByHeight(List.of(a, b, other), REGTEST, NOW);
        assertThat(usable.keySet()).containsExactly(11);
    }

    @Test
    void theSameSetInAnotherOrderDoesNotConflict() {
        List<BurningmanData> reversed = new ArrayList<>(FIXTURE);
        Collections.reverse(reversed);
        NavigableMap<Integer, BurningmanSnapshot> usable = BurningmanSnapshots.findUsableSnapshotsByHeight(
                List.of(list(10, FIXTURE), list(10, reversed)), REGTEST, NOW);
        assertThat(usable.keySet()).containsExactly(10);
    }

    // INV-0007-03: the newest-two rule. Taker {h1, h2}, maker {h2, h3}: h2 accepted, h1 rejected.
    @Test
    void makerAcceptsOnlyItsTwoNewestHeightsWithTheSameHash() {
        NavigableMap<Integer, BurningmanSnapshot> makerView = BurningmanSnapshots.findUsableSnapshotsByHeight(
                List.of(list(1, FIXTURE), list(2, FIXTURE), list(3, FIXTURE)), REGTEST, NOW);
        byte[] h1 = BurningmanSnapshots.computeHash(1, FIXTURE).orElseThrow();
        byte[] h2 = BurningmanSnapshots.computeHash(2, FIXTURE).orElseThrow();
        byte[] h3 = BurningmanSnapshots.computeHash(3, FIXTURE).orElseThrow();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, 3, h3)).isPresent();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, 2, h2)).isPresent();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, 1, h1)).isEmpty();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, 2, h1)).isEmpty();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, 4, h2)).isEmpty();
    }

    // INV-0007-03 as in the ADR: the taker holds {h1, h2} and names h2, the maker holds {h2, h3}. A
    // taker that named h1 is rejected. With one usable height the maker accepts only that one.
    @Test
    void takerAndMakerViewsOfAdjacentPublications() {
        NavigableMap<Integer, BurningmanSnapshot> takerView = BurningmanSnapshots.findUsableSnapshotsByHeight(
                List.of(list(1, FIXTURE), list(2, FIXTURE)), REGTEST, NOW);
        NavigableMap<Integer, BurningmanSnapshot> makerView = BurningmanSnapshots.findUsableSnapshotsByHeight(
                List.of(list(2, FIXTURE), list(3, FIXTURE)), REGTEST, NOW);
        BurningmanSnapshot named = takerView.lastEntry().getValue();
        assertThat(named.getHeight()).isEqualTo(2);
        assertThat(BurningmanSnapshots.findAcceptable(makerView, named.getHeight(), named.getHash())).isPresent();
        BurningmanSnapshot older = takerView.firstEntry().getValue();
        assertThat(BurningmanSnapshots.findAcceptable(makerView, older.getHeight(), older.getHash())).isEmpty();

        NavigableMap<Integer, BurningmanSnapshot> singleHeight = BurningmanSnapshots.findUsableSnapshotsByHeight(
                List.of(list(3, FIXTURE)), REGTEST, NOW);
        byte[] h3 = BurningmanSnapshots.computeHash(3, FIXTURE).orElseThrow();
        assertThat(BurningmanSnapshots.findAcceptable(singleHeight, 3, h3)).isPresent();
        assertThat(BurningmanSnapshots.findAcceptable(singleHeight, 2, named.getHash())).isEmpty();
    }

    // The lookup of the newest heights gives the newest entries of the full lookup: stale-only and
    // conflicting heights are skipped, and a stale copy next to a recent one does not matter.
    @Test
    void newestUsableHeightsMatchTheFullLookup() {
        List<AuthorizedBurningmanListByBlock> lists = new ArrayList<>();
        for (int height = 1; height <= 6; height++) {
            lists.add(list(height, FIXTURE));
        }
        lists.add(list(6, FIXTURE, NOW - BurningmanSnapshots.MAX_SNAPSHOT_AGE_MS - 1));
        lists.add(list(5, List.of(new BurningmanData(P2TR, 0.7), FIXTURE.get(1))));
        lists.add(list(8, FIXTURE, NOW - BurningmanSnapshots.MAX_SNAPSHOT_AGE_MS - 1));

        NavigableMap<Integer, BurningmanSnapshot> full = BurningmanSnapshots.findUsableSnapshotsByHeight(lists, REGTEST, NOW);
        assertThat(full.keySet()).containsExactly(1, 2, 3, 4, 6);
        for (int maxHeights = 1; maxHeights <= 6; maxHeights++) {
            NavigableMap<Integer, BurningmanSnapshot> newest =
                    BurningmanSnapshots.findNewestUsableSnapshotsByHeight(lists, REGTEST, NOW, maxHeights);
            NavigableMap<Integer, BurningmanSnapshot> expected = new TreeMap<>();
            full.descendingMap().entrySet().stream()
                    .limit(maxHeights)
                    .forEach(entry -> expected.put(entry.getKey(), entry.getValue()));
            assertThat(newest).isEqualTo(expected);
        }
    }

    // INV-0007-10: fee receiver known answers (seed, target, index) from the Python reference.
    @Test
    void feeReceiverPickMatchesTheKnownAnswers() {
        BurningmanSnapshot snapshot = BurningmanSnapshots.toUsableSnapshot(850_000, FIXTURE, NOW, NOW, REGTEST,
                Optional.empty(), 0.9).orElseThrow();
        assertThat(snapshot.selectTradeFeeReceiver("trade-1").getAddress()).isEqualTo(P2TR);
        assertThat(snapshot.selectTradeFeeReceiver("trade-2").getAddress()).isEqualTo(P2WPKH);
        assertThat(snapshot.selectTradeFeeReceiver("trade-3").getAddress()).isEqualTo(P2TR);
        assertThat(snapshot.selectTradeFeeReceiver("trade-4").getAddress()).isEqualTo(P2WPKH);
        assertThat(snapshot.selectTradeFeeReceiver("trade-5").getAddress()).isEqualTo(P2SH);
        assertThat(snapshot.selectTradeFeeReceiver("trade-6").getAddress()).isEqualTo(P2SH);
        // trade-1: target 1364, trade-2: 7403, trade-5: 9273 (seed 9ebb8ded745f8579...).
        assertThat(BurningmanSnapshot.targetOf(snapshot.getHash(), "trade-1", 10_000)).isEqualTo(1364);
        assertThat(BurningmanSnapshot.targetOf(snapshot.getHash(), "trade-2", 10_000)).isEqualTo(7403);
        assertThat(BurningmanSnapshot.targetOf(snapshot.getHash(), "trade-5", 10_000)).isEqualTo(9273);
    }

    @Test
    void targetsAtTheCumulativeWeightBoundariesSelectAdjacentEntries() {
        BurningmanSnapshot snapshot = usable(FIXTURE).orElseThrow();
        assertThat(snapshot.selectByTarget(0).getAddress()).isEqualTo(P2TR);
        assertThat(snapshot.selectByTarget(5_999).getAddress()).isEqualTo(P2TR);
        assertThat(snapshot.selectByTarget(6_000).getAddress()).isEqualTo(P2WPKH);
        assertThat(snapshot.selectByTarget(8_999).getAddress()).isEqualTo(P2WPKH);
        assertThat(snapshot.selectByTarget(9_000).getAddress()).isEqualTo(P2SH);
        assertThat(snapshot.selectByTarget(9_999).getAddress()).isEqualTo(P2SH);
    }

    @Test
    void feeReceiverDistributionFollowsTheWeights() {
        // Smoke test (INV-0007-10): chi-square over fixed synthetic trade ids, 2 degrees of freedom.
        BurningmanSnapshot snapshot = usable(FIXTURE).orElseThrow();
        int[] counts = new int[3];
        int n = 100_000;
        for (int i = 0; i < n; i++) {
            counts[snapshot.getReceivers().indexOf(snapshot.selectTradeFeeReceiver("synthetic-" + i))]++;
        }
        double[] expected = {0.6 * n, 0.3 * n, 0.1 * n};
        double chiSquare = 0;
        for (int i = 0; i < 3; i++) {
            chiSquare += Math.pow(counts[i] - expected[i], 2) / expected[i];
        }
        // 13.8 is the 0.999 quantile for 2 degrees of freedom.
        assertThat(chiSquare).isLessThan(13.8);
    }

    @Test
    void snapshotIsInvariantUnderPermutationOfTheInput() {
        List<BurningmanData> entries = new ArrayList<>(List.of(new BurningmanData(P2TR, 0.3), new BurningmanData(P2WPKH, 0.3),
                new BurningmanData(P2SH, 0.3), new BurningmanData(P2TR, 0.05)));
        BurningmanSnapshot expected = usable(entries).orElseThrow();
        Random random = new Random(7);
        for (int i = 0; i < 20; i++) {
            Collections.shuffle(entries, random);
            assertThat(usable(entries)).contains(expected);
        }
    }

    private static Optional<BurningmanSnapshot> usable(List<BurningmanData> entries) {
        return BurningmanSnapshots.toUsableSnapshot(1, entries, NOW, NOW, REGTEST, Optional.empty(), 0.9);
    }

    private static AuthorizedBurningmanListByBlock list(int height, List<BurningmanData> entries) {
        return list(height, entries, NOW);
    }

    private static AuthorizedBurningmanListByBlock list(int height, List<BurningmanData> entries, long publishDate) {
        AuthorizedBurningmanListByBlock list = new AuthorizedBurningmanListByBlock(false, height, entries);
        list.setPublishDate(publishDate);
        return list;
    }

    // A take request reaches the lookup, so a bad stored list is reported at warn once, not per request.
    // The memory of reported problems is bounded.
    @Test
    void eachListProblemIsReportedOnceWithinABoundedMemory() {
        String problem = "test:bounded-memory-of-reported-problems";
        assertThat(BurningmanSnapshots.isFirstReport(problem)).isTrue();
        assertThat(BurningmanSnapshots.isFirstReport(problem)).isFalse();

        for (int i = 0; i < 300; i++) {
            BurningmanSnapshots.isFirstReport(problem + "-other-" + i);
        }
        assertThat(BurningmanSnapshots.isFirstReport(problem)).isTrue();
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
