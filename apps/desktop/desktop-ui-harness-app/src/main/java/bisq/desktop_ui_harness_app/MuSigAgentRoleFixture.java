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

package bisq.desktop_ui_harness_app;

import bisq.bonded_roles.AuthorizedPubKeys;
import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.bonded_roles.oracle.AuthorizedOracleNode;
import bisq.common.application.DevMode;
import bisq.common.encoding.Hex;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.TradeId;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.security.DigestUtil;
import bisq.security.SignatureUtil;
import bisq.security.keys.KeyGeneration;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitrationPayoutResolver;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResult;
import bisq.support.arbitration.mu_sig.MuSigArbitratorService;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import lombok.extern.slf4j.Slf4j;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Makes the user of a dev mode harness a MuSig mediator and arbitrator, each with one open case, or one closed case, so
 * that a scenario can show the screens of both roles. The roles are AuthorizedBondedRole data which the first dev key
 * of AuthorizedPubKeys signs as an oracle node. The arbitration case comes from a trade which another made-up mediator
 * mediated, as the mediator of a trade cannot be its arbitrator. Only dev mode accepts that key
 * (AuthorizedPubKeys.getOracleNodePubKeys), so the fixture runs only in dev mode, and a node outside dev mode refuses
 * its data. The cases arrive as requests of two made-up traders who signed their contract, as the services of the roles
 * receive them from the network.
 */
@Slf4j
final class MuSigAgentRoleFixture {
    static final String PROPERTY = "bisq.desktopUiHarness.fixture.muSigAgentRole";
    static final String CLOSED_CASES_PROPERTY = PROPERTY + ".closedCases";
    // privatekey1 and publicKey1 of the Javadoc of AuthorizedPubKeys
    static final String DEV_PRIVATE_KEY = "30818d020100301006072a8648ce3d020106052b8104000a0476307402010104205b4479d165" +
            "652fe5410419b1d03c937956be0e1c4f46e9fbe86c66776529d81ca00706052b8104000aa144034200043dd1f2f56593e62670282" +
            "c245cb71d50b43985b308dd1c977632c3cde155427e4fad0899d7e7af110584182f7e55547d6e1469705567124a02ae2e8afa8e8091";
    static final String DEV_PUBLIC_KEY = "3056301006072a8648ce3d020106052b8104000a034200043dd1f2f56593e62670282c245cb71" +
            "d50b43985b308dd1c977632c3cde155427e4fad0899d7e7af110584182f7e55547d6e1469705567124a02ae2e8afa8e8091";
    // Nodes do not check the Bisq 1 signature of a bond; the oracle node checks it at the registration
    private static final String BOND_SIGNATURE_BASE64 = "SGFybmVzcyBib25kIHNpZ25hdHVyZQ==";
    private static final long TIMEOUT_MS = TimeUnit.SECONDS.toMillis(30);

    private MuSigAgentRoleFixture() {
    }

    static boolean areClosedCasesRequested(Function<String, String> propertyReader) {
        return Boolean.parseBoolean(propertyReader.apply(CLOSED_CASES_PROPERTY));
    }

    // DevMode is set by the application service, which does not exist yet when the properties are read
    static boolean isRequestedInDevMode(Function<String, String> propertyReader) {
        if (!Boolean.parseBoolean(propertyReader.apply(PROPERTY))) {
            return false;
        }
        if (!Boolean.parseBoolean(propertyReader.apply("application.devMode"))) {
            log.warn("Harness fixture: the agent roles need -Dapplication.devMode=true and are not published");
            return false;
        }
        return true;
    }

    // Checked again at runtime, as the application can run without dev mode although the property was set
    static void runOnceAProfileExists(ServiceProvider serviceProvider) {
        if (!DevMode.isDevMode() || !AuthorizedPubKeys.getOracleNodePubKeys().contains(DEV_PUBLIC_KEY)) {
            log.warn("Harness fixture: the agent roles need dev mode and are not published");
            return;
        }
        ObserveOnce.runOnceWhen(serviceProvider.getUserService().getUserIdentityService()
                        .getSelectedUserIdentityObservable(),
                userIdentity -> userIdentity != null,
                userIdentity -> {
                    // The role publication waits for the data service, so it runs off the thread which selected
                    Thread thread = new Thread(() -> run(serviceProvider, userIdentity), "harness-agent-roles");
                    thread.setDaemon(true);
                    thread.start();
                });
    }

    static KeyPair devKeyPair() {
        try {
            return new KeyPair(KeyGeneration.generatePublic(Hex.decode(DEV_PUBLIC_KEY)),
                    KeyGeneration.generatePrivate(Hex.decode(DEV_PRIVATE_KEY)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void run(ServiceProvider serviceProvider, UserIdentity me) {
        try {
            UserProfile myProfile = me.getUserProfile();
            Trader buyer = Trader.create("HarnessBuyer");
            Trader seller = Trader.create("HarnessSeller");
            Trader otherMediator = Trader.create("HarnessMediator");
            publishRoles(serviceProvider, myProfile, otherMediator.userProfile());
            // The seller made the offer and the buyer took it; the buyer asks for mediation in one trade and for
            // arbitration in the other
            MuSigContract mediatedContract = MuSigClosedTradeFixture.createContract(seller.networkId(),
                    buyer.networkId(), true, 300, System.currentTimeMillis() - TimeUnit.HOURS.toMillis(5),
                    Optional.of(myProfile), Optional.of(myProfile));
            serviceProvider.getSupportService().getMuSigMediatorService().onMessage(new MuSigMediationRequest(
                    TradeId.fromContract(mediatedContract),
                    mediatedContract,
                    buyer.userProfile(),
                    seller.userProfile(),
                    List.of(),
                    myProfile.getNetworkId(),
                    Optional.of(sign(mediatedContract, seller, buyer))));

            MuSigContract arbitratedContract = MuSigClosedTradeFixture.createContract(seller.networkId(),
                    buyer.networkId(), true, 700, System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2),
                    Optional.of(otherMediator.userProfile()), Optional.of(myProfile));
            MuSigMediationResult mediationResult = mediationResult(arbitratedContract);
            serviceProvider.getSupportService().getMuSigArbitratorService().onMessage(new MuSigArbitrationRequest(
                    TradeId.fromContract(arbitratedContract),
                    arbitratedContract,
                    mediationResult,
                    MuSigMediationResultService.signMediationResult(mediationResult, otherMediator.keyPair()),
                    seller.userProfile(),
                    buyer.userProfile(),
                    List.of(),
                    myProfile.getNetworkId(),
                    Optional.of(sign(arbitratedContract, seller, buyer))));
            if (areClosedCasesRequested(System::getProperty)) {
                closeCases(serviceProvider, mediatedContract, arbitratedContract);
            }
            log.info("Harness fixture: {} is a MuSig mediator and arbitrator with one case each",
                    myProfile.getUserName());
        } catch (GeneralSecurityException | RuntimeException | InterruptedException e) {
            log.error("Harness fixture: the agent roles could not be set up", e);
        }
    }

    // As OracleNodeService of a root oracle node and Bisq1BridgeRequestService.toAuthorizedBondedRole for the
    // registration of a mediator and an arbitrator. The roles take effect when the role service has them.
    private static void publishRoles(ServiceProvider serviceProvider,
                                     UserProfile myProfile,
                                     UserProfile otherMediator) throws InterruptedException {
        KeyPair devKeyPair = devKeyPair();
        String devProfileId = Hex.encode(DigestUtil.hash(devKeyPair.getPublic().getEncoded()));
        NetworkId myNetworkId = myProfile.getNetworkId();
        AuthorizedOracleNode oracleNode = new AuthorizedOracleNode(myNetworkId,
                devProfileId,
                DEV_PUBLIC_KEY,
                "harness-oracle",
                BOND_SIGNATURE_BASE64,
                true);
        AuthorizedBondedRole oracleRole = new AuthorizedBondedRole(devProfileId,
                DEV_PUBLIC_KEY,
                BondedRoleType.ORACLE_NODE,
                "harness-oracle",
                BOND_SIGNATURE_BASE64,
                Optional.of(myNetworkId.getAddressByTransportTypeMap()),
                myNetworkId,
                Optional.of(oracleNode),
                true);
        NetworkService networkService = serviceProvider.getNetworkService();
        networkService.publishAuthorizedData(oracleRole, devKeyPair).join();
        List<AuthorizedBondedRole> roles = List.of(
                role(myProfile, BondedRoleType.MEDIATOR, oracleNode),
                role(myProfile, BondedRoleType.ARBITRATOR, oracleNode),
                role(otherMediator, BondedRoleType.MEDIATOR, oracleNode));
        for (AuthorizedBondedRole role : roles) {
            networkService.publishAuthorizedData(role, devKeyPair).join();
        }
        AuthorizedBondedRolesService rolesService = serviceProvider.getBondedRolesService()
                .getAuthorizedBondedRolesService();
        await(() -> rolesService.getAuthorizedBondedRoleStream().toList().containsAll(roles),
                "The agent roles did not take effect");
    }

    // As the close screens of both roles, which run on the JavaFX application thread
    private static void closeCases(ServiceProvider serviceProvider,
                                   MuSigContract mediatedContract,
                                   MuSigContract arbitratedContract) throws InterruptedException {
        String mediatedTradeId = TradeId.fromContract(mediatedContract);
        String arbitratedTradeId = TradeId.fromContract(arbitratedContract);
        MuSigMediatorService mediatorService = serviceProvider.getSupportService().getMuSigMediatorService();
        MuSigArbitratorService arbitratorService = serviceProvider.getSupportService().getMuSigArbitratorService();
        await(() -> findMediationCase(mediatorService, mediatedTradeId).isPresent()
                && findArbitrationCase(arbitratorService, arbitratedTradeId).isPresent(), "The cases did not arrive");
        MuSigMediationResult mediationResult = mediationResult(mediatedContract);
        MuSigArbitrationResult arbitrationResult = arbitrationResult(arbitratedContract);
        UIThread.run(() -> {
            findMediationCase(mediatorService, mediatedTradeId).ifPresent(mediationCase ->
                    mediatorService.closeMediationCase(mediationCase, mediationResult));
            findArbitrationCase(arbitratorService, arbitratedTradeId).ifPresent(arbitrationCase ->
                    arbitratorService.closeArbitrationCase(arbitrationCase, arbitrationResult));
        });
        await(() -> findMediationCase(mediatorService, mediatedTradeId)
                .filter(mediationCase -> mediationCase.getMediationCaseState() == MediationCaseState.CLOSED)
                .isPresent()
                && findArbitrationCase(arbitratorService, arbitratedTradeId)
                .filter(arbitrationCase -> arbitrationCase.getArbitrationCaseState() == ArbitrationCaseState.CLOSED)
                .isPresent(), "The cases were not closed");
    }

    private static Optional<MuSigMediationCase> findMediationCase(MuSigMediatorService mediatorService,
                                                                  String tradeId) {
        return mediatorService.getMediationCases().stream()
                .filter(mediationCase -> mediationCase.getMuSigMediationRequest().getTradeId().equals(tradeId))
                .findAny();
    }

    private static Optional<MuSigArbitrationCase> findArbitrationCase(MuSigArbitratorService arbitratorService,
                                                                      String tradeId) {
        return arbitratorService.getArbitrationCases().stream()
                .filter(arbitrationCase -> arbitrationCase.getMuSigArbitrationRequest().getTradeId().equals(tradeId))
                .findAny();
    }

    private static void await(BooleanSupplier condition, String failure) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException(failure);
            }
            Thread.sleep(200);
        }
    }

    private static AuthorizedBondedRole role(UserProfile profile,
                                             BondedRoleType type,
                                             AuthorizedOracleNode oracleNode) {
        NetworkId networkId = profile.getNetworkId();
        return new AuthorizedBondedRole(profile.getId(),
                Hex.encode(networkId.getPubKey().getPublicKey().getEncoded()),
                type,
                "harness-" + profile.getNickName(),
                BOND_SIGNATURE_BASE64,
                Optional.empty(),
                networkId,
                Optional.of(oracleNode),
                false);
    }

    // The mediator suggested that the buyer gets the trade amount, which the buyer rejected
    private static MuSigMediationResult mediationResult(MuSigContract contract) {
        MuSigMediationPayoutResolver.PayoutContext payoutContext = MuSigMediationPayoutResolver
                .createPayoutContext(contract)
                .orElseThrow();
        MuSigMediationPayoutResolver.PayoutAmounts amounts = MuSigMediationPayoutResolver
                .calculateForType(MediationPayoutDistributionType.BUYER_GETS_TRADE_AMOUNT, payoutContext,
                        Optional.empty())
                .orElseThrow();
        return MuSigMediatorService.createMuSigMediationResult(contract,
                MediationResultReason.TRADER_NOT_RESPONDING,
                MediationPayoutDistributionType.BUYER_GETS_TRADE_AMOUNT,
                Optional.of(amounts.buyerAmountAsSats()),
                Optional.of(amounts.sellerAmountAsSats()),
                Optional.empty(),
                Optional.of("The seller did not answer in the trade chat."));
    }

    private static MuSigArbitrationResult arbitrationResult(MuSigContract contract) {
        MuSigArbitrationPayoutResolver.PayoutContext payoutContext = MuSigArbitrationPayoutResolver
                .createPayoutContext(contract)
                .orElseThrow();
        MuSigArbitrationPayoutResolver.PayoutAmounts amounts = MuSigArbitrationPayoutResolver
                .calculateForType(ArbitrationPayoutDistributionType.BUYER_GETS_TRADE_AMOUNT, payoutContext)
                .orElseThrow();
        return MuSigArbitratorService.createMuSigArbitrationResult(contract,
                ArbitrationResultReason.TRADER_NOT_RESPONDING,
                ArbitrationPayoutDistributionType.BUYER_GETS_TRADE_AMOUNT,
                amounts.buyerAmountAsSats(),
                amounts.sellerAmountAsSats(),
                Optional.of("The seller did not answer the arbitrator."));
    }

    private static MuSigContractSignatures sign(MuSigContract contract, Trader maker, Trader taker)
            throws GeneralSecurityException {
        byte[] contractHash = ContractService.getContractHash(contract);
        return new MuSigContractSignatures(maker.sign(contractHash), taker.sign(contractHash));
    }

    private record Trader(KeyPair keyPair, NetworkId networkId, UserProfile userProfile) {
        static Trader create(String nickName) {
            KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
            NetworkId networkId = MuSigOfferFixture.createNetworkId(keyPair);
            return new Trader(keyPair, networkId, MuSigClosedTradeFixture.createUserProfile(nickName, networkId));
        }

        ContractSignatureData sign(byte[] contractHash) throws GeneralSecurityException {
            return new ContractSignatureData(contractHash, SignatureUtil.sign(contractHash, keyPair.getPrivate()),
                    keyPair.getPublic());
        }
    }
}
