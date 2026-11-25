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

import bisq.common.proto.ProtoResolver;
import bisq.persistence.PersistableStore;
import bisq.trade.mu_sig.protocol.MuSigFullGoldenTrades;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms.Role;
import com.google.protobuf.Any;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeStoreGoldenTradesTest {
    // The store skips a trade which it cannot read and only logs it, so the count shows a golden trade which it dropped
    @Test
    void theTradeStoreLoadsEveryGoldenTrade() throws Exception {
        bisq.trade.protobuf.MuSigTradeStore store = goldenStore();

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(store);

        assertThat(store.getTradeByIdCount()).isPositive();
        assertThat(loaded.getTradeById()).as(MuSigPersistedForms.REGENERATION).hasSize(store.getTradeByIdCount());
    }

    // The store keeps a failed or a redirected trade in full as dispute evidence, reduces the others and skips a closed
    // record which it cannot read with a log line only. So the count and the kept evidence show a lost golden record
    @Test
    void theTradeStoreLoadsEveryGoldenClosedTradeAndKeepsTheEvidenceInFull() throws Exception {
        bisq.trade.protobuf.MuSigTradeStore.Builder store = bisq.trade.protobuf.MuSigTradeStore.newBuilder();
        for (String name : MuSigFullGoldenTrades.CLOSED_TRADES) {
            bisq.trade.protobuf.MuSigClosedTrade stored = MuSigPersistedForms.readClosedFixture(name);
            assertThat(MuSigPersistedForms.unknownFields(stored)).as(name).isEmpty();
            assertThat(MuSigClosedTrade.fromProto(stored).toProto(false))
                    .as("The form which the current code writes for the closed golden trade %s. %s", name,
                            MuSigPersistedForms.REGENERATION)
                    .isEqualTo(stored);
            store.addClosedTrades(stored);
        }

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(store.build());

        assertThat(loaded.getClosedTrades()).as(MuSigPersistedForms.REGENERATION)
                .hasSize(MuSigFullGoldenTrades.CLOSED_TRADES.size());
        assertThat(loaded.getClosedTrades().stream().filter(trade -> trade.findDisputeEvidence().isPresent()))
                .hasSize(2);
    }

    // The persistence names the file of a store by the simple name of its class and writes the store packed in a
    // protobuf Any, whose type URL holds the full name of the message. The resolver of the stores is found by a name
    // derived from the package and the name of the class, which must match it. A rename or move of the class or a
    // rename of the message opens a new empty store, in which every stored trade is missing
    @Test
    void theStoreKeepsItsFileNameAndItsTypeAndLoadsThroughItsResolver() throws Exception {
        MuSigTradeStore emptyStore = new MuSigTradeStore();
        bisq.trade.protobuf.MuSigTradeStore store = goldenStore();
        Any stored = Any.pack(store);

        PersistableStore<?> loaded = emptyStore.getResolver().fromAny(stored);

        assertThat(emptyStore.getClass().getSimpleName()).isEqualTo("MuSigTradeStore");
        assertThat(stored.getTypeUrl()).isEqualTo("type.googleapis.com/trade.MuSigTradeStore");
        assertThat(ProtoResolver.getProtoType(MuSigTradeStore.class)).isEqualTo("trade.MuSigTradeStore");
        assertThat(((MuSigTradeStore) loaded).getTradeById()).hasSize(store.getTradeByIdCount());
    }

    private static bisq.trade.protobuf.MuSigTradeStore goldenStore() throws Exception {
        bisq.trade.protobuf.MuSigTradeStore.Builder store = bisq.trade.protobuf.MuSigTradeStore.newBuilder();
        for (Map.Entry<Role, Set<String>> entry : MuSigPersistedForms.pinnedFixtureIndex().entrySet()) {
            for (String state : entry.getValue()) {
                store.putTradeById(entry.getKey() + " " + state, MuSigPersistedForms.readFixture(entry.getKey(), state));
            }
        }
        for (Role role : Role.values()) {
            store.putTradeById(role + " full", MuSigPersistedForms.readFullFixture(role));
        }
        for (Role role : MuSigFullGoldenTrades.markerRoles()) {
            store.putTradeById(role + " marker", MuSigPersistedForms.readMarkerFixture(role));
            store.putTradeById(role + " write-ahead", MuSigPersistedForms.readWriteAheadFixture(role));
        }
        return store.build();
    }
}
