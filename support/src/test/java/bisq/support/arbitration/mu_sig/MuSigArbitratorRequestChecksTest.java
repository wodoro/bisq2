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

package bisq.support.arbitration.mu_sig;

import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.security.keys.KeyGeneration;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The arbitrator takes a mediation result only from an authorized bonded mediator which is not a party
// of the trade, and only with amounts which the mediator's close would have accepted.
class MuSigArbitratorRequestChecksTest {
    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final UserProfile maker = createUserProfile("maker", makerKeyPair);
    private final UserProfile taker = createUserProfile("taker", takerKeyPair);
    private final UserProfile mediator = createUserProfile("mediator", mediatorKeyPair);
    private final UserProfile arbitrator = createUserProfile("arbitrator");
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator), Optional.of(arbitrator),
            "offer-arbitration-checks");

    @Test
    void anAuthorizedMediatorWhichIsNoPartyOfTheTradeCounts() {
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of(mediator.getId()))).isTrue();
    }

    @Test
    void aMediatorWithoutTheRoleDoesNotCount() {
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of())).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of(arbitrator.getId()))).isFalse();
    }

    // A trader which holds a mediator role mediates no trade of its own, nor does the arbitrator
    @Test
    void aMediatorWhichIsATraderOrTheArbitratorDoesNotCount() {
        MuSigContract mediatedByTheMaker = createContract(maker, taker, Optional.of(maker), Optional.of(arbitrator),
                "offer-maker-mediates");
        MuSigContract mediatedByTheTaker = createContract(maker, taker, Optional.of(taker), Optional.of(arbitrator),
                "offer-taker-mediates");
        MuSigContract mediatedByTheArbitrator = createContract(maker, taker, Optional.of(arbitrator),
                Optional.of(arbitrator), "offer-arbitrator-mediates");
        Set<String> allAuthorized = Set.of(maker.getId(), taker.getId(), arbitrator.getId());

        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheMaker, allAuthorized)).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheTaker, allAuthorized)).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheArbitrator, allAuthorized)).isFalse();
    }

    @Test
    void aContractWithoutMediatorDoesNotCount() {
        MuSigContract withoutMediator = createContract(maker, taker, Optional.empty(), Optional.of(arbitrator),
                "offer-without-mediator");

        assertThat(MuSigArbitratorService.hasAuthorizedMediator(withoutMediator, Set.of(mediator.getId()))).isFalse();
    }

    @Test
    void aSignedResultWithValidAmountsIsValid() throws Exception {
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());

        assertThat(MuSigArbitratorService.isMediationResultValid(request(noPayout))).isTrue();
    }

    // The mediator signed a custom payout of more than the pot; its own close would have refused it. Arbitration is
    // the appeal against that mediator, so the result is flagged, not a reason to refuse the request
    @Test
    void aSignedResultWhichPaysMoreThanThePotIsFlaggedButDoesNotRefuseTheRequest() throws Exception {
        long total = MuSigMediationPayoutResolver.createPayoutContext(contract).orElseThrow().totalPayoutAmount();
        MuSigMediationResult overpaying = result(MediationPayoutDistributionType.CUSTOM_PAYOUT, Optional.of(total),
                Optional.of(1L));
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());

        assertThat(MuSigArbitratorService.hasValidMediationPayouts(request(overpaying))).isFalse();
        assertThat(MuSigArbitratorService.hasValidMediationPayouts(request(noPayout))).isTrue();
        assertThat(MuSigArbitratorService.isMediationResultValid(request(overpaying))).isTrue();
        assertThat(MuSigArbitratorService.acceptArbitrationRequest(signedRequest(overpaying),
                mock(BannedUserService.class), () -> Set.of(mediator.getId()))).contains(maker);
    }

    // The result must still be the one the contract's mediator signed for this contract
    @Test
    void aResultWhichTheMediatorDidNotSignIsRefused() throws Exception {
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());
        MuSigArbitrationRequest signedByTheMediator = request(noPayout);
        MuSigArbitrationRequest signedByAnother = new MuSigArbitrationRequest("trade-arbitration-checks", contract,
                noPayout, MuSigMediationResultService.signMediationResult(noPayout, makerKeyPair), maker, taker,
                List.of(), arbitrator.getNetworkId());

        assertThat(MuSigArbitratorService.isMediationResultValid(signedByTheMediator)).isTrue();
        assertThat(MuSigArbitratorService.isMediationResultValid(signedByAnother)).isFalse();
    }

    // The whole acceptance chain which the service runs on a request before a case exists: each check of the
    // mediator's authorization, of the contract signatures and of the mediator's signature refuses on its own
    @Test
    void aRequestPassesOnlyWithSignaturesAnAuthorizedMediatorAndASignedResult() throws Exception {
        BannedUserService notBanned = mock(BannedUserService.class);
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());
        Supplier<Set<String>> authorized = () -> Set.of(mediator.getId());
        MuSigArbitrationRequest valid = signedRequest(noPayout);
        MuSigArbitrationRequest otherResult = new MuSigArbitrationRequest(valid.getTradeId(), contract, noPayout,
                MuSigMediationResultService.signMediationResult(noPayout, makerKeyPair), maker, taker, List.of(),
                arbitrator.getNetworkId(), valid.getContractSignatures());

        assertThat(MuSigArbitratorService.acceptArbitrationRequest(valid, notBanned, authorized))
                .contains(maker);
        assertThat(MuSigArbitratorService.acceptArbitrationRequest(request(noPayout), notBanned, authorized))
                .as("without contract signatures").isEmpty();
        assertThat(MuSigArbitratorService.acceptArbitrationRequest(valid, notBanned, Set::of))
                .as("without an authorized mediator").isEmpty();
        assertThat(MuSigArbitratorService.acceptArbitrationRequest(otherResult, notBanned, authorized))
                .as("with a result the mediator did not sign").isEmpty();
    }

    // A request which fails a cheap check does not make the arbitrator read the role data
    @Test
    void aRequestOfABannedRequesterIsRefusedBeforeTheRoleLookup() throws Exception {
        BannedUserService banned = mock(BannedUserService.class);
        when(banned.isUserProfileBanned(maker)).thenReturn(true);
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());

        assertThat(MuSigArbitratorService.acceptArbitrationRequest(signedRequest(noPayout), banned, () -> {
            throw new AssertionError("role lookup");
        })).isEmpty();
    }

    // The requester chooses the trade ID, and its validation checks only the length. A line break in it must not
    // start a forged line in the agent's log
    @Test
    void theTradeIdOfARefusedRequestIsSanitizedInTheLog() throws Exception {
        String tradeId = "trade-arbitration-checks\nINFO MuSigArbitratorService accepted";
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());
        byte[] resultSignature = MuSigMediationResultService.signMediationResult(noPayout, mediatorKeyPair);
        BannedUserService notBanned = mock(BannedUserService.class);
        Supplier<Set<String>> authorized = () -> Set.of(mediator.getId());
        Logger logger = (Logger) LoggerFactory.getLogger(MuSigArbitratorService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(MuSigArbitratorService.acceptArbitrationRequest(new MuSigArbitrationRequest(tradeId, contract,
                    noPayout, resultSignature, maker, maker, List.of(), arbitrator.getNetworkId()), notBanned,
                    authorized)).as("other parties").isEmpty();
            assertThat(MuSigArbitratorService.acceptArbitrationRequest(new MuSigArbitrationRequest(tradeId, contract,
                    noPayout, resultSignature, maker, taker, List.of(), arbitrator.getNetworkId()), notBanned,
                    authorized)).as("without signatures").isEmpty();
        } finally {
            logger.detachAppender(appender);
        }

        List<String> lines = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.contains("trade-arbitration-checks?INFO"))
                .toList();
        assertThat(lines).hasSize(2);
        assertThat(appender.list).noneMatch(event -> event.getFormattedMessage().contains("\n"));
    }

    private MuSigArbitrationRequest signedRequest(MuSigMediationResult result) throws Exception {
        ContractService contractService = new ContractService(null);
        return new MuSigArbitrationRequest("trade-arbitration-checks", contract, result,
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair), maker, taker, List.of(),
                arbitrator.getNetworkId(),
                Optional.of(new MuSigContractSignatures(contractService.signContract(contract, makerKeyPair),
                        contractService.signContract(contract, takerKeyPair))));
    }

    private MuSigMediationResult result(MediationPayoutDistributionType type,
                                        Optional<Long> buyer,
                                        Optional<Long> seller) {
        return new MuSigMediationResult(ContractService.getContractHash(contract), MediationResultReason.OTHER, type,
                buyer, seller, Optional.empty(), Optional.empty());
    }

    private MuSigArbitrationRequest request(MuSigMediationResult result) throws Exception {
        return new MuSigArbitrationRequest("trade-arbitration-checks", contract, result,
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair), maker, taker, List.of(),
                arbitrator.getNetworkId());
    }

    // Ratification item 4: a mediator banned after the trade still counts, so the ban does not block the arbitration
    // which the traders are owed; an arbitrator role is no mediator
    @Test
    void theAuthorizedMediatorsIncludeBannedMediatorsAndNoOtherRole() {
        AuthorizedBondedRole active = role(BondedRoleType.MEDIATOR, "active");
        AuthorizedBondedRole banned = role(BondedRoleType.MEDIATOR, "banned");
        AuthorizedBondedRole arbitrator = role(BondedRoleType.ARBITRATOR, "arbitrator");
        AuthorizedBondedRolesService rolesService = mock(AuthorizedBondedRolesService.class);
        when(rolesService.getAuthorizedBondedRoleStream(true))
                .thenAnswer(invocation -> Stream.of(active, banned, arbitrator));
        when(rolesService.getAuthorizedBondedRoleStream(false)).thenAnswer(invocation -> Stream.of(active, arbitrator));
        when(rolesService.getAuthorizedBondedRoleStream()).thenAnswer(invocation -> Stream.of(active, arbitrator));

        assertThat(MuSigArbitratorService.findAuthorizedMediatorProfileIds(rolesService))
                .containsExactlyInAnyOrder("active", "banned");
    }

    private static AuthorizedBondedRole role(BondedRoleType type, String profileId) {
        AuthorizedBondedRole role = mock(AuthorizedBondedRole.class);
        when(role.getBondedRoleType()).thenReturn(type);
        when(role.getProfileId()).thenReturn(profileId);
        return role;
    }
}
