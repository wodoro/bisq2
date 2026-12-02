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

package bisq.support.mediation.mu_sig;

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.chat.ChatMessageType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.common.network.clear_net_address_types.LocalHostAddressTypeFacade;
import bisq.contract.mu_sig.MuSigContract;
import bisq.i18n.Res;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.pow.ProofOfWork;
import bisq.support.dispute.mu_sig.MuSigDisputeCasePaymentDetailsResponse;
import bisq.support.dispute.mu_sig.MuSigDisputeCaseDataMessage;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigMediatorServiceTest {
    private BannedUserService bannedUserService;

    @BeforeAll
    static void setupRes() {
        Res.setAndApplyLanguageTag("en");
    }

    // The verification methods under test take the banned user service only
    @BeforeEach
    void setUp() {
        bannedUserService = mock(BannedUserService.class);
        when(bannedUserService.isUserProfileBanned(any(String.class))).thenReturn(false);
        when(bannedUserService.isUserProfileBanned(any(UserProfile.class))).thenReturn(false);
        when(bannedUserService.isUserProfileBanned(any(NetworkId.class))).thenReturn(false);
    }

    // The agent's own trade chat gets one line which names the requester. The lines for the traders ("You
    // requested...", "Your trade peer requested...") are written in the trader's view and do not fit the agent
    @Test
    void theAgentsOwnChatGetsOneLineWhichNamesTheRequester() {
        Res.setAndApplyLanguageTag("en");
        MuSigOpenTradeChannelService channelService = mock(MuSigOpenTradeChannelService.class);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        UserProfile requester = spy(createUserProfile(1091));
        doReturn("nick-1091 [nym]").when(requester).getUserName();

        MuSigMediatorService.addCaseOpenedMessages(channelService, channel, requester);

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(channelService).addMediationOpenedMessage(eq(channel), text.capture());
        assertThat(text.getValue())
                .isNotEqualTo(Res.encode("authorizedRole.mediator.message.toRequester"))
                .isNotEqualTo(Res.encode("authorizedRole.mediator.message.toNonRequester"));
        assertThat(Res.decode(text.getValue())).contains("nick-1091 [nym]");
    }

    // A banned trader opens no mediation case
    @Test
    void verifyMediationRequestRejectsABannedRequester() {
        UserProfile requester = createUserProfile(1071);
        UserProfile peer = createUserProfile(1072);
        UserProfile mediator = createUserProfile(1073);
        MuSigContract contract = createContract(requester, peer, mediator, "offer-71",
                createNationalBankPayload("taker-account-71", "DE711"),
                createNationalBankPayload("maker-account-71", "DE712"));
        MuSigMediationRequest request = new MuSigMediationRequest("trade-71", contract, requester, peer, List.of(),
                mediator.getNetworkId());
        when(bannedUserService.isUserProfileBanned(requester)).thenReturn(true);

        assertThat(MuSigMediatorService.verifyMediationRequest(request, bannedUserService)).isEmpty();
    }

    // Without the contract signatures of both traders a request is refused (MuSigContractSignaturesTest)
    @Test
    void aRequestWithoutTheContractSignaturesOfBothTradersIsRefused() {
        UserProfile requester = createUserProfile(1061);
        UserProfile peer = createUserProfile(1062);
        UserProfile mediator = createUserProfile(1063);
        MuSigContract contract = createContract(requester, peer, mediator, "offer-61",
                createNationalBankPayload("taker-account-61", "DE611"),
                createNationalBankPayload("maker-account-61", "DE612"));
        MuSigMediationRequest request = new MuSigMediationRequest("trade-61", contract, requester, peer, List.of(),
                mediator.getNetworkId());

        assertThat(MuSigMediatorService.isContractSignedByBothTraders(request)).isFalse();
    }

    @Test
    void verifyMediationRequestMatchesAndPartiesAndMediatorAreConsistent() {
        UserProfile requester = createUserProfile(1001);
        UserProfile peer = createUserProfile(1002);
        UserProfile mediator = createUserProfile(1003);
        MuSigContract contract = createContract(requester, peer, mediator, "offer-10",
                createNationalBankPayload("taker-account-10", "DE101"),
                createNationalBankPayload("maker-account-10", "DE102"));
        MuSigMediationRequest request = new MuSigMediationRequest(
                "trade-10",
                contract,
                requester,
                peer,
                List.of(),
                mediator.getNetworkId()
        );

        Optional<UserProfile> verifiedRequester = MuSigMediatorService.verifyMediationRequest(
                request,
                bannedUserService
        );

        assertThat(verifiedRequester).containsSame(requester);
    }

    @Test
    void muSigMediationRequestProvidesMediatorReceiverPublicKey() {
        UserProfile requester = createUserProfile(1051);
        UserProfile peer = createUserProfile(1052);
        UserProfile mediator = createUserProfile(1053);
        MuSigMediationRequest request = createMediationRequest(
                "trade-51",
                requester,
                peer,
                mediator,
                List.of());

        assertThat(request.getReceiverPublicKey().getEncoded())
                .isEqualTo(mediator.getPublicKey().getEncoded());
    }

    @Test
    void verifyMediationRequestAcceptsValidEmbeddedChatMessages() {
        UserProfile requester = createUserProfile(1011);
        UserProfile peer = createUserProfile(1012);
        UserProfile mediator = createUserProfile(1013);
        String tradeId = "trade-11";
        MuSigOpenTradeMessage chatMessage = createChatMessage(
                tradeId,
                MuSigOpenTradeChannel.createId(tradeId),
                requester,
                peer);
        MuSigMediationRequest request = createMediationRequest(
                tradeId,
                requester,
                peer,
                mediator,
                List.of(chatMessage));

        Optional<UserProfile> verifiedRequester = MuSigMediatorService.verifyMediationRequest(
                request,
                bannedUserService
        );

        assertThat(verifiedRequester).containsSame(requester);
    }

    @Test
    void verifyMediationRequestRejectsEmbeddedChatMessageWithWrongTradeId() {
        UserProfile requester = createUserProfile(1021);
        UserProfile peer = createUserProfile(1022);
        UserProfile mediator = createUserProfile(1023);
        String tradeId = "trade-21";
        MuSigOpenTradeMessage chatMessage = createChatMessage(
                "trade-22",
                MuSigOpenTradeChannel.createId(tradeId),
                requester,
                peer);
        MuSigMediationRequest request = createMediationRequest(
                tradeId,
                requester,
                peer,
                mediator,
                List.of(chatMessage));

        Optional<UserProfile> verifiedRequester = MuSigMediatorService.verifyMediationRequest(
                request,
                bannedUserService
        );

        assertThat(verifiedRequester).isEmpty();
    }

    @Test
    void verifyMediationRequestRejectsEmbeddedChatMessageWithWrongChannelId() {
        UserProfile requester = createUserProfile(1031);
        UserProfile peer = createUserProfile(1032);
        UserProfile mediator = createUserProfile(1033);
        String tradeId = "trade-31";
        MuSigOpenTradeMessage chatMessage = createChatMessage(
                tradeId,
                MuSigOpenTradeChannel.createId("trade-32"),
                requester,
                peer);
        MuSigMediationRequest request = createMediationRequest(
                tradeId,
                requester,
                peer,
                mediator,
                List.of(chatMessage));

        Optional<UserProfile> verifiedRequester = MuSigMediatorService.verifyMediationRequest(
                request,
                bannedUserService
        );

        assertThat(verifiedRequester).isEmpty();
    }

    @Test
    void verifyMediationRequestRejectsEmbeddedChatMessageWithUnexpectedSender() {
        UserProfile requester = createUserProfile(1041);
        UserProfile peer = createUserProfile(1042);
        UserProfile mediator = createUserProfile(1043);
        UserProfile stranger = createUserProfile(1044);
        String tradeId = "trade-41";
        MuSigOpenTradeMessage chatMessage = createChatMessage(
                tradeId,
                MuSigOpenTradeChannel.createId(tradeId),
                stranger,
                peer);
        MuSigMediationRequest request = createMediationRequest(
                tradeId,
                requester,
                peer,
                mediator,
                List.of(chatMessage));

        Optional<UserProfile> verifiedRequester = MuSigMediatorService.verifyMediationRequest(
                request,
                bannedUserService
        );

        assertThat(verifiedRequester).isEmpty();
    }

    @Test
    void verifyDisputeCasePaymentDetailsResponse_returnsCase_whenKnownSenderIsNotBanned() {
        UserProfile requester = createUserProfile(1001);
        UserProfile peer = createUserProfile(1002);
        MuSigMediationRequest request = createMediationRequest("trade-12", requester, peer);
        MuSigMediationCase mediationCase = new MuSigMediationCase(request);
        MuSigDisputeCasePaymentDetailsResponse response = new MuSigDisputeCasePaymentDetailsResponse(
                "trade-12",
                requester.getNetworkId(),
                createNationalBankPayload("taker-account-12", "DE121"),
                createNationalBankPayload("maker-account-12", "DE122")
        );

        Optional<MuSigMediationCase> verifiedCase = MuSigMediatorService.verifyDisputeCasePaymentDetailsResponse(
                response,
                tradeId -> tradeId.equals(mediationCase.getMuSigMediationRequest().getTradeId()) ? Optional.of(mediationCase) : Optional.empty(),
                bannedUserService
        );

        assertThat(verifiedCase).containsSame(mediationCase);
    }

    @Test
    void verifyDisputeCasePaymentDetailsResponse_returnsEmpty_whenSenderNetworkIdIsUnknown() {
        UserProfile requester = createUserProfile(1001);
        UserProfile peer = createUserProfile(1002);
        UserProfile stranger = createUserProfile(1003);
        MuSigMediationRequest request = createMediationRequest("trade-13", requester, peer);
        MuSigMediationCase mediationCase = new MuSigMediationCase(request);
        MuSigDisputeCasePaymentDetailsResponse response = new MuSigDisputeCasePaymentDetailsResponse(
                "trade-13",
                stranger.getNetworkId(),
                createNationalBankPayload("taker-account-13", "DE131"),
                createNationalBankPayload("maker-account-13", "DE132")
        );

        Optional<MuSigMediationCase> verifiedCase = MuSigMediatorService.verifyDisputeCasePaymentDetailsResponse(
                response,
                tradeId -> tradeId.equals(mediationCase.getMuSigMediationRequest().getTradeId()) ? Optional.of(mediationCase) : Optional.empty(),
                bannedUserService
        );

        assertThat(verifiedCase).isEmpty();
    }

    @Test
    void verifyDisputeCaseDataMessage_returnsCase_whenPeerIsNotBanned() {
        UserProfile requester = createUserProfile(1001);
        UserProfile peer = createUserProfile(1002);
        MuSigMediationRequest request = createMediationRequest("trade-14", requester, peer);
        MuSigMediationCase mediationCase = new MuSigMediationCase(request);
        MuSigDisputeCaseDataMessage message = new MuSigDisputeCaseDataMessage(
                "trade-14",
                peer.getNetworkId(),
                new byte[20],
                List.of()
        );

        Optional<MuSigMediationCase> verifiedCase = MuSigMediatorService.verifyDisputeCaseDataMessage(
                message,
                tradeId -> tradeId.equals(mediationCase.getMuSigMediationRequest().getTradeId()) ? Optional.of(mediationCase) : Optional.empty(),
                bannedUserService
        );

        assertThat(verifiedCase).containsSame(mediationCase);
    }

    @Test
    void verifyDisputeCaseDataMessage_returnsEmpty_whenPeerIsBanned() {
        UserProfile requester = createUserProfile(1001);
        UserProfile peer = createUserProfile(1002);
        when(bannedUserService.isUserProfileBanned(peer.getNetworkId())).thenReturn(true);
        MuSigMediationRequest request = createMediationRequest("trade-15", requester, peer);
        MuSigMediationCase mediationCase = new MuSigMediationCase(request);
        MuSigDisputeCaseDataMessage message = new MuSigDisputeCaseDataMessage(
                "trade-15",
                peer.getNetworkId(),
                new byte[20],
                List.of()
        );

        Optional<MuSigMediationCase> verifiedCase = MuSigMediatorService.verifyDisputeCaseDataMessage(
                message,
                tradeId -> tradeId.equals(mediationCase.getMuSigMediationRequest().getTradeId()) ? Optional.of(mediationCase) : Optional.empty(),
                bannedUserService
        );

        assertThat(verifiedCase).isEmpty();
    }

    // bisq-musig ADR-0004: a stored case of an older protocol version (contract without the snapshot reference)
    // is skipped on its own, and the other cases of the store load.
    @Test
    void storeSkipsAnUnreadableCaseAndLoadsTheOthers() throws Exception {
        MuSigMediationCase readable = new MuSigMediationCase(
                createMediationRequest("trade-91", createUserProfile(1091), createUserProfile(1092)));
        MuSigMediationCase older = new MuSigMediationCase(
                createMediationRequest("trade-92", createUserProfile(1093), createUserProfile(1094)));
        bisq.support.protobuf.MuSigMediationCase olderProto = older.toProto(false);
        bisq.contract.protobuf.Contract contractProto = olderProto.getMuSigMediationRequest().getContract();
        bisq.contract.protobuf.TwoPartyContract twoPartyContract = contractProto.getTwoPartyContract();
        bisq.contract.protobuf.Contract withoutSnapshotReference = contractProto.toBuilder()
                .setTwoPartyContract(twoPartyContract.toBuilder()
                        .setMuSigContract(twoPartyContract.getMuSigContract().toBuilder()
                                .clearBurningmanSnapshotHeight()
                                .clearBurningmanSnapshotHash()))
                .build();
        bisq.support.protobuf.MuSigMediatorStore proto = bisq.support.protobuf.MuSigMediatorStore.newBuilder()
                .addMuSigMediationCases(readable.toProto(false))
                .addMuSigMediationCases(olderProto.toBuilder()
                        .setMuSigMediationRequest(olderProto.getMuSigMediationRequest().toBuilder()
                                .setContract(withoutSnapshotReference)))
                .build();

        MuSigMediatorStore store = MuSigMediatorStore.fromProto(proto);

        assertThat(store.getMuSigMediationCases())
                .extracting(mediationCase -> mediationCase.getMuSigMediationRequest().getTradeId())
                .containsExactly("trade-91");
    }

    private MuSigMediationRequest createMediationRequest(String tradeId,
                                                         UserProfile requester,
                                                         UserProfile peer) {
        return createMediationRequest(tradeId, requester, peer, createUserProfile(19000), List.of());
    }

    private MuSigMediationRequest createMediationRequest(String tradeId,
                                                         UserProfile requester,
                                                         UserProfile peer,
                                                         UserProfile mediator,
                                                         List<MuSigOpenTradeMessage> chatMessages) {
        return new MuSigMediationRequest(
                tradeId,
                createContract(requester, peer, mediator, "offer-" + tradeId,
                        createNationalBankPayload("taker-" + tradeId, "DE" + tradeId.substring(tradeId.length() - 2) + "1"),
                        createNationalBankPayload("maker-" + tradeId, "DE" + tradeId.substring(tradeId.length() - 2) + "2")),
                requester,
                peer,
                chatMessages,
                mediator.getNetworkId()
        );
    }

    private MuSigOpenTradeMessage createChatMessage(String tradeId,
                                                    String channelId,
                                                    UserProfile sender,
                                                    UserProfile receiver) {
        return new MuSigOpenTradeMessage(
                tradeId,
                "message-" + tradeId + "-" + sender.getId().substring(0, 6),
                channelId,
                sender,
                receiver.getId(),
                receiver.getNetworkId(),
                "message",
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                Set.of());
    }

    private MuSigContract createContract(UserProfile maker,
                                         UserProfile taker,
                                         UserProfile mediator,
                                         String offerId,
                                         AccountPayload<?> takerPayloadForHash,
                                         AccountPayload<?> makerPayloadForHash) {
        return createContractWithMediator(maker, taker, Optional.of(mediator), offerId, takerPayloadForHash, List.of(makerPayloadForHash));
    }

    private MuSigContract createContractWithMediator(UserProfile maker,
                                                     UserProfile taker,
                                                     Optional<UserProfile> mediator,
                                                     String offerId,
                                                     AccountPayload<?> takerPayloadForHash,
                                                     List<AccountPayload<?>> makerPayloadsForOfferOptions) {
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        List<AccountOption> accountOptions = makerPayloadsForOfferOptions.stream()
                .map(payload -> new AccountOption(
                        paymentMethod,
                        "0123456789abcdef0123456789abcdef01234567",
                        Optional.empty(),
                        List.of(),
                        Optional.empty(),
                        List.of(),
                        OfferOptionUtil.createSaltedAccountPayloadHash(payload, offerId)
                ))
                .toList();
        MuSigOffer offer = new MuSigOffer(
                offerId,
                maker.getNetworkId(),
                Direction.BUY,
                market,
                new BaseSideFixedAmountSpec(100_000L),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                withCollateral(accountOptions),
                "1.0.0"
        );
        PaymentMethodSpec<?> quoteSidePaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, "EUR");
        byte[] takerSaltedAccountPayloadHash = OfferOptionUtil.createSaltedAccountPayloadHash(takerPayloadForHash, offerId);
        return new MuSigContract(
                System.currentTimeMillis(),
                offer,
                taker.getNetworkId(),
                100_000L,
                3_500_000L,
                quoteSidePaymentMethodSpec,
                takerSaltedAccountPayloadHash,
                mediator,
                Optional.empty(),
                createPriceSpec(),
                0,
                1,
                new byte[32]);
    }

    private PriceSpec createPriceSpec() {
        return new MarketPriceSpec();
    }

    private UserProfile createUserProfile(int port) {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        PubKey pubKey = new PubKey(keyPair.getPublic(), "key-" + port);
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(
                Map.of(TransportType.CLEAR, LocalHostAddressTypeFacade.toLocalHostAddress(port))
        );
        NetworkId networkId = new NetworkId(addresses, pubKey);
        ProofOfWork proofOfWork = new ProofOfWork(pubKey.getHash(), 0, null, 1.0, new byte[72], 0);
        UserProfile userProfile = new UserProfile(1, "nick-" + port, proofOfWork, 0, networkId, "", "", "1.0.0");
        return userProfile;
    }

    private AccountPayload<?> createNationalBankPayload(String id, String accountNr) {
        return new NationalBankAccountPayload(
                id,
                "DE",
                "EUR",
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                accountNr,
                Optional.empty(),
                Optional.empty()
        );
    }

    private static java.util.List<bisq.offer.options.OfferOption> withCollateral(java.util.List<? extends bisq.offer.options.OfferOption> options) {
        java.util.List<bisq.offer.options.OfferOption> result = new java.util.ArrayList<>(options.size() + 1);
        result.add(new bisq.offer.options.CollateralOption(0.25, 0.25));
        result.addAll(options);
        return result;
    }

}
