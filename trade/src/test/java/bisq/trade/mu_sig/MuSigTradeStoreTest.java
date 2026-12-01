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

import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.protobuf.Contract;
import bisq.contract.protobuf.TwoPartyContract;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.security.pow.ProofOfWork;
import bisq.trade.protobuf.Trade;
import bisq.user.profile.UserProfile;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeStoreTest {
    // The ID of a closed trade stays known, so that a late copy of its take offer request creates no trade
    @Test
    void theIdOfARemovedTradeStaysKnownAcrossAWrite() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTradeStore store = new MuSigTradeStore();
        store.addTrade(trade);
        store.removeTrade(trade.getId());

        MuSigTradeStore restored = MuSigTradeStore.fromProto(store.toProto(false));

        assertThat(store.findOpenTrade(trade.getId())).isEmpty();
        assertThat(store.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(restored.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(restored.getClone().wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(restored.wasTradeIdUsed("other-trade-id")).isFalse();
    }

    // A store of a build without the field knows the IDs of its trades, also of one which cannot be read
    @Test
    void aStoreWithoutTheIdListKnowsTheIdsOfItsTrades() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.MuSigTradeStore proto = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .putTradeById(trade.getId(), trade.toProto(false))
                .putTradeById("unreadable-trade-id", Trade.getDefaultInstance())
                .build();

        MuSigTradeStore store = MuSigTradeStore.fromProto(proto);

        assertThat(store.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(store.wasTradeIdUsed("unreadable-trade-id")).isTrue();
    }

    // A trade of an older protocol version (contract without the snapshot reference) is skipped on its
    // own; the other trades of the store load.
    @Test
    void unreadableTradeIsSkippedAndTheOthersLoad() throws UnresolvableProtobufException {
        MuSigTrade readable = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade older = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.BUY, true);
        Trade olderProto = older.toProto(false);
        Contract olderContract = olderProto.getContract();
        TwoPartyContract twoPartyContract = olderContract.getTwoPartyContract();
        Trade withoutSnapshotReference = olderProto.toBuilder()
                .setContract(olderContract.toBuilder()
                        .setTwoPartyContract(twoPartyContract.toBuilder()
                                .setMuSigContract(twoPartyContract.getMuSigContract().toBuilder()
                                        .clearBurningmanSnapshotHeight()
                                        .clearBurningmanSnapshotHash())))
                .build();
        bisq.trade.protobuf.MuSigTradeStore proto = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .putTradeById(readable.getId(), readable.toProto(false))
                .putTradeById(older.getId(), withoutSnapshotReference)
                .build();

        MuSigTradeStore store = MuSigTradeStore.fromProto(proto);

        assertThat(store.getTradeById()).containsOnlyKeys(readable.getId());
    }

    // A trade stored by a dev build before MuSigContract field 11 has no pinned version. It is skipped on its own, as
    // MuSigProtocol.VERSION was not bumped for the field.
    @Test
    void tradeWithoutAPinnedProtocolVersionIsSkippedAndTheOthersLoad() throws UnresolvableProtobufException {
        MuSigTrade readable = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade older = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.BUY, true);
        Trade olderProto = older.toProto(false);
        Contract olderContract = olderProto.getContract();
        TwoPartyContract twoPartyContract = olderContract.getTwoPartyContract();
        Trade withoutVersion = olderProto.toBuilder()
                .setContract(olderContract.toBuilder()
                        .setTwoPartyContract(twoPartyContract.toBuilder()
                                .setMuSigContract(twoPartyContract.getMuSigContract().toBuilder()
                                        .clearTradeProtocolVersion())))
                .build();
        bisq.trade.protobuf.MuSigTradeStore proto = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .putTradeById(readable.getId(), readable.toProto(false))
                .putTradeById(older.getId(), withoutVersion)
                .build();

        MuSigTradeStore store = MuSigTradeStore.fromProto(proto);

        assertThat(store.getTradeById()).containsOnlyKeys(readable.getId());
    }

    // The structural checks of the peer data apply also when a stored trade is read. A trade which a dev build stored
    // with peer data that the check now refuses (for example placeholder bytes of the former mock server) is skipped on
    // its own.
    @Test
    void tradeWithStoredPeerDataWhichTheCheckRefusesIsSkippedAndTheOthersLoad() throws UnresolvableProtobufException {
        MuSigTrade readable = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade older = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.BUY, true);
        Trade olderProto = older.toProto(false);
        bisq.trade.protobuf.PubKeyShares placeholder = bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(new byte[33]))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(new byte[33]))
                .setMultisigScriptKey(ByteString.copyFrom(new byte[32]))
                .build();
        Trade withPlaceholderPeerData = olderProto.toBuilder()
                .setTaker(olderProto.getTaker().toBuilder()
                        .setMuSigTradeParty(olderProto.getTaker().getMuSigTradeParty().toBuilder()
                                .setPeersPubKeyShares(placeholder)))
                .build();
        bisq.trade.protobuf.MuSigTradeStore proto = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .putTradeById(readable.getId(), readable.toProto(false))
                .putTradeById(older.getId(), withPlaceholderPeerData)
                .build();

        MuSigTradeStore store = MuSigTradeStore.fromProto(proto);

        assertThat(store.getTradeById()).containsOnlyKeys(readable.getId());
    }

    // A closed trade stays in the history across a write, and its ID stays known
    @Test
    void aClosedTradeIsKeptAcrossAWrite() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTradeStore store = new MuSigTradeStore();
        store.addTrade(trade);
        store.addClosedTrade(closedTrade(trade));
        store.removeTrade(trade.getId());

        MuSigTradeStore restored = MuSigTradeStore.fromProto(store.toProto(false));

        assertThat(restored.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> {
                    assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId());
                    assertThat(closedTrade.getPeerUserProfile().getNickName()).isEqualTo("peer");
                });
        assertThat(restored.findOpenTrade(trade.getId())).isEmpty();
        assertThat(restored.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(restored.getClone().getClosedTrades()).hasSize(1);
    }

    // A write between the two steps of the close stores the trade as open and as closed; the next start keeps it
    // closed only, so it gets no protocol
    @Test
    void anOpenCopyOfAClosedTradeIsDroppedAtTheStart() throws UnresolvableProtobufException {
        MuSigTrade closed = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade open = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.BUY, true);
        MuSigTradeStore store = new MuSigTradeStore();
        store.addTrade(closed);
        store.addTrade(open);
        store.addClosedTrade(closedTrade(closed));

        MuSigTradeStore pruned = MuSigTradeStore.fromProto(store.toProto(false)).withoutOpenCopiesOfClosedTrades();

        assertThat(pruned.findOpenTrade(closed.getId())).isEmpty();
        assertThat(pruned.findOpenTrade(open.getId())).isPresent();
        assertThat(pruned.getClosedTrades()).hasSize(1);
        assertThat(pruned.wasTradeIdUsed(closed.getId())).isTrue();
    }

    @Test
    void anUnreadableClosedTradeIsSkippedAndTheOthersLoad() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.MuSigTradeStore proto = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addClosedTrades(closedTrade(trade).toProto(false))
                .addClosedTrades(bisq.trade.protobuf.MuSigClosedTrade.getDefaultInstance())
                .build();

        MuSigTradeStore store = MuSigTradeStore.fromProto(proto);

        assertThat(store.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId()));
    }

    private static MuSigClosedTrade closedTrade(MuSigTrade trade) {
        return MuSigClosedTrade.of(trade,
                userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer"));
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }
}
