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

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.encoding.Hex;
import bisq.common.market.Market;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.security.pow.ProofOfWork;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse;
import bisq.trade.mu_sig.messages.grpc.SwapTxSignatureResponse;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

// Rule 13 of docs/specifications/trade/mu-sig/closed-trades.md: a closed trade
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
        // Every trade which completed passed the write-ahead marker before its DepositTx was signed
        fixture.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        MuSigTrade trade = inState(fixture.trade(), completedState);
        assertThat(trade.isCommitted()).isTrue();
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

    // A log line with a trade, for example "Error exporting trade {}", must not write its secrets into the log file
    @Test
    void theTextOfATradeHasNoSecret() {
        TradeWithSecrets fixture = tradeWithSecrets();

        String text = fixture.trade().toString();

        // Hex, text, Base64 and the decimal list which Lombok prints for a byte array
        fixture.secrets().forEach(secret -> assertThat(text)
                .doesNotContain(Hex.encode(secret))
                .doesNotContain(new String(secret, StandardCharsets.UTF_8))
                .doesNotContain(Base64.getEncoder().encodeToString(secret))
                .doesNotContain(Arrays.toString(secret).replace("[", "").replace("]", "")));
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

    @ParameterizedTest
    @EnumSource(value = MuSigTradeState.class, names = {"FAILED", "FAILED_AT_PEER"})
    void aFailedTradeWithTheMarkerKeepsTheFullTradeAsDisputeEvidence(MuSigTradeState failedState)
            throws UnresolvableProtobufException {
        TradeWithSecrets fixture = tradeWithSecrets();
        fixture.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        MuSigTrade trade = inState(fixture.trade(), failedState);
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

    // deposit-confirmation.md rule 13: musigd reported RECLAIMED, so a final spend of an own deposit input conflicts
    // with the DepositTx, which can never confirm. Nothing of the trade can be on chain, so the trade is reduced. The
    // peer's report of the same failure is not trusted for that: a failed trade at the peer stays evidence
    @Test
    void aTradeWhoseDepositMusigdReclaimedIsNoDisputeEvidence() {
        TradeWithSecrets fixture = tradeWithSecrets();
        fixture.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        fixture.trade().setErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "", "reclaimed");
        MuSigTrade reclaimed = inState(fixture.trade(), MuSigTradeState.FAILED);

        assertThat(reclaimed.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
        assertThat(MuSigClosedTrade.isDisputeEvidence(reclaimed)).isFalse();
        MuSigClosedTrade closedTrade = MuSigClosedTrade.of(reclaimed,
                userProfile(reclaimed.getMyself().getNetworkId(), "me"),
                userProfile(reclaimed.getPeer().getNetworkId(), "peer"));
        assertThat(closedTrade.findDisputeEvidence()).isEmpty();
        byte[] written = closedTrade.toProto(false).toByteArray();
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());

        TradeWithSecrets atPeer = tradeWithSecrets();
        atPeer.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        atPeer.trade().setPeersErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "", "reclaimed");
        assertThat(MuSigClosedTrade.isDisputeEvidence(inState(atPeer.trade(), MuSigTradeState.FAILED_AT_PEER)))
                .isTrue();
        TradeWithSecrets otherFailure = tradeWithSecrets();
        otherFailure.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        otherFailure.trade().setErrorData(TradeProtocolFailure.UNKNOWN, "", "failed");
        assertThat(MuSigClosedTrade.isDisputeEvidence(inState(otherFailure.trade(), MuSigTradeState.FAILED)))
                .isTrue();
    }

    // A read of the closure can replace it while the closed trade is built. The closed trade reads it once, so its
    // state and whether it keeps the trade as evidence come from the same closure
    @Test
    void aClosedTradeTakesOneClosureForItsStateAndItsEvidence() {
        MuSigTrade trade = spy(inState(tradeWithSecrets().trade(), MuSigTradeState.SELLER_FORCE_CLOSED_TRADE));
        when(trade.getClosureState()).thenReturn(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE);

        MuSigClosedTrade closedTrade = MuSigClosedTrade.of(trade,
                userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer"));

        assertThat(closedTrade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        assertThat(closedTrade.findDisputeEvidence()).isEmpty();
    }

    // closed-trades.md rule 13a, warning-path.md rule 13: the Redirect Tx moved the funds to the redirection receivers,
    // and the peer's Claim Tx took them, so the trade is the evidence of a later case, also when the closure replaced a
    // cooperative one (bisq-musig ADR-0004 D6); the own Claim and a Penalty closure are reduced, with the closure as
    // the state of the history
    @Test
    void aRedirectedTradeIsDisputeEvidenceAndTheHistoryShowsTheReplacedClosure() {
        for (MuSigTradeState state : new MuSigTradeState[]{MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE}) {
            assertThat(MuSigClosedTrade.isDisputeEvidence(inState(tradeWithSecrets().trade(), state))).as(state.name())
                    .isTrue();
        }
        assertThat(MuSigClosedTrade.isDisputeEvidence(inState(tradeWithSecrets().trade(),
                MuSigTradeState.OWN_CLAIM_CLOSED_TRADE))).isFalse();
        TradeWithSecrets fixture = tradeWithSecrets();
        MuSigTrade replaced = inState(fixture.trade(), MuSigTradeState.SELLER_CLOSED_TRADE);
        replaced.setWarningPathClosure(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
        MuSigClosedTrade closedTrade = MuSigClosedTrade.of(replaced,
                userProfile(replaced.getMyself().getNetworkId(), "me"),
                userProfile(replaced.getPeer().getNetworkId(), "peer"));
        assertThat(closedTrade.getTradeState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
        assertThat(closedTrade.findDisputeEvidence()).isPresent();

        TradeWithSecrets claimed = tradeWithSecrets();
        MuSigTrade penalty = inState(claimed.trade(), MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
        penalty.setWarningPathClosure(MuSigTradeState.PENALTY_CLOSED_TRADE);
        MuSigClosedTrade reduced = MuSigClosedTrade.of(penalty,
                userProfile(penalty.getMyself().getNetworkId(), "me"),
                userProfile(penalty.getPeer().getNetworkId(), "peer"));
        assertThat(reduced.getTradeState()).isEqualTo(MuSigTradeState.PENALTY_CLOSED_TRADE);
        assertThat(reduced.findDisputeEvidence()).isEmpty();
        byte[] written = reduced.toProto(false).toByteArray();
        claimed.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());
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

    // A store of an earlier build can hold full records of a completed and of a failed committed trade. The load reduces
    // the completed one only: the written bytes lose its secrets and keep those of the dispute evidence (rule 13a)
    @Test
    void aStoreWithEvidenceAndACompletedFullRecordReducesOnlyTheCompleted() throws UnresolvableProtobufException {
        TradeWithSecrets completed = tradeWithSecrets(0xA0, 0xC0);
        completed.trade().setTradeCompletedDate(COMPLETED_DATE);
        completed.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        TradeWithSecrets failed = tradeWithSecrets(0x10, 0x30);
        failed.trade().markDepositSigningStarted(COMPLETED_DATE - 1);
        bisq.trade.protobuf.MuSigTradeStore storedByAnEarlierBuild = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addClosedTrades(fullRecord(inState(completed.trade(), MuSigTradeState.BUYER_CLOSED_TRADE)))
                .addClosedTrades(fullRecord(inState(failed.trade(), MuSigTradeState.FAILED)))
                .build();

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(storedByAnEarlierBuild);

        assertThat(loaded.hasClosedTradesReducedAtLoad()).isTrue();
        byte[] written = persistedBytes(loaded);
        completed.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());
        failed.secrets().forEach(secret -> assertThat(contains(written, secret)).isTrue());
        assertThat(loaded.getClosedTrades()).hasSize(2);
    }

    // A failed trade of an earlier build without the marker never signed a DepositTx, so its stored full record is
    // reduced at load as well
    @Test
    void aStoredFullFailedRecordWithoutTheMarkerIsReducedAtLoad() throws UnresolvableProtobufException {
        TradeWithSecrets fixture = tradeWithSecrets();
        bisq.trade.protobuf.MuSigTradeStore storedByAnEarlierBuild = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addClosedTrades(fullRecord(inState(fixture.trade(), MuSigTradeState.FAILED)))
                .build();

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(storedByAnEarlierBuild);

        assertThat(loaded.hasClosedTradesReducedAtLoad()).isTrue();
        assertThat(loaded.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.findDisputeEvidence()).isEmpty());
        byte[] written = persistedBytes(loaded);
        fixture.secrets().forEach(secret -> assertThat(contains(written, secret)).isFalse());
    }

    // The reduced record keeps the contract whole. Its messages hold public trade terms, the parties' network IDs and
    // salted account hashes. A field added to them is kept in every closed trade, so it needs a review of rule 13.
    @Test
    void theContractWhichTheReducedTradeKeepsHasOnlyItsKnownFields() {
        assertThat(fieldNames(bisq.contract.protobuf.Contract.getDescriptor()))
                .containsExactlyInAnyOrder("takeOfferDate", "offer", "tradeProtocolType", "twoPartyContract",
                        "multiPartyContract");
        assertThat(fieldNames(bisq.contract.protobuf.TwoPartyContract.getDescriptor()))
                .containsExactlyInAnyOrder("taker", "bisqEasyContract", "muSigContract");
        assertThat(fieldNames(bisq.contract.protobuf.Party.getDescriptor()))
                .containsExactlyInAnyOrder("role", "networkId", "saltedAccountPayloadHash");
        assertThat(fieldNames(bisq.contract.protobuf.MuSigContract.getDescriptor()))
                .containsExactlyInAnyOrder("baseSideAmount", "quoteSideAmount", "baseSidePaymentMethodSpec",
                        "quoteSidePaymentMethodSpec", "mediator", "arbitrator", "priceSpec", "marketPrice",
                        "burningmanSnapshotHeight", "burningmanSnapshotHash", "tradeProtocolVersion");
    }

    // The reduced record is a list of kept fields (rule 13): a field added to it must be named here and in the rule
    @Test
    void theReducedTradeHasOnlyTheFieldsWhichTheHistoryShows() {
        assertThat(fieldNames(bisq.trade.protobuf.MuSigReducedTrade.getDescriptor()))
                .containsExactlyInAnyOrder("id", "tradeRole", "contract", "state", "tradeCompletedDate");
        assertThat(fieldNames(bisq.trade.protobuf.MuSigClosedTrade.getDescriptor()))
                .containsExactlyInAnyOrder("trade", "reducedTrade", "myUserProfile", "peerUserProfile");
    }

    // MuSigClosedTrade repeats the rule of Trade.getDisplayOfferDirection, which needs the full trade
    @ParameterizedTest
    @CsvSource({"BTC, EUR, SELL, true", "BTC, EUR, SELL, false", "BTC, EUR, BUY, true", "BTC, EUR, BUY, false",
            "XMR, BTC, SELL, true", "XMR, BTC, SELL, false", "XMR, BTC, BUY, true", "XMR, BTC, BUY, false"})
    void theDisplayDirectionOfAClosedTradeIsThatOfTheTrade(String baseCurrency,
                                                           String quoteCurrency,
                                                           Direction makersDirection,
                                                           boolean isMaker) {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, makersDirection, isMaker,
                new Market(baseCurrency, quoteCurrency, baseCurrency, quoteCurrency));

        MuSigClosedTrade closedTrade = MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer"));

        assertThat(closedTrade.getDisplayOfferDirection()).isEqualTo(trade.getDisplayOfferDirection());
    }

    // The ID of a reduced record is derived from its contract (TradeId), and the history shows its first 8 characters.
    // A store with such a record still loads its other closed trades (rule 11 of closed-trades.md).
    @Test
    void aReducedRecordWhoseIdIsNotTheIdOfItsContractIsSkipped() throws UnresolvableProtobufException {
        MuSigTrade trade = inState(tradeWithSecrets().trade(), MuSigTradeState.BUYER_CLOSED_TRADE);
        MuSigTrade otherTrade = inState(tradeWithSecrets().trade(), MuSigTradeState.SELLER_CLOSED_TRADE);
        bisq.trade.protobuf.MuSigClosedTrade valid = MuSigClosedTrade.of(trade,
                userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")).toProto(false);
        bisq.trade.protobuf.MuSigClosedTrade otherValid = MuSigClosedTrade.of(otherTrade,
                userProfile(otherTrade.getMyself().getNetworkId(), "me"),
                userProfile(otherTrade.getPeer().getNetworkId(), "peer")).toProto(false);
        bisq.trade.protobuf.MuSigClosedTrade shortId = valid.toBuilder()
                .setReducedTrade(valid.getReducedTrade().toBuilder().setId("abc"))
                .build();
        bisq.trade.protobuf.MuSigClosedTrade idOfAnotherContract = valid.toBuilder()
                .setReducedTrade(valid.getReducedTrade().toBuilder().setId(otherTrade.getId()))
                .build();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MuSigClosedTrade.fromProto(shortId))
                .isInstanceOf(UnresolvableProtobufException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MuSigClosedTrade.fromProto(idOfAnotherContract))
                .isInstanceOf(UnresolvableProtobufException.class);
        MuSigTradeStore loaded = MuSigTradeStore.fromProto(bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addClosedTrades(shortId)
                .addClosedTrades(otherValid)
                .build());
        assertThat(loaded.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(otherTrade.getId()));
    }

    // A trade ID is closed once, so a file which holds it twice is damaged. The load keeps the dispute evidence, so that
    // the full record of a failed trade is not lost to a reduced copy (rule 13a)
    @ParameterizedTest
    @CsvSource({"true", "false"})
    void aStoreWithTwoRecordsOfOneTradeKeepsTheDisputeEvidence(boolean evidenceFirst)
            throws UnresolvableProtobufException {
        MuSigTrade trade = tradeWithSecrets().trade();
        UserProfile me = userProfile(trade.getMyself().getNetworkId(), "me");
        UserProfile peer = userProfile(trade.getPeer().getNetworkId(), "peer");
        bisq.trade.protobuf.MuSigClosedTrade reduced = MuSigClosedTrade.of(inState(trade, MuSigTradeState.FAILED), me,
                peer).toProto(false);
        trade.markDepositSigningStarted(COMPLETED_DATE - 1);
        bisq.trade.protobuf.MuSigClosedTrade evidence = MuSigClosedTrade.of(inState(trade, MuSigTradeState.FAILED), me,
                peer).toProto(false);
        assertThat(evidence.hasTrade()).isTrue();

        MuSigTradeStore loaded = MuSigTradeStore.fromProto(bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addClosedTrades(evidenceFirst ? evidence : reduced)
                .addClosedTrades(evidenceFirst ? reduced : evidence)
                .build());

        assertThat(loaded.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.findDisputeEvidence()).isPresent());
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

    // A closed trade as a build before the reduced record stored it
    private static bisq.trade.protobuf.MuSigClosedTrade fullRecord(MuSigTrade trade) {
        return bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                .setTrade(trade.toProto(false))
                .setMyUserProfile(userProfile(trade.getMyself().getNetworkId(), "me").toProto(false))
                .setPeerUserProfile(userProfile(trade.getPeer().getNetworkId(), "peer").toProto(false))
                .build();
    }

    private static List<String> fieldNames(Descriptors.Descriptor descriptor) {
        return descriptor.getFields().stream().map(Descriptors.FieldDescriptor::getName).toList();
    }

    private static byte[] persistedBytes(MuSigTradeStore store) {
        // What PersistableStoreReaderWriter writes, without the length prefix
        return store.toAny().toByteArray();
    }

    private record TradeWithSecrets(MuSigTrade trade, List<byte[]> secrets) {
    }

    // Every key, signature and transaction field and the account data of both parties gets its own pattern, and the
    // identity's private keys are added
    private static TradeWithSecrets tradeWithSecrets() {
        return tradeWithSecrets(0xA0, 0xC0);
    }

    // Two trades of one test need other bases, so that their sentinels differ
    private static TradeWithSecrets tradeWithSecrets(int myBase, int peerBase) {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        List<byte[]> secrets = new ArrayList<>();
        fillSecrets(trade.getMyself(), myBase, secrets);
        fillSecrets(trade.getPeer(), peerBase, secrets);
        bisq.security.protobuf.KeyBundle keyBundle = trade.getMyIdentity().getKeyBundle().toProto(false);
        secrets.add(keyBundle.getKeyPair().getPrivateKey().toByteArray());
        secrets.add(keyBundle.getTorKeyPair().getPrivateKey().toByteArray());
        secrets.add(keyBundle.getI2PKeyPair().getIdentityBytes().toByteArray());
        return new TradeWithSecrets(trade, secrets);
    }

    private static void fillSecrets(MuSigTradeParty party, int base, List<byte[]> secrets) {
        byte[][] s = new byte[23][];
        for (int i = 0; i < s.length; i++) {
            s[i] = sentinel(base + i);
            secrets.add(s[i]);
        }
        // The peer's key and nonce shares are validated points, which are public; the own messages hold the half
        // DepositPsbt and are not validated
        party.setMyPubKeySharesResponse(new PubKeySharesResponse(s[17], s[18], s[19], 100,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        party.setMyNonceSharesMessage(nonceSharesMessage(s[20], s[21]));
        party.setDepositTx(new ByteArray(s[22]));
        // The account data of both traders is not kept either (rule 13)
        String holderName = "Holder sentinel " + Integer.toHexString(base);
        secrets.add(holderName.getBytes(StandardCharsets.UTF_8));
        party.setAccountPayload(new NationalBankAccountPayload("account-" + base, "DE", "EUR",
                Optional.of(holderName), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                "DE902" + base, Optional.empty(), Optional.empty()));
        party.setMyPartialSignaturesMessage(new PartialSignaturesMessage(s[0], s[1], s[2], s[3], Optional.of(s[4]),
                Optional.empty(), Optional.empty(), Optional.empty()));
        party.setPeersPartialSignatures(partialSignatures(s[5], s[6], s[7], s[8], s[9]));
        party.setMyDepositPsbt(new DepositPsbt(s[10]));
        party.setMySwapTxSignatureResponse(new SwapTxSignatureResponse(Optional.of(s[11])));
        party.setPeersSwapTxSignature(SwapTxSignature.from(new SwapTxSignatureResponse(Optional.of(s[12]))));
        party.setMyCloseTradeResponse(new CloseTradeResponse(Optional.of(s[13]), Optional.empty(), Optional.empty()));
        party.setPeersOutputPrvKeyShare(new ByteArray(s[14]));
        party.setMyCustomPayoutPsbt(new CustomPayoutPsbt(s[15], "ab".repeat(32), 60_000, 40_000));
        party.setMyCustomCloseTradeResponse(new CustomCloseTradeResponse(s[16]));
    }

    private static NonceSharesMessage nonceSharesMessage(byte[] halfDepositPsbt, byte[] swapTxInputNonceShare) {
        try {
            return NonceSharesMessage.fromProto(bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                    .setHalfDepositPsbt(ByteString.copyFrom(halfDepositPsbt))
                    .setSwapTxInputNonceShare(ByteString.copyFrom(swapTxInputNonceShare))
                    .build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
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
