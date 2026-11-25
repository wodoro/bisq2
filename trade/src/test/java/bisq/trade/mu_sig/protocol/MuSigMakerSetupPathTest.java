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

package bisq.trade.mu_sig.protocol;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.SecurityService;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.NonceSharesMessage;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.PubKeySharesResponse;
import bisq.trade.protobuf.Role;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * TC-19: the maker path from the take offer request (message A) through InitTrade and GetNonceShares to message B.
 * The keys and nonces are valid secp256k1 points, each the point of the scalar k in its comment (k*G), and distinct
 * for every field and for each party, so a mix-up of own and peer material or of two fields fails the test. They are
 * encodings only and not one signing session: bisq2 checks the encodings (SR-24), the cryptographic checks are
 * musigd's. Any secp256k1 library recomputes them; 3*G is pubkey 0 of the BIP-327 key aggregation vectors.
 */
class MuSigMakerSetupPathTest {
    // Compressed key shares: the taker's of message A (k = 3, 5) and the maker's of InitTrade (k = 7, 11)
    private static final String TAKERS_BUYER_OUTPUT_KEY_SHARE =
            "02F9308A019258C31049344F85F89D5229B531C845836F99B08601F113BCE036F9";
    private static final String TAKERS_SELLER_OUTPUT_KEY_SHARE =
            "022F8BDE4D1A07209355B4A7250A5C5128E88B84BDDC619AB7CBA8D569B240EFE4";
    private static final String MAKERS_BUYER_OUTPUT_KEY_SHARE =
            "025CBDF0646E5DB4EAA398F365F2EA7A0E3D419B7E0330E39CE92BDDEDCAC4F9BC";
    private static final String MAKERS_SELLER_OUTPUT_KEY_SHARE =
            "03774AE7F858A9411E5EF4246B70C65AAC5649980BE5C17891BBEC17895DA008CB";
    // x-only multisig script keys, one per party (k = 13 for the taker, 17 for the maker)
    private static final String TAKERS_MULTISIG_SCRIPT_KEY =
            "f28773c2d975288bc7d1d205c3748651b075fbc6610e58cddeeddf8f19405aa8";
    private static final String MAKERS_MULTISIG_SCRIPT_KEY =
            "defdea4cdb677750a420fee807eacf21eb9898ae79b9768766e4faa04a2d4a34";
    // Public nonces of the maker, two compressed points each (k = 101 and 102, 103 and 104, and so on)
    private static final String SWAP_TX_INPUT_NONCE =
            "02311091DD9860E8E20EE13473C1155F5F69635E394704EAA74009452246CFA9B3" +
                    "023049F7FFC71D744BD9BED6F42DC6A28974E3A1B9D30671F800E5D46389103C7E";
    private static final String BUYERS_WARNING_TX_BUYER_INPUT_NONCE =
            "0234C1FD04D301BE89B31C0442D3E6AC24883928B45A9340781867D4232EC2DBDF" +
                    "021880C9AD32FBB07E1FB52A688D9D6FE6DB0DF90ECD4C9483203F636EE00926DC";
    private static final String BUYERS_WARNING_TX_SELLER_INPUT_NONCE =
            "03F219EA5D6B54701C1C14DE5B557EB42A8D13F3ABBCD08AFFCC2A5E6B049B8D63" +
                    "031FC757D383E4250772310DB34C1E79F3888043B17BCBE91490C7F04F8ACCB725";
    private static final String SELLERS_WARNING_TX_BUYER_INPUT_NONCE =
            "03D7B8740F74A8FBAAB1F683DB8F45DE26543A5490BCA627087236912469A0B448" +
                    "037E660BEDA020E9CC20391CEF85374576853B0F22B8925D5D81C5845BB834C21E";
    private static final String SELLERS_WARNING_TX_SELLER_INPUT_NONCE =
            "0332D31C222F8F6F0EF86F7C98D3A3335EAD5BCD32ABDD94289FE4D3091AA824BF" +
                    "033BB9AEC1F1EB9EC7FA735FC4FCD0AB7C7B00F024A9728087F745DDAA42583D11";
    private static final String BUYERS_REDIRECT_TX_INPUT_NONCE =
            "027461F371914AB32671045A155D9831EA8793D77CD59592C4340F86CBC18347B5" +
                    "02BC82DD73E5161DBA0884A36F2080D682FFC274BF62FCA8F9EB0AADF82A8D733C";
    private static final String SELLERS_REDIRECT_TX_INPUT_NONCE =
            "02EE079ADB1DF1860074356A25AA38206A6D716B2C3E67453D287698BAD7B2B2D6" +
                    "02B74F0C165B4A943593CC339096D66AD588D6B130B16695E5BD95EC557A93EAB5";
    private static final String BUYERS_CLAIM_TX_INPUT_NONCE =
            "0316EC93E447EC83F0467B18302EE620F7E65DE331874C9DC72BFD8616BA9DA6B5" +
                    "03FC6040FE245682CDF81EEE193A3AF355EF6CC374CE1438469306FE7F8957F489";
    private static final String SELLERS_CLAIM_TX_INPUT_NONCE =
            "02EAA5F980C245F6F038978290AFA70B6BD8855897F98B6AA485B96065D537BD99" +
                    "02A7C0EA7395D8785253DE84833CCFFDB31DC81F9C32BB84A53EC1775D0FADAE00";
    private static final int BLOCK_HEIGHT = 840_000;
    // The taker's ranges of message A around a regtest estimate at the floor (fee-rate-agreement.md rule 1)
    static final Range TAKERS_DEPOSIT_TX_FEE_RATE_RANGE = new Range(250, 450);
    static final Range TAKERS_PREPARED_TX_FEE_RATE_RANGE = new Range(250, 375);
    static final long MAKERS_DEPOSIT_TX_FEE_RATE = 300;
    static final long MAKERS_PREPARED_TX_FEE_RATE = 250;

    private ServiceProvider serviceProvider;
    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private NetworkService networkService;
    private ContractService contractService;
    private KeyPair takerKeyPair;
    private NetworkId takerNetworkId;

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        networkService = mock(NetworkService.class);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        contractService = new ContractService(mock(SecurityService.class));

        UserService userService = mock(UserService.class);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile(any())).thenReturn(Optional.of(mock(UserProfile.class)));
        when(userService.getUserProfileService()).thenReturn(userProfileService);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.findUserIdentity(any())).thenReturn(Optional.of(mock(UserIdentity.class)));
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);

        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());

        serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(serviceProvider.getContractService()).thenReturn(contractService);

        takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        takerNetworkId = createNetworkId(takerKeyPair, 9998, "taker-key");
    }

    @Test
    void givenTakeOfferRequest_whenTheMakerCreatesItsKeysAndNonces_thenItSendsThemToTheTakerInMessageB()
            throws Exception {
        MuSigTrade trade = createSellerAsMakerTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        List<String> callsUnderTheMonitor = new CopyOnWriteArrayList<>();
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "initTrade", callsUnderTheMonitor);
            return makersPubKeySharesResponse();
        });
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "getNonceShares", callsUnderTheMonitor);
            return nonceSharesOfADaemonWhichRequiresTheBound(invocation.getArgument(0));
        });
        SetupTradeMessage_A request = createTakeOfferRequest(trade);

        protocol.handle(request);

        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(callsUnderTheMonitor).isEmpty();

        ArgumentCaptor<PubKeySharesRequest> initTradeRequest = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub).initTrade(initTradeRequest.capture());
        assertThat(initTradeRequest.getValue().getTradeId()).isEqualTo(trade.getId());
        assertThat(initTradeRequest.getValue().getMyRole()).isEqualTo(Role.SELLER_AS_MAKER);

        // musigd gets the taker's keys from message A
        ArgumentCaptor<NonceSharesRequest> nonceSharesRequest = ArgumentCaptor.forClass(NonceSharesRequest.class);
        verify(blockingStub).getNonceShares(nonceSharesRequest.capture());
        assertThat(nonceSharesRequest.getValue().getTradeId()).isEqualTo(trade.getId());
        assertThat(nonceSharesRequest.getValue().getBuyerOutputPeersPubKeyShare())
                .isEqualTo(bytes(TAKERS_BUYER_OUTPUT_KEY_SHARE));
        assertThat(nonceSharesRequest.getValue().getSellerOutputPeersPubKeyShare())
                .isEqualTo(bytes(TAKERS_SELLER_OUTPUT_KEY_SHARE));
        assertThat(nonceSharesRequest.getValue().getPeersMultisigScriptKey())
                .isEqualTo(bytes(TAKERS_MULTISIG_SCRIPT_KEY));
        assertThat(nonceSharesRequest.getValue().getTradeAmount()).isEqualTo(100_000);
        assertThat(nonceSharesRequest.getValue().getDepositTxFeeRate()).isEqualTo(MAKERS_DEPOSIT_TX_FEE_RATE);
        assertThat(nonceSharesRequest.getValue().getPreparedTxFeeRate()).isEqualTo(MAKERS_PREPARED_TX_FEE_RATE);
        // ADR-0003 D4 (e): the candidate count of the trade's snapshot sizes the maker's Redirect reserve
        assertThat(nonceSharesRequest.getValue().getRedirectReceiverBound())
                .isEqualTo(Math.min(MuSigTestTrades.SNAPSHOT.getReceivers().size(),
                        DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS));

        // The taker gets the maker's keys and nonces from the daemon in message B
        ArgumentCaptor<SetupTradeMessage_B> messageB = ArgumentCaptor.forClass(SetupTradeMessage_B.class);
        verify(networkService).confidentialSend(messageB.capture(), any(), any());
        assertThat(messageB.getValue().getTradeId()).isEqualTo(trade.getId());
        assertThat(messageB.getValue().getReceiver()).isEqualTo(takerNetworkId);
        PubKeyShares makersPubKeyShares = messageB.getValue().getPubKeyShares();
        assertThat(makersPubKeyShares.getBuyerOutputPubKeyShare()).isEqualTo(hex(MAKERS_BUYER_OUTPUT_KEY_SHARE));
        assertThat(makersPubKeyShares.getSellerOutputPubKeyShare()).isEqualTo(hex(MAKERS_SELLER_OUTPUT_KEY_SHARE));
        assertThat(makersPubKeyShares.getMultisigScriptKey()).isEqualTo(hex(MAKERS_MULTISIG_SCRIPT_KEY));
        NonceShares makersNonceShares = messageB.getValue().getNonceShares();
        assertThat(makersNonceShares.getSwapTxInputNonceShare()).isEqualTo(hex(SWAP_TX_INPUT_NONCE));
        assertThat(makersNonceShares.getBuyersWarningTxBuyerInputNonceShare())
                .isEqualTo(hex(BUYERS_WARNING_TX_BUYER_INPUT_NONCE));
        assertThat(makersNonceShares.getBuyersWarningTxSellerInputNonceShare())
                .isEqualTo(hex(BUYERS_WARNING_TX_SELLER_INPUT_NONCE));
        assertThat(makersNonceShares.getSellersWarningTxBuyerInputNonceShare())
                .isEqualTo(hex(SELLERS_WARNING_TX_BUYER_INPUT_NONCE));
        assertThat(makersNonceShares.getSellersWarningTxSellerInputNonceShare())
                .isEqualTo(hex(SELLERS_WARNING_TX_SELLER_INPUT_NONCE));
        assertThat(makersNonceShares.getBuyersRedirectTxInputNonceShare())
                .isEqualTo(hex(BUYERS_REDIRECT_TX_INPUT_NONCE));
        assertThat(makersNonceShares.getSellersRedirectTxInputNonceShare())
                .isEqualTo(hex(SELLERS_REDIRECT_TX_INPUT_NONCE));
        assertThat(makersNonceShares.getBuyersClaimTxInputNonceShare()).isEqualTo(hex(BUYERS_CLAIM_TX_INPUT_NONCE));
        assertThat(makersNonceShares.getSellersClaimTxInputNonceShare()).isEqualTo(hex(SELLERS_CLAIM_TX_INPUT_NONCE));
        assertThat(makersNonceShares.getClaimTxPayoutAddress()).isEqualTo(MuSigTestKeys.ADDRESS);

        // The maker stored what the next steps need
        assertThat(trade.getPeer().getPeersPubKeyShares()).isPresent();
        assertThat(trade.getMyself().getMyNonceSharesMessage()).isPresent();
        assertThat(trade.getMyself().getMyPubKeySharesResponse().orElseThrow().getCurrentBlockHeight())
                .isEqualTo(BLOCK_HEIGHT);
        assertThat(trade.getMaker().getContractSignatureData().get()).isNotNull();
        assertThat(trade.getTaker().getContractSignatureData().get()).isNotNull();
    }

    // A retryable failure of the second call keeps the step (ADR-0009 R3): no message B leaves, the state stays and the
    // problem names the step, so the retry runs the whole step, InitTrade included, which musigd answers from its store
    @Test
    void givenGetNonceSharesFails_whenTheMakerHandlesMessageA_thenNoMessageBIsSentAndTheStepIsKept() throws Exception {
        MuSigTrade trade = createSellerAsMakerTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersPubKeySharesResponse());
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenThrow(MusigdTestFailures.retryable());

        protocol.handle(createTakeOfferRequest(trade));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        verify(blockingStub).initTrade(any(PubKeySharesRequest.class));
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getStep()).isEqualTo(SetupTradeMessage_A.class.getSimpleName());
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        });
        assertThat(trade.getMyself().getMyNonceSharesMessage()).isEmpty();
    }

    // ADR-0009 R3: musigd answers a repeated call from its store only for an identical request. The rerun of the kept
    // step sends both requests unchanged and then message B once
    @Test
    void givenGetNonceSharesFailsOnce_whenTheKeptStepRunsAgain_thenTheRequestsAreIdenticalAndOneMessageBIsSent()
            throws Exception {
        MuSigTrade trade = createSellerAsMakerTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersPubKeySharesResponse());
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(nonceSharesMessage());

        protocol.handle(createTakeOfferRequest(trade));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.findDaemonProblem()).isEmpty();
        ArgumentCaptor<PubKeySharesRequest> initTradeRequests = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub, times(2)).initTrade(initTradeRequests.capture());
        assertThat(initTradeRequests.getAllValues().get(1)).isEqualTo(initTradeRequests.getAllValues().get(0));
        ArgumentCaptor<NonceSharesRequest> nonceSharesRequests = ArgumentCaptor.forClass(NonceSharesRequest.class);
        verify(blockingStub, times(2)).getNonceShares(nonceSharesRequests.capture());
        assertThat(nonceSharesRequests.getAllValues().get(1)).isEqualTo(nonceSharesRequests.getAllValues().get(0));
        // The redirect receiver bound is write-once per trade in musigd (CONFLICTING_REPLAY); the identity above holds
        // it, and this names it: the retry sends the bound of the trade's snapshot again
        assertThat(nonceSharesRequests.getAllValues()).extracting(NonceSharesRequest::getRedirectReceiverBound)
                .containsOnly(DelayedPayoutTxReceiverService.redirectReceiverBound(
                        trade.getBurningmanSnapshot().orElseThrow().getReceivers()))
                .allMatch(bound -> bound > 0);
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    // BI-24: a request admitted just before the wallet stopped reporting its sync. The step calls neither InitTrade
    // nor GetNonceShares, which selects the inputs of the half deposit, and runs once after the sync
    @Test
    void givenWalletNotSynced_whenTheMakerHandlesMessageA_thenNoDaemonCallRunsUntilTheSync() throws Exception {
        MuSigTrade trade = createSellerAsMakerTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        doThrow(new MuSigWalletNotSyncedException("wallet syncs")).doNothing()
                .when(tradeService).verifyWalletSyncedForSetup(trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersPubKeySharesResponse());
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenReturn(nonceSharesMessage());
        SetupTradeMessage_A request = createTakeOfferRequest(trade);

        protocol.handle(request);

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        assertThat(trade.getEventQueue()).containsExactly(request);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        verifyNoInteractions(blockingStub);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        verify(blockingStub, times(1)).initTrade(any(PubKeySharesRequest.class));
        verify(blockingStub, times(1)).getNonceShares(any(NonceSharesRequest.class));
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    // A message A which was kept before an update of the app to another version. Message B would carry a version whose
    // rules this build does not run, and the taker would reserve coins for a trade which cannot go on
    @Test
    void aMakerOfAnotherPinnedVersionEndsTheTradeAtMessageABeforeADaemonCall() throws Exception {
        MuSigTrade trade = createSellerAsMakerTrade("1.9.0");
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(createTakeOfferRequest(trade));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        verifyNoInteractions(blockingStub);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    private SetupTradeMessage_A createTakeOfferRequest(MuSigTrade trade) throws Exception {
        ContractSignatureData takersSignature = contractService.signContract(trade.getContract(), takerKeyPair);
        PubKeyShares takersPubKeyShares = PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(bytes(TAKERS_BUYER_OUTPUT_KEY_SHARE))
                .setSellerOutputPubKeyShare(bytes(TAKERS_SELLER_OUTPUT_KEY_SHARE))
                .setMultisigScriptKey(bytes(TAKERS_MULTISIG_SCRIPT_KEY))
                .build());
        return new SetupTradeMessage_A("message-a",
                trade.getId(),
                trade.getProtocolVersion(),
                takerNetworkId,
                trade.getMyself().getNetworkId(),
                trade.getContract(),
                takersSignature,
                takersPubKeyShares,
                Optional.of(TAKERS_DEPOSIT_TX_FEE_RATE_RANGE),
                Optional.of(TAKERS_PREPARED_TX_FEE_RATE_RANGE));
    }

    // The maker's daemon accepted one rate of each of the taker's ranges (fee-rate-agreement.md rule 4)
    static PubKeySharesResponse makersPubKeySharesResponse() {
        return PubKeySharesResponse.newBuilder()
                .setBuyerOutputPubKeyShare(bytes(MAKERS_BUYER_OUTPUT_KEY_SHARE))
                .setSellerOutputPubKeyShare(bytes(MAKERS_SELLER_OUTPUT_KEY_SHARE))
                .setMultisigScriptKey(bytes(MAKERS_MULTISIG_SCRIPT_KEY))
                .setCurrentBlockHeight(BLOCK_HEIGHT)
                .setDepositTxFeeRate(MAKERS_DEPOSIT_TX_FEE_RATE)
                .setPreparedTxFeeRate(MAKERS_PREPARED_TX_FEE_RATE)
                .build();
    }

    // The maker's nonce shares of the fixture, also used as the peer's by MuSigSetupWalletSyncTest
    // As musigd 13ed411: GetNonceShares refuses a redirectReceiverBound outside 1..229, the unset 0 included, with
    // INVALID_REQUEST before any change (ADR-0003 D4 (e))
    static NonceSharesMessage nonceSharesOfADaemonWhichRequiresTheBound(NonceSharesRequest request) {
        int bound = request.getRedirectReceiverBound();
        if (bound < 1 || bound > DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS) {
            throw MusigdTestFailures.failure(Status.Code.INVALID_ARGUMENT, Reason.REASON_INVALID_REQUEST,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        }
        return nonceSharesMessage();
    }

    static NonceSharesMessage nonceSharesMessage() {
        return NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setClaimTxPayoutAddress(MuSigTestKeys.ADDRESS)
                .setHalfDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .setRedirectionAmountMsat(25_000_000)
                .setSwapTxInputNonceShare(bytes(SWAP_TX_INPUT_NONCE))
                .setBuyersWarningTxBuyerInputNonceShare(bytes(BUYERS_WARNING_TX_BUYER_INPUT_NONCE))
                .setBuyersWarningTxSellerInputNonceShare(bytes(BUYERS_WARNING_TX_SELLER_INPUT_NONCE))
                .setSellersWarningTxBuyerInputNonceShare(bytes(SELLERS_WARNING_TX_BUYER_INPUT_NONCE))
                .setSellersWarningTxSellerInputNonceShare(bytes(SELLERS_WARNING_TX_SELLER_INPUT_NONCE))
                .setBuyersRedirectTxInputNonceShare(bytes(BUYERS_REDIRECT_TX_INPUT_NONCE))
                .setSellersRedirectTxInputNonceShare(bytes(SELLERS_REDIRECT_TX_INPUT_NONCE))
                .setBuyersClaimTxInputNonceShare(bytes(BUYERS_CLAIM_TX_INPUT_NONCE))
                .setSellersClaimTxInputNonceShare(bytes(SELLERS_CLAIM_TX_INPUT_NONCE))
                .build();
    }

    private MuSigTrade createSellerAsMakerTrade() {
        return createSellerAsMakerTrade(MuSigProtocol.VERSION);
    }

    private MuSigTrade createSellerAsMakerTrade(String version) {
        KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId makerNetworkId = createNetworkId(makerKeyPair, 9997, "maker-key");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        MuSigOffer offer = new MuSigOffer("maker-setup-path-offer",
                makerNetworkId,
                Direction.SELL,
                market,
                new BaseSideFixedAmountSpec(100_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)),
                version);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode());
        MuSigContract contract = new MuSigContract(System.currentTimeMillis(),
                offer,
                takerNetworkId,
                100_000,
                3_500_000,
                paymentMethodSpec,
                new byte[20],
                Optional.empty(),
                Optional.empty(),
                priceSpec,
                0,
                MuSigTestTrades.SNAPSHOT.getHeight(),
                MuSigTestTrades.SNAPSHOT.getHash());
        Identity makerIdentity = new Identity("maker-identity",
                makerNetworkId,
                new KeyBundle("maker-key-bundle",
                        makerKeyPair,
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        MuSigTrade trade = new MuSigTrade(contract,
                false,
                false,
                makerIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
        trade.setProtocolVersion(version);
        // Every trade fixes its burningman snapshot when the maker creates it (MuSigTradeService)
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        return trade;
    }

    private static void recordIfUnderMonitor(Object monitor, String call, List<String> callsUnderTheMonitor) {
        if (Thread.holdsLock(monitor)) {
            callsUnderTheMonitor.add(call);
        }
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private static ByteString bytes(String value) {
        return ByteString.copyFrom(hex(value));
    }
}
