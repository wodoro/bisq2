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

import bisq.burningman.BurningmanData;
import bisq.burningman.BurningmanService;
import bisq.common.bitcoin.BitcoinNetwork;

import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The one source of burningman receivers for MuSig trades (bisq-musig ADR-0007 D4): oracle-signed
 * AuthorizedBurningmanListByBlock data whose key is authorized at the time of the call. With no
 * usable list there is no snapshot and MuSig trades cannot start; there is no fallback address. On regtest only, a developer fixture stands
 * in when the oracle published nothing usable, because a local test network has no oracle.
 */
public class MuSigBurningmanSnapshotService {
    static final int REGTEST_FIXTURE_HEIGHT = 1;
    //noinspection SpellCheckingInspection
    static final List<BurningmanData> REGTEST_FIXTURE = List.of(
            new BurningmanData("bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0", 0.6),
            new BurningmanData("bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k", 0.3),
            new BurningmanData("2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM", 0.1));

    private final BurningmanService burningmanService;
    // Read on every use: the network is the one the daemon reports now, which can change after a daemon restart
    private final Supplier<BitcoinNetwork> network;
    private final LongSupplier clock;

    public MuSigBurningmanSnapshotService(BurningmanService burningmanService, BitcoinNetwork network) {
        this(burningmanService, () -> network);
    }

    public MuSigBurningmanSnapshotService(BurningmanService burningmanService, Supplier<BitcoinNetwork> network) {
        this(burningmanService, network, System::currentTimeMillis);
    }

    MuSigBurningmanSnapshotService(BurningmanService burningmanService, BitcoinNetwork network, LongSupplier clock) {
        this(burningmanService, () -> network, clock);
    }

    private MuSigBurningmanSnapshotService(BurningmanService burningmanService,
                                           Supplier<BitcoinNetwork> network,
                                           LongSupplier clock) {
        this.burningmanService = burningmanService;
        this.network = network;
        this.clock = clock;
    }

    public BitcoinNetwork getNetwork() {
        return network.get();
    }

    /**
     * The snapshot a taker names in the contract.
     */
    public Optional<BurningmanSnapshot> findNewestUsableSnapshot() {
        NavigableMap<Integer, BurningmanSnapshot> usable = findUsableSnapshotsByHeight(1);
        return usable.isEmpty() ? Optional.empty() : Optional.of(usable.lastEntry().getValue());
    }

    /**
     * The maker's view of the taker's snapshot reference, or empty if the maker cannot accept it.
     */
    public Optional<BurningmanSnapshot> findAcceptableSnapshot(int height, byte[] hash) {
        return BurningmanSnapshots.findAcceptable(findUsableSnapshotsByHeight(BurningmanSnapshots.NUM_ACCEPTED_HEIGHTS),
                height, hash);
    }

    private NavigableMap<Integer, BurningmanSnapshot> findUsableSnapshotsByHeight(int maxHeights) {
        long now = clock.getAsLong();
        BitcoinNetwork currentNetwork = network.get();
        NavigableMap<Integer, BurningmanSnapshot> usable = BurningmanSnapshots.findNewestUsableSnapshotsByHeight(
                burningmanService.getCurrentlyAuthorizedBurningmanLists(), currentNetwork, now, maxHeights);
        if (usable.isEmpty() && currentNetwork == BitcoinNetwork.REGTEST) {
            BurningmanSnapshots.toUsableSnapshot(REGTEST_FIXTURE_HEIGHT, REGTEST_FIXTURE, now, now, currentNetwork,
                            Optional.empty(), BurningmanSnapshots.MIN_INCLUDED_SHARE_SUM)
                    .ifPresent(snapshot -> usable.put(REGTEST_FIXTURE_HEIGHT, snapshot));
        }
        return usable;
    }
}
