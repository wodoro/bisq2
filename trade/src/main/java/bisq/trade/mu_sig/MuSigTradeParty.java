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

import bisq.account.accounts.AccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.observable.Observable;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractSignatureData;
import bisq.network.identity.NetworkId;
import bisq.trade.TradeParty;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse;
import bisq.trade.mu_sig.messages.grpc.SwapTxSignatureResponse;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;

// The text of a party lists no protocol field: they hold key shares, signatures, the DepositTx and account data, and
// a trade appears in log lines. A field is printed only when it is included on purpose.
@ToString(callSuper = true, onlyExplicitlyIncluded = true)
@EqualsAndHashCode(callSuper = true)
@Getter
public final class MuSigTradeParty extends TradeParty {
    private Optional<PubKeySharesResponse> myPubKeySharesResponse = Optional.empty();
    private Optional<PubKeyShares> peersPubKeyShares = Optional.empty();
    private Optional<NonceSharesMessage> myNonceSharesMessage = Optional.empty();
    private Optional<NonceShares> peersNonceShares = Optional.empty();
    private Optional<PartialSignaturesMessage> myPartialSignaturesMessage = Optional.empty();
    private Optional<PartialSignatures> peersPartialSignatures = Optional.empty();
    private Optional<DepositPsbt> myDepositPsbt = Optional.empty();
    private Optional<ByteArray> depositTx = Optional.empty();
    private Optional<SwapTxSignatureResponse> mySwapTxSignatureResponse = Optional.empty();
    private Optional<SwapTxSignature> peersSwapTxSignature = Optional.empty();
    private Optional<CloseTradeResponse> myCloseTradeResponse = Optional.empty();
    private Optional<ByteArray> peersOutputPrvKeyShare = Optional.empty();
    // Volatile, as the redaction of a finished trade clears it on a trade task while the UI thread reads it
    private volatile Optional<AccountPayload<?>> accountPayload = Optional.empty();
    // Whether accountPayload is present, for a view which shows the data: the taker can get the maker's data in a
    // later state than the one which built the view (deposit-confirmation.md rule 8). Derived, so not compared
    @Getter(AccessLevel.NONE)
    @EqualsAndHashCode.Exclude
    private final Observable<Boolean> accountPayloadPresentObservable = new Observable<>(false);
    private Optional<MuSigCustomPayoutPartyData> customPayoutData = Optional.empty();
    @Getter(AccessLevel.NONE)
    private final Observable<Boolean> mediationResultRejectedObservable = new Observable<>(false);

    public MuSigTradeParty(NetworkId networkId) {
        super(networkId);

        verify();
    }

    public MuSigTradeParty(NetworkId networkId,
                           Optional<PubKeySharesResponse> myPubKeySharesResponse,
                           Optional<PubKeyShares> peersPubKeyShares,
                           Optional<NonceSharesMessage> myNonceSharesMessage,
                           Optional<NonceShares> peersNonceShares,
                           Optional<PartialSignaturesMessage> myPartialSignaturesMessage,
                           Optional<PartialSignatures> peersPartialSignatures,
                           Optional<DepositPsbt> myDepositPsbt,
                           Optional<ByteArray> depositTx,
                           Optional<SwapTxSignatureResponse> mySwapTxSignatureResponse,
                           Optional<SwapTxSignature> peersSwapTxSignature,
                           Optional<CloseTradeResponse> myCloseTradeResponse,
                           Optional<ByteArray> peersOutputPrvKeyShare,
                           Optional<AccountPayload<?>> accountPayload,
                           Optional<MuSigCustomPayoutPartyData> customPayoutData,
                           boolean mediationResultRejected) {
        super(networkId);

        this.myPubKeySharesResponse = myPubKeySharesResponse;
        this.peersPubKeyShares = peersPubKeyShares;
        this.myNonceSharesMessage = myNonceSharesMessage;
        this.peersNonceShares = peersNonceShares;
        this.myPartialSignaturesMessage = myPartialSignaturesMessage;
        this.peersPartialSignatures = peersPartialSignatures;
        this.myDepositPsbt = myDepositPsbt;
        this.depositTx = depositTx;
        this.mySwapTxSignatureResponse = mySwapTxSignatureResponse;
        this.peersSwapTxSignature = peersSwapTxSignature;
        this.myCloseTradeResponse = myCloseTradeResponse;
        this.peersOutputPrvKeyShare = peersOutputPrvKeyShare;
        updateAccountPayload(accountPayload);
        this.customPayoutData = customPayoutData;
        mediationResultRejectedObservable.set(mediationResultRejected);

        verify();
    }

    private void verify() {
        checkArgument(!isMediationResultRejected() || customPayoutData.isEmpty(),
                "Mediation rejection and custom payout data are mutually exclusive");
    }

    @Override
    public bisq.trade.protobuf.TradeParty.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigTradeParty.Builder builder = bisq.trade.protobuf.MuSigTradeParty.newBuilder();
        myPubKeySharesResponse.ifPresent(e -> builder.setMyPubKeySharesResponse(e.toProto(serializeForHash)));
        peersPubKeyShares.ifPresent(e -> builder.setPeersPubKeyShares(e.toProto(serializeForHash)));
        myNonceSharesMessage.ifPresent(e -> builder.setMyNonceSharesMessage(e.toProto(serializeForHash)));
        peersNonceShares.ifPresent(e -> builder.setPeersNonceShares(e.toProto(serializeForHash)));
        myPartialSignaturesMessage.ifPresent(e -> builder.setMyPartialSignaturesMessage(e.toProto(serializeForHash)));
        peersPartialSignatures.ifPresent(e -> builder.setPeersPartialSignatures(e.toProto(serializeForHash)));
        myDepositPsbt.ifPresent(e -> builder.setMyDepositPsbt(e.toProto(serializeForHash)));
        depositTx.ifPresent(e -> builder.setDepositTx(e.toProto(serializeForHash)));
        mySwapTxSignatureResponse.ifPresent(e -> builder.setMySwapTxSignatureResponse(e.toProto(serializeForHash)));
        peersSwapTxSignature.ifPresent(e -> builder.setPeersSwapTxSignature(e.toProto(serializeForHash)));
        myCloseTradeResponse.ifPresent(e -> builder.setMyCloseTradeResponse(e.toProto(serializeForHash)));
        peersOutputPrvKeyShare.ifPresent(e -> builder.setPeersOutputPrvKeyShare(e.toProto(serializeForHash)));
        accountPayload.ifPresent(e -> builder.setAccountPayload(e.toProto(serializeForHash)));
        customPayoutData.ifPresent(e -> builder.setCustomPayoutData(e.toProto(serializeForHash)));
        builder.setMediationResultRejected(isMediationResultRejected());
        return getTradePartyBuilder(serializeForHash).setMuSigTradeParty(builder);
    }

    public static MuSigTradeParty fromProto(bisq.trade.protobuf.TradeParty proto) throws UnresolvableProtobufException {
        try {
            bisq.trade.protobuf.MuSigTradeParty muSigTradePartyProto = proto.getMuSigTradeParty();
            MuSigTradeParty tradeParty = new MuSigTradeParty(
                    NetworkId.fromProto(proto.getNetworkId()),
                    muSigTradePartyProto.hasMyPubKeySharesResponse()
                            ? Optional.of(PubKeySharesResponse.fromProto(muSigTradePartyProto.getMyPubKeySharesResponse()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasPeersPubKeyShares()
                            ? Optional.of(PubKeyShares.fromProto(muSigTradePartyProto.getPeersPubKeyShares()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasMyNonceSharesMessage()
                            ? Optional.of(NonceSharesMessage.fromProto(muSigTradePartyProto.getMyNonceSharesMessage()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasPeersNonceShares()
                            ? Optional.of(NonceShares.fromProto(muSigTradePartyProto.getPeersNonceShares()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasMyPartialSignaturesMessage()
                            ? Optional.of(PartialSignaturesMessage.fromProto(muSigTradePartyProto.getMyPartialSignaturesMessage()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasPeersPartialSignatures()
                            ? Optional.of(PartialSignatures.fromProto(muSigTradePartyProto.getPeersPartialSignatures()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasMyDepositPsbt()
                            ? Optional.of(DepositPsbt.fromProto(muSigTradePartyProto.getMyDepositPsbt()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasDepositTx()
                            ? Optional.of(ByteArray.fromProto(muSigTradePartyProto.getDepositTx()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasMySwapTxSignatureResponse()
                            ? Optional.of(SwapTxSignatureResponse.fromProto(muSigTradePartyProto.getMySwapTxSignatureResponse()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasPeersSwapTxSignature()
                            ? Optional.of(SwapTxSignature.fromProto(muSigTradePartyProto.getPeersSwapTxSignature()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasMyCloseTradeResponse()
                            ? Optional.of(CloseTradeResponse.fromProto(muSigTradePartyProto.getMyCloseTradeResponse()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasPeersOutputPrvKeyShare()
                            ? Optional.of(ByteArray.fromProto(muSigTradePartyProto.getPeersOutputPrvKeyShare()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasAccountPayload()
                            ? Optional.of(AccountPayload.fromProto(muSigTradePartyProto.getAccountPayload()))
                            : Optional.empty(),
                    muSigTradePartyProto.hasCustomPayoutData()
                            ? Optional.of(MuSigCustomPayoutPartyData.fromProto(muSigTradePartyProto.getCustomPayoutData()))
                            : Optional.empty(),
                    muSigTradePartyProto.getMediationResultRejected()
            );
            // The dispute requests carry both contract signatures (MuSigContractSignatures)
            if (proto.hasContractSignatureData()) {
                tradeParty.getContractSignatureData().set(ContractSignatureData.fromProto(proto.getContractSignatureData()));
            }
            return tradeParty;
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    public void setMyPubKeySharesResponse(PubKeySharesResponse myPubKeySharesResponse) {
        this.myPubKeySharesResponse = Optional.of(myPubKeySharesResponse);
    }

    public void setPeersPubKeyShares(PubKeyShares peersPubKeyShares) {
        this.peersPubKeyShares = Optional.of(peersPubKeyShares);
    }

    public void setMyNonceSharesMessage(NonceSharesMessage myNonceSharesMessage) {
        this.myNonceSharesMessage = Optional.of(myNonceSharesMessage);
    }

    public void setPeersNonceShares(NonceShares peersNonceShares) {
        this.peersNonceShares = Optional.of(peersNonceShares);
    }

    public void setMyPartialSignaturesMessage(PartialSignaturesMessage myPartialSignaturesMessage) {
        this.myPartialSignaturesMessage = Optional.of(myPartialSignaturesMessage);
    }

    public void setPeersPartialSignatures(PartialSignatures peersPartialSignatures) {
        this.peersPartialSignatures = Optional.of(peersPartialSignatures);
    }

    public void setMyDepositPsbt(DepositPsbt myDepositPsbt) {
        this.myDepositPsbt = Optional.of(myDepositPsbt);
    }

    public void setDepositTx(ByteArray depositTx) {
        this.depositTx = Optional.of(depositTx);
    }

    public void setMySwapTxSignatureResponse(SwapTxSignatureResponse mySwapTxSignatureResponse) {
        this.mySwapTxSignatureResponse = Optional.of(mySwapTxSignatureResponse);
    }

    public void setPeersSwapTxSignature(SwapTxSignature peersSwapTxSignature) {
        this.peersSwapTxSignature = Optional.of(peersSwapTxSignature);
    }

    public void setMyCloseTradeResponse(CloseTradeResponse myCloseTradeResponse) {
        this.myCloseTradeResponse = Optional.of(myCloseTradeResponse);
    }

    public void setPeersOutputPrvKeyShare(ByteArray peersOutputPrvKeyShare) {
        this.peersOutputPrvKeyShare = Optional.of(peersOutputPrvKeyShare);
    }

    public void setAccountPayload(AccountPayload<?> accountPayload) {
        updateAccountPayload(Optional.of(accountPayload));
    }

    // The one writer of accountPayload, so that its flag cannot be left behind. The data first, so that an observer of
    // the flag reads the data
    private void updateAccountPayload(Optional<AccountPayload<?>> accountPayload) {
        this.accountPayload = accountPayload;
        accountPayloadPresentObservable.set(accountPayload.isPresent());
    }

    public ReadOnlyObservable<Boolean> accountPayloadPresentObservable() {
        return accountPayloadPresentObservable;
    }

    /**
     * Removes the payment account data of the party from a finished trade (closed-trades.md rule 13g).
     *
     * @return whether the party held account data
     */
    public boolean redactAccountPayload() {
        boolean held = accountPayload.isPresent();
        updateAccountPayload(Optional.empty());
        return held;
    }

    // The setters keep the invariant of verify(), which fromProto checks, so that no party is stored which its next
    // load refuses
    public void setMyCustomPayoutPsbt(CustomPayoutPsbt myCustomPayoutPsbt) {
        checkNotRejected();
        this.customPayoutData = Optional.of(MuSigCustomPayoutPartyData.forLocalParty(myCustomPayoutPsbt));
    }

    public void setPeersCustomPayoutPsbt(PeerCustomPayoutPsbt peersCustomPayoutPsbt) {
        checkNotRejected();
        this.customPayoutData = Optional.of(MuSigCustomPayoutPartyData.forPeerParty(peersCustomPayoutPsbt));
    }

    private void checkNotRejected() {
        checkState(!isMediationResultRejected(),
                "A party which rejected the mediation result takes no custom payout data");
    }

    public void setMyCustomCloseTradeResponse(CustomCloseTradeResponse myCustomCloseTradeResponse) {
        customPayoutData
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot store a custom close response without local custom payout data"))
                .setMyCustomCloseTradeResponse(myCustomCloseTradeResponse);
    }

    public void setMediationResultRejected() {
        checkState(customPayoutData.isEmpty(), "A party with custom payout data cannot reject the mediation result");
        mediationResultRejectedObservable.set(true);
    }

    public boolean isMediationResultRejected() {
        return mediationResultRejectedObservable.get();
    }

    public ReadOnlyObservable<Boolean> mediationResultRejectedObservable() {
        return mediationResultRejectedObservable;
    }

}
