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
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.proto.UnresolvableProtobufException;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// INV-0007-14 (persistence part): a trade keeps the snapshot it fixed at take time.
class BurningmanSnapshotPersistenceTest {
    private static final long NOW = 1_800_000_000_000L;
    //noinspection SpellCheckingInspection
    private static final List<BurningmanData> FIXTURE = List.of(
            new BurningmanData("bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0", 0.6),
            new BurningmanData("bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k", 0.3),
            new BurningmanData("2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM", 0.1));

    @Test
    void snapshotRoundTripsAndKeepsTheFeeReceiverPick() throws UnresolvableProtobufException {
        BurningmanSnapshot snapshot = snapshot();
        BurningmanSnapshot restored = BurningmanSnapshot.fromProto(snapshot.toProto(false));
        assertThat(restored).isEqualTo(snapshot);
        assertThat(restored.hasReference(snapshot.getHeight(), snapshot.getHash())).isTrue();
        for (String tradeId : List.of("trade-1", "trade-2", "trade-3")) {
            assertThat(restored.selectTradeFeeReceiver(tradeId)).isEqualTo(snapshot.selectTradeFeeReceiver(tradeId));
        }
    }

    @Test
    void corruptPersistedSnapshotsAreRefused() {
        bisq.burningman.protobuf.MuSigBurningmanSnapshot proto = snapshot().toProto(false);
        assertRefused(proto.toBuilder().setHeight(0).build());
        assertRefused(proto.toBuilder().setHash(ByteString.copyFrom(new byte[31])).build());
        assertRefused(proto.toBuilder().clearReceivers().build());
        assertRefused(proto.toBuilder().setReceivers(0, proto.getReceivers(0).toBuilder().setWeight(6001)).build());
        assertRefused(proto.toBuilder().setReceivers(0, proto.getReceivers(0).toBuilder()
                .setScriptPubKey(ByteString.copyFrom(new byte[]{0x6a}))).build());
        assertRefused(proto.toBuilder().setReceivers(0, proto.getReceivers(0).toBuilder().setShare(Double.NaN)).build());
        // Swapped receivers break the computation order.
        assertRefused(proto.toBuilder().setReceivers(0, proto.getReceivers(1)).setReceivers(1, proto.getReceivers(0)).build());
    }

    private static void assertRefused(bisq.burningman.protobuf.MuSigBurningmanSnapshot proto) {
        assertThatThrownBy(() -> BurningmanSnapshot.fromProto(proto)).isInstanceOf(UnresolvableProtobufException.class);
    }

    private static BurningmanSnapshot snapshot() {
        return BurningmanSnapshots.toUsableSnapshot(850_000, FIXTURE, NOW, NOW, BitcoinNetwork.REGTEST,
                Optional.empty(), BurningmanSnapshots.MIN_INCLUDED_SHARE_SUM).orElseThrow();
    }
}
