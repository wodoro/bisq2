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
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A trade party either rejected the mediation result or holds custom payout data, never both (bisq-musig ADR-0006). The
 * proto parser refuses a stored party with both; the setters refuse to create one, so that no handler can store such a
 * party and break its own next load.
 */
class MuSigTradePartyTest {
    private static final String TX_ID = "ab".repeat(32);

    @Test
    void aPartyWithItsOwnCustomPayoutPsbtCannotRejectAndStaysUnrejected() {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        party.setMyCustomPayoutPsbt(createLocalPsbt());

        assertThatThrownBy(party::setMediationResultRejected).isInstanceOf(IllegalStateException.class);

        assertThat(party.isMediationResultRejected()).isFalse();
        assertThat(party.getCustomPayoutData()).isPresent();
    }

    @Test
    void aPartyWithThePeersCustomPayoutPsbtCannotRejectAndStaysUnrejected() {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        party.setPeersCustomPayoutPsbt(createPeerPsbt());

        assertThatThrownBy(party::setMediationResultRejected).isInstanceOf(IllegalStateException.class);

        assertThat(party.isMediationResultRejected()).isFalse();
    }

    @Test
    void aPartyWhichRejectedTakesNoCustomPayoutPsbtAndKeepsNoData() {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        party.setMediationResultRejected();

        assertThatThrownBy(() -> party.setMyCustomPayoutPsbt(createLocalPsbt()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> party.setPeersCustomPayoutPsbt(createPeerPsbt()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(party.getCustomPayoutData()).isEmpty();
        assertThat(party.isMediationResultRejected()).isTrue();
    }

    @Test
    void eachOfTheExclusiveStatesAloneRoundTrips() throws UnresolvableProtobufException {
        MuSigTradeParty rejecting = new MuSigTradeParty(createNetworkId());
        rejecting.setMediationResultRejected();
        MuSigTradeParty local = new MuSigTradeParty(createNetworkId());
        local.setMyCustomPayoutPsbt(createLocalPsbt());
        MuSigTradeParty peer = new MuSigTradeParty(createNetworkId());
        peer.setPeersCustomPayoutPsbt(createPeerPsbt());

        MuSigTradeParty restoredRejecting = MuSigTradeParty.fromProto(rejecting.toProto(false));
        MuSigTradeParty restoredLocal = MuSigTradeParty.fromProto(local.toProto(false));
        MuSigTradeParty restoredPeer = MuSigTradeParty.fromProto(peer.toProto(false));

        assertThat(restoredRejecting.isMediationResultRejected()).isTrue();
        assertThat(restoredRejecting.getCustomPayoutData()).isEmpty();
        assertThat(restoredLocal.isMediationResultRejected()).isFalse();
        assertThat(restoredLocal.getCustomPayoutData()).isEqualTo(local.getCustomPayoutData());
        assertThat(restoredPeer.isMediationResultRejected()).isFalse();
        assertThat(restoredPeer.getCustomPayoutData()).isEqualTo(peer.getCustomPayoutData());
    }

    // closed-trades.md rule 13g: the redaction of a finished trade reports a change only once
    @Test
    void theRedactionRemovesTheAccountPayloadAndReportsWhetherItHeldOne() throws UnresolvableProtobufException {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        party.setAccountPayload(new NationalBankAccountPayload("account", "DE", "EUR", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE902", Optional.empty(),
                Optional.empty()));

        assertThat(party.redactAccountPayload()).isTrue();
        assertThat(party.getAccountPayload()).isEmpty();
        assertThat(party.redactAccountPayload()).isFalse();
        assertThat(MuSigTradeParty.fromProto(party.toProto(false)).getAccountPayload()).isEmpty();
    }

    // deposit-confirmation.md rule 8: the trade view rebuilds the payment step when the peer's data arrives late, so
    // the flag follows the data, also through a load and the redaction
    @Test
    void theAccountPayloadFlagFollowsTheData() throws UnresolvableProtobufException {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        List<Boolean> seen = new ArrayList<>();
        party.accountPayloadPresentObservable().addObserver(seen::add);

        party.setAccountPayload(new NationalBankAccountPayload("account", "DE", "EUR", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE902", Optional.empty(),
                Optional.empty()));
        MuSigTradeParty loaded = MuSigTradeParty.fromProto(party.toProto(false));
        party.redactAccountPayload();

        assertThat(seen).containsExactly(false, true, false);
        assertThat(loaded.accountPayloadPresentObservable().get()).isTrue();
    }

    private static CustomPayoutPsbt createLocalPsbt() {
        return new CustomPayoutPsbt(new byte[]{1, 2, 3}, TX_ID, 60_000, 40_000);
    }

    private static PeerCustomPayoutPsbt createPeerPsbt() {
        return new PeerCustomPayoutPsbt(TX_ID, new byte[]{4, 5, 6});
    }

    private static NetworkId createNetworkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9999)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "trade-party-test-key");
        return new NetworkId(addresses, pubKey);
    }
}
