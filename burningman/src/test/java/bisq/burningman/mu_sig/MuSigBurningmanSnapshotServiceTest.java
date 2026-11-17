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
import bisq.burningman.BurningmanService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.observable.collection.ObservableSet;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// INV-0007-01: fail closed without a usable list; the fixture exists on regtest only.
class MuSigBurningmanSnapshotServiceTest {
    private static final long NOW = 1_800_000_000_000L;
    //noinspection SpellCheckingInspection
    private static final String MAINNET_P2TR = "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0";

    private final ObservableSet<AuthorizedBurningmanListByBlock> lists = new ObservableSet<>();

    @Test
    void mainnetWithoutAUsableListHasNoSnapshot() {
        MuSigBurningmanSnapshotService service = service(BitcoinNetwork.MAINNET);
        assertThat(service.findNewestUsableSnapshot()).isEmpty();

        AuthorizedBurningmanListByBlock stale = list(5, List.of(new BurningmanData(MAINNET_P2TR, 1.0)),
                NOW - BurningmanSnapshots.MAX_SNAPSHOT_AGE_MS - 1);
        lists.add(stale);
        assertThat(service.findNewestUsableSnapshot()).isEmpty();
    }

    @Test
    void mainnetUsesTheOracleList() {
        lists.add(list(5, List.of(new BurningmanData(MAINNET_P2TR, 1.0)), NOW));
        BurningmanSnapshot snapshot = service(BitcoinNetwork.MAINNET).findNewestUsableSnapshot().orElseThrow();
        assertThat(snapshot.getHeight()).isEqualTo(5);
        assertThat(snapshot.getReceivers()).extracting(BurningmanReceiver::getAddress).containsExactly(MAINNET_P2TR);
    }

    @Test
    void regtestFallsBackToTheFixtureOnlyWithoutAUsableOracleList() {
        MuSigBurningmanSnapshotService service = service(BitcoinNetwork.REGTEST);
        BurningmanSnapshot fixture = service.findNewestUsableSnapshot().orElseThrow();
        assertThat(fixture.getHeight()).isEqualTo(MuSigBurningmanSnapshotService.REGTEST_FIXTURE_HEIGHT);
        assertThat(service.findAcceptableSnapshot(fixture.getHeight(), fixture.getHash())).contains(fixture);

        lists.add(list(7, MuSigBurningmanSnapshotService.REGTEST_FIXTURE, NOW));
        assertThat(service.findNewestUsableSnapshot().orElseThrow().getHeight()).isEqualTo(7);
    }

    @Test
    void testnetHasNoFixture() {
        assertThat(service(BitcoinNetwork.TESTNET).findNewestUsableSnapshot()).isEmpty();
    }

    @Test
    void listsWithEqualContentAreEqualSoThatRemovalFindsThem() {
        AuthorizedBurningmanListByBlock a = list(5, List.of(new BurningmanData(MAINNET_P2TR, 1.0)), NOW);
        AuthorizedBurningmanListByBlock b = list(5, List.of(new BurningmanData(MAINNET_P2TR, 1.0)), NOW - 1);
        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        lists.add(a);
        lists.remove(b);
        assertThat(lists).isEmpty();
    }

    private MuSigBurningmanSnapshotService service(BitcoinNetwork network) {
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenAnswer(invocation -> List.copyOf(lists));
        return new MuSigBurningmanSnapshotService(burningmanService, network, () -> NOW);
    }

    private static AuthorizedBurningmanListByBlock list(int height, List<BurningmanData> entries, long publishDate) {
        AuthorizedBurningmanListByBlock list = new AuthorizedBurningmanListByBlock(false, height, entries);
        list.setPublishDate(publishDate);
        return list;
    }
}
