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

import bisq.common.data.ByteArray;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.security.pow.ProofOfWork;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.grpc.SwapTxSignatureResponse;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// The ledger decision of 2026-11-19 and rule 13 of docs/specifications/trade/mu-sig/closed-trades.md: a closed trade
// keeps no key or signature material, unless it failed with the write-ahead marker, so that its DepositTx may be
// unspent and the full trade is dispute evidence. The checks scan the bytes which the persistence writes.
class MuSigClosedTradeTest {
    private static final long COMPLETED_DATE = 1_800_000_000_000L;

    @ParameterizedTest
    @EnumSource(value = MuSigTradeState.class, names = {"BUYER_CLOSED_TRADE", "SELLER_CLOSED_TRADE",
            "BUYER_FORCE_CLOSED_TRADE", "SELLER_FORCE_CLOSED_TRADE", "CUSTOM_PAYOUT_CLOSED_TRADE"})
    void theCloseOfACompletedTradeWritesNoKeyOrSignatureMaterial(MuSigTradeState completedState)
            throws UnresolvableProtobufException {
        TradeWithSecrets fixture = tradeWithSecrets();
        fixture.trade().setTradeCompletedDate(COMPLETED_DATE);
        MuSigTrade trade = inState(fixture.trade(), completedState);
        MuSigTradeStore store = new MuSigTradeStore();
        store.addTrade(trade);
        assertThat(persistedBytes(store))
                .as("the store of the open trade holds every secret of the test")
                .satisfies(bytes -> fixture.secrets().forEach(secret -> assertThat(contains(bytes, secret)).isTrue()));

        store.addClosedTrade(MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")));
        store.removeTrade(trade.getId());

        byte[] written = persistedBytes(store);
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret))
                .as("the written store holds no secret of the closed trade")
                .isFalse());
        MuSigTradeStore reloaded = MuSigTradeStore.fromProto(store.toProto(false));
        byte[] rewritten = persistedBytes(reloaded);
        fixture.secrets().forEach(secret -> assertThat(contains(rewritten, secret)).isFalse());
        assertThat(reloaded.getClosedTrades()).singleElement().satisfies(closedTrade -> {
            assertThat(closedTrade.findDisputeEvidence()).isEmpty();
            assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId());
            assertThat(closedTrade.getTradeRole()).isEqualTo(trade.getTradeRole());
            assertThat(closedTrade.getTradeState()).isEqualTo(completedState);
            assertThat(closedTrade.getTradeCompletedDate()).contains(COMPLETED_DATE);
            assertThat(closedTrade.getContract()).isEqualTo(trade.getContract());
            assertThat(closedTrade.getPeerUserProfile().getNickName()).isEqualTo("peer");
        });
    }

    // Before the commit point no DepositTx can exist, so a failed trade without the marker is no evidence either
    @ParameterizedTest
    @EnumSource(value = MuSigTradeState.class, names = {"FAILED", "FAILED_AT_PEER"})
    void aFailedTradeWithoutTheMarkerIsReduced(MuSigTradeState failedState) {
        TradeWithSecrets fixture = tradeWithSecrets();
        MuSigTrade trade = inState(fixture.trade(), failedState);

        MuSigClosedTrade closedTrade = MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer"));

        assertThat(closedTrade.findDisputeEvidence()).isEmpty();
        byte[] written = closedTrade.toProto(false).toByteArray();
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());
        assertThat(closedTrade.getTradeCompletedDate()).isEmpty();
    }

    @Test
    void aFailedTradeWithTheMarkerKeepsTheFullTradeAsDisputeEvidence() throws UnresolvableProtobufException {
        TradeWithSecrets fixture = tradeWithSecrets();
        fixture.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        MuSigTrade trade = inState(fixture.trade(), MuSigTradeState.FAILED);
        MuSigTradeStore store = new MuSigTradeStore();
        store.addClosedTrade(MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")));

        MuSigTradeStore reloaded = MuSigTradeStore.fromProto(store.toProto(false));

        byte[] written = persistedBytes(reloaded);
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret)).isTrue());
        assertThat(reloaded.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.findDisputeEvidence())
                        .hasValueSatisfying(evidence -> assertThat(evidence.getId()).isEqualTo(trade.getId())));
        assertThat(reloaded.hasClosedTradesReducedAtLoad()).isFalse();
    }

    // A build before the reduced record stored every closed trade with the full trade (field 1). The load reduces it,
    // and the store reports that, so that the service writes the reduced store at once.
    @Test
    void aStoredFullRecordOfACompletedTradeIsReducedAtLoad() throws UnresolvableProtobufException {
        TradeWithSecrets fixture = tradeWithSecrets();
        fixture.trade().setTradeCompletedDate(COMPLETED_DATE);
        MuSigTrade trade = inState(fixture.trade(), MuSigTradeState.BUYER_CLOSED_TRADE);
        bisq.trade.protobuf.MuSigTradeStore storedByAnEarlierBuild = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addTradeIds(trade.getId())
                .addClosedTrades(bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                        .setTrade(trade.toProto(false))
                        .setMyUserProfile(userProfile(trade.getMyself().getNetworkId(), "me").toProto(false))
                        .setPeerUserProfile(userProfile(trade.getPeer().getNetworkId(), "peer").toProto(false)))
                .build();
        assertThat(contains(storedByAnEarlierBuild.toByteArray(), fixture.secrets().get(0))).isTrue();

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(storedByAnEarlierBuild);

        assertThat(loaded.hasClosedTradesReducedAtLoad()).isTrue();
        assertThat(loaded.getClosedTrades()).singleElement().satisfies(closedTrade -> {
            assertThat(closedTrade.findDisputeEvidence()).isEmpty();
            assertThat(closedTrade.getTradeCompletedDate()).contains(COMPLETED_DATE);
        });
        byte[] written = persistedBytes(loaded);
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());
        assertThat(MuSigTradeStore.fromProto(loaded.toProto(false)).hasClosedTradesReducedAtLoad())
                .as("a reduced record needs no second write")
                .isFalse();
    }

    @Test
    void aClosedTradeWithoutARecordIsUnreadable() {
        bisq.trade.protobuf.MuSigClosedTrade withoutRecord = bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                .setMyUserProfile(userProfile(tradeWithSecrets().trade().getMyself().getNetworkId(), "me").toProto(false))
                .build();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MuSigClosedTrade.fromProto(withoutRecord))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    // The protocol drives the state of a trade; a stored trade is created in its stored state
    private static MuSigTrade inState(MuSigTrade trade, MuSigTradeState state) {
        try {
            return MuSigTrade.fromProto(trade.toProto(false).toBuilder().setState(state.name()).build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] persistedBytes(MuSigTradeStore store) {
        // What PersistableStoreReaderWriter writes, without the length prefix
        return store.toAny().toByteArray();
    }

    private record TradeWithSecrets(MuSigTrade trade, List<byte[]> secrets) {
    }

    // Every key and signature field of both parties gets its own pattern, and the identity's private keys are added
    private static TradeWithSecrets tradeWithSecrets() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        List<byte[]> secrets = new ArrayList<>();
        fillSecrets(trade.getMyself(), 0xA0, secrets);
        fillSecrets(trade.getPeer(), 0xC0, secrets);
        bisq.security.protobuf.KeyBundle keyBundle = trade.getMyIdentity().getKeyBundle().toProto(false);
        secrets.add(keyBundle.getKeyPair().getPrivateKey().toByteArray());
        secrets.add(keyBundle.getTorKeyPair().getPrivateKey().toByteArray());
        secrets.add(keyBundle.getI2PKeyPair().getIdentityBytes().toByteArray());
        return new TradeWithSecrets(trade, secrets);
    }

    private static void fillSecrets(MuSigTradeParty party, int base, List<byte[]> secrets) {
        byte[][] s = new byte[16][];
        for (int i = 0; i < s.length; i++) {
            s[i] = sentinel(base + i);
            secrets.add(s[i]);
        }
        party.setMyPartialSignaturesMessage(new PartialSignaturesMessage(s[0], s[1], s[2], s[3], Optional.of(s[4]),
                Optional.empty(), Optional.empty(), Optional.empty()));
        party.setPeersPartialSignatures(partialSignatures(s[5], s[6], s[7], s[8], s[9]));
        party.setMyDepositPsbt(new DepositPsbt(s[10]));
        party.setMySwapTxSignatureResponse(new SwapTxSignatureResponse(Optional.of(s[11])));
        party.setPeersSwapTxSignature(SwapTxSignature.from(new SwapTxSignatureResponse(Optional.of(s[12]))));
        party.setMyCloseTradeResponse(new CloseTradeResponse(Optional.of(s[13]), Optional.empty(), Optional.empty()));
        party.setPeersOutputPrvKeyShare(new ByteArray(s[14]));
        party.setMyCustomPayoutPsbt(new CustomPayoutPsbt(s[15], "ab".repeat(32), 60_000, 40_000));
        byte[] customCloseResponse = sentinel(base + 16);
        secrets.add(customCloseResponse);
        party.setMyCustomCloseTradeResponse(new CustomCloseTradeResponse(customCloseResponse));
    }

    private static PartialSignatures partialSignatures(byte[] a, byte[] b, byte[] c, byte[] d, byte[] swap) {
        try {
            return PartialSignatures.fromProto(bisq.trade.protobuf.PartialSignatures.newBuilder()
                    .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(a))
                    .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(b))
                    .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(c))
                    .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(d))
                    .setSwapTxInputPartialSignature(ByteString.copyFrom(swap))
                    .build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    // 32 bytes of one value framed by two markers, which no other field of the trade contains
    private static byte[] sentinel(int value) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) value);
        bytes[0] = (byte) 0x5E;
        bytes[31] = (byte) 0xC7;
        return bytes;
    }

    private static boolean contains(byte[] data, byte[] pattern) {
        outer:
        for (int i = 0; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }
}
