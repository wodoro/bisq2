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

package bisq.trade.mu_sig.mediation;

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.chat.ChatMessageType;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.common.network.clear_net_address_types.LocalHostAddressTypeFacade;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.dispute.mu_sig.MuSigDisputeCaseDataMessage;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.user.UserService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigTraderMediationServiceTest {
    private static final String TRADE_ID = "trade-id";
    private static final String OFFER_ID = "offer-id";

    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();

    private NetworkService networkService;
    private MuSigOpenTradeChannelService channelService;
    private MuSigTraderMediationService service;
    private MuSigTraderArbitrationService arbitrationService;
    private UserProfile maker;
    private UserProfile taker;
    private UserProfile mediator;
    private UserProfile arbitrator;
    private Identity makerIdentity;
    // The signed lines of the two traders, the first is the maker's own line. Since SR-32 the lines carry the
    // signature of their sender, and the agent imports only signed lines of a trader.
    private List<MuSigOpenTradeMessage> linesOfTheTrade;

    @BeforeEach
    void setUp() {
        maker = createUserProfile(30_001, makerKeyPair);
        taker = createUserProfile(30_002, takerKeyPair);
        mediator = createUserProfile(30_003, mediatorKeyPair);
        arbitrator = createUserProfile(30_004, KeyGeneration.generateDefaultEcKeyPair());
        makerIdentity = createIdentity(maker.getNetworkId());

        networkService = mock(NetworkService.class);
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile(maker.getId())).thenReturn(Optional.of(maker));
        when(userProfileService.findUserProfile(taker.getId())).thenReturn(Optional.of(taker));
        UserService userService = mock(UserService.class);
        when(userService.getUserProfileService()).thenReturn(userProfileService);
        ChatService chatService = mock(ChatService.class);
        channelService = mock(MuSigOpenTradeChannelService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);

        service = new MuSigTraderMediationService(networkService, chatService, userService, mock(BondedRolesService.class));
        arbitrationService = new MuSigTraderArbitrationService(networkService, chatService, userService,
                mock(BondedRolesService.class));
    }

    @Test
    void requestCarriesOnlyMessagesOfTheTrade() {
        MuSigOpenTradeChannel channel = channelWithLinesOfTheTradeAndOtherMessages();

        service.requestMediation(TRADE_ID,
                makerIdentity,
                new MuSigTradeParty(taker.getNetworkId()),
                mediator,
                createContract(),
                Optional.empty(),
                channel);

        ArgumentCaptor<MuSigMediationRequest> request = ArgumentCaptor.forClass(MuSigMediationRequest.class);
        verify(networkService).confidentialSend(request.capture(), eq(mediator.getNetworkId()), any());
        assertEquals(Set.copyOf(linesOfTheTrade), Set.copyOf(request.getValue().getChatMessages()));
    }

    // SR-32: the peer's copy of the chat for the mediator carries the same lines as a request
    @Test
    void caseDataCarriesOnlyTheSignedLinesOfTheTraders() {
        MuSigOpenTradeChannel channel = channelWithLinesOfTheTradeAndOtherMessages();
        when(channelService.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.of(channel));

        service.sendDisputeCaseDataMessage(TRADE_ID, makerIdentity, mediator, createContract());

        ArgumentCaptor<MuSigDisputeCaseDataMessage> message = ArgumentCaptor.forClass(MuSigDisputeCaseDataMessage.class);
        verify(networkService).confidentialSend(message.capture(), eq(mediator.getNetworkId()), any());
        assertEquals(Set.copyOf(linesOfTheTrade), Set.copyOf(message.getValue().getChatMessages()));
    }

    // The channel holds the lines of the mediator after a mediation. The arbitrator refuses a request with a line of
    // another sender, so before this fix every arbitration request after a mediation was refused.
    @Test
    void arbitrationRequestCarriesOnlyTheSignedLinesOfTheTraders() throws Exception {
        MuSigOpenTradeChannel channel = channelWithLinesOfTheTradeAndOtherMessages();
        MuSigContract contract = createContract();
        MuSigMediationResult mediationResult = new MuSigMediationResult(ContractService.getContractHash(contract),
                MediationResultReason.OTHER, MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());

        arbitrationService.requestArbitration(TRADE_ID,
                makerIdentity,
                new MuSigTradeParty(taker.getNetworkId()),
                arbitrator,
                contract,
                mediationResult,
                MuSigMediationResultService.signMediationResult(mediationResult, mediatorKeyPair),
                Optional.empty(),
                channel);

        ArgumentCaptor<MuSigArbitrationRequest> request = ArgumentCaptor.forClass(MuSigArbitrationRequest.class);
        verify(networkService).confidentialSend(request.capture(), eq(arbitrator.getNetworkId()), any());
        assertEquals(Set.copyOf(linesOfTheTrade), Set.copyOf(request.getValue().getChatMessages()));
    }

    private MuSigOpenTradeChannel channelWithLinesOfTheTradeAndOtherMessages() {
        UserIdentity makerUserIdentity = mock(UserIdentity.class);
        when(makerUserIdentity.getId()).thenReturn(maker.getId());
        when(makerUserIdentity.getUserName()).thenReturn("maker");
        MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create(TRADE_ID,
                makerUserIdentity,
                Set.of(maker, taker),
                Optional.of(mediator),
                Optional.empty(),
                MuSigDisputeAgentType.NONE);
        String channelIdOfTrade = MuSigOpenTradeChannel.createId(TRADE_ID);
        linesOfTheTrade = List.of(signed(message(maker, taker, TRADE_ID, channelIdOfTrade), makerKeyPair),
                signed(message(taker, maker, TRADE_ID, channelIdOfTrade), takerKeyPair));
        linesOfTheTrade.forEach(channel::addChatMessage);
        // The taker chooses the IDs of its messages, and the channel holds messages of the mediator as well. The
        // mediator ignores a request with a message of another trade, channel or sender.
        channel.addChatMessage(signed(message(taker, maker, "other-trade-id", channelIdOfTrade), takerKeyPair));
        channel.addChatMessage(signed(message(taker, maker, TRADE_ID, MuSigOpenTradeChannel.createId("other-trade-id")),
                takerKeyPair));
        channel.addChatMessage(signed(message(mediator, maker, TRADE_ID, channelIdOfTrade), mediatorKeyPair));
        // A line in the taker's name without the taker's signature: unsigned, or under the signature of another key
        channel.addChatMessage(message(taker, maker, TRADE_ID, channelIdOfTrade));
        channel.addChatMessage(withSignatureOf(message(taker, maker, TRADE_ID, channelIdOfTrade),
                signed(message(maker, taker, TRADE_ID, channelIdOfTrade), makerKeyPair)));
        return channel;
    }

    private static MuSigOpenTradeMessage message(UserProfile sender,
                                                 UserProfile receiver,
                                                 String messageTradeId,
                                                 String channelId) {
        return new MuSigOpenTradeMessage(messageTradeId,
                StringUtils.createUid(),
                channelId,
                sender,
                receiver.getId(),
                receiver.getNetworkId(),
                "text",
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>());
    }

    private static MuSigOpenTradeMessage signed(MuSigOpenTradeMessage message, KeyPair keyPair) {
        try {
            return message.withSenderSignature(keyPair);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MuSigOpenTradeMessage withSignatureOf(MuSigOpenTradeMessage message, MuSigOpenTradeMessage signed) {
        return new MuSigOpenTradeMessage(message.getTradeId(), message.getId(), message.getChatChannelDomain(),
                message.getChannelId(), message.getSenderUserProfile(), message.getReceiverUserProfileId(),
                message.getReceiverNetworkId(), message.getText().orElse(null), message.getCitation(),
                message.getDate(), false, Optional.empty(), Optional.empty(), message.getChatMessageType(),
                Optional.empty(), new HashSet<>(), signed.getSenderSignature());
    }

    private MuSigContract createContract() {
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        List<OfferOption> offerOptions = List.of(
                new CollateralOption(0.25, 0.25),
                new AccountOption(
                        paymentMethod,
                        "0123456789abcdef0123456789abcdef01234567",
                        Optional.empty(),
                        List.of(),
                        Optional.empty(),
                        List.of(),
                        OfferOptionUtil.createSaltedAccountPayloadHash(createAccountPayload("maker", "DE01"), OFFER_ID)
                ));
        MuSigOffer offer = new MuSigOffer(OFFER_ID,
                maker.getNetworkId(),
                Direction.BUY,
                market,
                new BaseSideFixedAmountSpec(100_000L),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                offerOptions,
                "1.0.0");
        PaymentMethodSpec<?> quoteSidePaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, "EUR");
        return new MuSigContract(System.currentTimeMillis(),
                offer,
                taker.getNetworkId(),
                100_000L,
                3_500_000L,
                quoteSidePaymentMethodSpec,
                OfferOptionUtil.createSaltedAccountPayloadHash(createAccountPayload("taker", "DE02"), OFFER_ID),
                Optional.of(mediator),
                Optional.empty(),
                new MarketPriceSpec(),
                0,
                1,
                new byte[32]);
    }

    private static AccountPayload<?> createAccountPayload(String id, String accountNr) {
        return new NationalBankAccountPayload(id,
                "DE",
                "EUR",
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                accountNr,
                Optional.empty(),
                Optional.empty());
    }

    private static UserProfile createUserProfile(int port, KeyPair keyPair) {
        PubKey pubKey = new PubKey(keyPair.getPublic(), "key-" + port);
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(
                Map.of(TransportType.CLEAR, LocalHostAddressTypeFacade.toLocalHostAddress(port)));
        NetworkId networkId = new NetworkId(addresses, pubKey);
        ProofOfWork proofOfWork = new ProofOfWork(pubKey.getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, "nick-" + port, proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    private static Identity createIdentity(NetworkId networkId) {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        KeyBundle keyBundle = new KeyBundle("maker",
                keyPair,
                TorKeyGeneration.generateKeyPair(),
                I2PKeyGeneration.generateKeyPair());
        return new Identity("maker", networkId, keyBundle);
    }
}
