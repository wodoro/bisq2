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

package bisq.trade.mu_sig.messages.network.handler;

import bisq.burningman.AuthorizedBurningmanListByBlock;
import bisq.burningman.BurningmanData;
import bisq.burningman.BurningmanService;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.burningman.mu_sig.MuSigBurningmanSnapshotService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigTradeBurningmanSnapshotTest {
    private static final long REDIRECTION_AMOUNT_MSAT = 300_000_000;
    private static final long PREPARED_TX_FEE_RATE = 2_500;

    // INV-0007-14: a trade restored while a newer snapshot exists uses its persisted snapshot, fee
    // receiver and receiver list.
    @Test
    void restoredTradeUsesItsPersistedSnapshotWhenANewerOneExists() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        BurningmanSnapshot newer = newerSnapshot();
        assertThat(newer.getHeight()).isGreaterThan(MuSigTestTrades.SNAPSHOT.getHeight());

        assertThat(restored.getBurningmanSnapshot()).contains(MuSigTestTrades.SNAPSHOT);
        long rate = restored.getFeeRates().preparedTxFeeRate();
        List<ReceiverAddressAndAmount> receivers = toList(PartialSignaturesRequestUtil.getBurningMenDPTReceivers(restored,
                REDIRECTION_AMOUNT_MSAT, rate));
        assertThat(receivers).isEqualTo(toList(DelayedPayoutTxReceiverService.computeReceivers(
                MuSigTestTrades.SNAPSHOT.getReceivers(), REDIRECTION_AMOUNT_MSAT, rate)));
        assertThat(receivers).isNotEqualTo(toList(DelayedPayoutTxReceiverService.computeReceivers(
                newer.getReceivers(), REDIRECTION_AMOUNT_MSAT, rate)));

        ReceiverAddressAndAmount feeReceiver = NonceSharesRequestUtil.getTradeFeeReceiver(restored, 1_092);
        assertThat(feeReceiver.getAddress())
                .isEqualTo(MuSigTestTrades.SNAPSHOT.selectTradeFeeReceiver(restored.getId()).getAddress());
        assertThat(feeReceiver.getAmount()).isEqualTo(1_092);
        assertThat(feeReceiver).isEqualTo(NonceSharesRequestUtil.getTradeFeeReceiver(trade, 1_092));
    }

    // INV-0007-09: both peers derive the same fee receiver (address and amount) and Redirect receivers
    // from the contract and the snapshot.
    @Test
    void makerAndTakerDeriveTheSameReceiversFromOneContract() {
        MuSigTrade makerTrade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        MuSigTrade takerTrade = MuSigTestTrades.createPeersTrade(makerTrade);
        assertThat(takerTrade.getId()).isEqualTo(makerTrade.getId());
        assertThat(takerTrade.isTaker()).isTrue();
        assertThat(takerTrade.isBuyer()).isNotEqualTo(makerTrade.isBuyer());

        assertThat(NonceSharesRequestUtil.getTradeFeeReceiver(takerTrade, 1_092))
                .isEqualTo(NonceSharesRequestUtil.getTradeFeeReceiver(makerTrade, 1_092));
        assertThat(toList(PartialSignaturesRequestUtil.getBurningMenDPTReceivers(takerTrade, REDIRECTION_AMOUNT_MSAT,
                PREPARED_TX_FEE_RATE)))
                .isEqualTo(toList(PartialSignaturesRequestUtil.getBurningMenDPTReceivers(makerTrade, REDIRECTION_AMOUNT_MSAT,
                        PREPARED_TX_FEE_RATE)));
    }

    @Test
    void snapshotNotNamedInTheContractIsRefused() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        BurningmanSnapshot newer = newerSnapshot();
        assertThatThrownBy(() -> trade.setBurningmanSnapshot(newer)).isInstanceOf(IllegalArgumentException.class);

        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        bisq.trade.protobuf.Trade swapped = proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().setBurningmanSnapshot(newer.toProto(false)))
                .build();
        assertThatThrownBy(() -> MuSigTrade.fromProto(swapped)).isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void tradeWithoutASnapshotBuildsNoRedirectReceivers() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        MuSigTrade withoutSnapshot = MuSigTrade.fromProto(proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().clearBurningmanSnapshot())
                .build());
        assertThat(withoutSnapshot.getBurningmanSnapshot()).isEmpty();
        assertThatThrownBy(() -> PartialSignaturesRequestUtil.getBurningMenDPTReceivers(withoutSnapshot, REDIRECTION_AMOUNT_MSAT,
                PREPARED_TX_FEE_RATE))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> NonceSharesRequestUtil.getTradeFeeReceiver(withoutSnapshot, 1_092))
                .isInstanceOf(IllegalStateException.class);
    }

    // INV-0007-09 (contract part): the snapshot reference is signed contract data.
    @Test
    void contractHashCoversTheSnapshotReference() throws UnresolvableProtobufException {
        MuSigContract contract = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true).getContract();
        bisq.contract.protobuf.Contract proto = contract.toProto(false);
        MuSigContract restored = MuSigContract.fromProto(proto);
        assertThat(restored).isEqualTo(contract);
        assertThat(restored.getBurningmanSnapshotHeight()).isEqualTo(MuSigTestTrades.SNAPSHOT.getHeight());
        assertThat(restored.getBurningmanSnapshotHash()).isEqualTo(MuSigTestTrades.SNAPSHOT.getHash());

        byte[] contractHash = ContractService.getContractHash(contract);
        assertThat(ContractService.getContractHash(restored)).isEqualTo(contractHash);
        MuSigContract otherHeight = MuSigContract.fromProto(withSnapshotReference(proto, 2,
                contract.getBurningmanSnapshotHash()));
        assertThat(ContractService.getContractHash(otherHeight)).isNotEqualTo(contractHash);
        byte[] otherHashBytes = contract.getBurningmanSnapshotHash();
        otherHashBytes[31] ^= 1;
        MuSigContract otherHash = MuSigContract.fromProto(withSnapshotReference(proto,
                contract.getBurningmanSnapshotHeight(), otherHashBytes));
        assertThat(ContractService.getContractHash(otherHash)).isNotEqualTo(contractHash);

        // A contract without a reference, as an older client would send it, is not a valid contract.
        assertThatThrownBy(() -> MuSigContract.fromProto(withSnapshotReference(proto, 0, new byte[0])))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    private static bisq.contract.protobuf.Contract withSnapshotReference(bisq.contract.protobuf.Contract proto,
                                                                          int height,
                                                                          byte[] hash) {
        bisq.contract.protobuf.TwoPartyContract twoParty = proto.getTwoPartyContract();
        return proto.toBuilder()
                .setTwoPartyContract(twoParty.toBuilder()
                        .setMuSigContract(twoParty.getMuSigContract().toBuilder()
                                .setBurningmanSnapshotHeight(height)
                                .setBurningmanSnapshotHash(ByteString.copyFrom(hash))))
                .build();
    }

    // A newer oracle list on regtest with other shares than the fixture the test trades hold.
    private static BurningmanSnapshot newerSnapshot() {
        AuthorizedBurningmanListByBlock list = new AuthorizedBurningmanListByBlock(false, 7, List.of(
                new BurningmanData("bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0", 0.2),
                new BurningmanData("bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k", 0.8)));
        list.setPublishDate(System.currentTimeMillis());
        ObservableSet<AuthorizedBurningmanListByBlock> lists = new ObservableSet<>();
        lists.add(list);
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenAnswer(invocation -> List.copyOf(lists));
        return new MuSigBurningmanSnapshotService(burningmanService, BitcoinNetwork.REGTEST)
                .findNewestUsableSnapshot()
                .orElseThrow();
    }

    private static List<ReceiverAddressAndAmount> toList(Iterable<ReceiverAddressAndAmount> receivers) {
        return StreamSupport.stream(receivers.spliterator(), false).toList();
    }
}
