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


package bisq.desktop.main.content.authorized_role.mediator.mu_sig.components;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.authorized_role.DisputeCaseDecision;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.MuSigMediationCaseListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The close screen ends only for a closed case (DisputeCaseCloseConfirmation.close), so the decision reports the state
// of the case after the service call, not the branch it took
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationResultSectionTest {
    private MuSigMediatorService mediatorService;
    private MuSigMediationCase mediationCase;
    private MuSigMediationResultSection section;
    private MediationCaseState state = MediationCaseState.OPEN;
    private Optional<MuSigMediationResult> result = Optional.empty();

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        mediatorService = serviceProvider.getSupportService().getMuSigMediatorService();
        mediationCase = mock(MuSigMediationCase.class);
        MuSigMediationRequest request = mock(MuSigMediationRequest.class);
        when(request.getTradeId()).thenReturn("trade-1");
        when(mediationCase.getMuSigMediationRequest()).thenReturn(request);
        when(mediationCase.getMediationCaseState()).thenAnswer(invocation -> state);
        when(mediationCase.getMuSigMediationResult()).thenAnswer(invocation -> result);
        MuSigMediationResult mediationResult = mock(MuSigMediationResult.class);
        when(mediationResult.getMediationPayoutDistributionType()).thenReturn(MediationPayoutDistributionType.CUSTOM_PAYOUT);
        when(mediationResult.getMediationResultReason()).thenReturn(MediationResultReason.BANK);
        when(mediationResult.getProposedBuyerPayoutAmount()).thenReturn(Optional.of(1_000_000L));
        when(mediationResult.getProposedSellerPayoutAmount()).thenReturn(Optional.of(500_000L));
        result = Optional.of(mediationResult);
        MuSigMediationCaseListItem listItem = mock(MuSigMediationCaseListItem.class);
        when(listItem.getMuSigMediationCase()).thenReturn(mediationCase);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            section = new MuSigMediationResultSection(serviceProvider);
            section.setMediationCaseListItem(listItem);
        });
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void aReOpenedCaseWhichTheServiceClosedIsReportedClosed() {
        state = MediationCaseState.RE_OPENED;
        doAnswer(invocation -> state = MediationCaseState.CLOSED).when(mediatorService).closeReOpenedMediationCase(mediationCase);

        assertThat(closeCase()).isTrue();
        verify(mediatorService).closeReOpenedMediationCase(mediationCase);
    }

    @Test
    void aReOpenedCaseWhichTheServiceLeftOpenIsReportedOpen() {
        state = MediationCaseState.RE_OPENED;

        assertThat(closeCase()).isFalse();
        verify(mediatorService).closeReOpenedMediationCase(mediationCase);
    }

    @Test
    void aCaseWhoseResultTheServiceRefusedIsReportedOpen() {
        state = MediationCaseState.RE_OPENED;
        doThrow(new IllegalArgumentException("MuSigMediationResult contractHash does not match contract"))
                .when(mediatorService).closeReOpenedMediationCase(mediationCase);

        assertThat(closeCase()).isFalse();
    }

    @Test
    void theDecisionOfAReOpenedCaseNamesItsResult() {
        state = MediationCaseState.RE_OPENED;

        assertThat(createDecision()).get().extracting(DisputeCaseDecision::text).asString()
                .contains(Res.get("authorizedRole.mediator.mediationResult.payoutDistributionType.CUSTOM_PAYOUT"),
                        Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"), "0.01000000 BTC", "0.00500000 BTC");
    }

    @Test
    void aReOpenedCaseWithoutAResultHasNoDecision() {
        state = MediationCaseState.RE_OPENED;
        result = Optional.empty();

        assertThat(createDecision()).isEmpty();
    }

    // The service closes an open case with its stored result and ignores the form, so the decision names the stored
    // result, also while the form is empty or names another payout
    @Test
    void aStoredResultOfAnOpenCaseIsTheOneNamed() {
        assertThat(createDecision()).get().extracting(DisputeCaseDecision::text).asString()
                .contains(Res.get("authorizedRole.mediator.mediationResult.payoutDistributionType.CUSTOM_PAYOUT"),
                        Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"), "0.01000000 BTC",
                        "0.00500000 BTC");
    }

    @Test
    void aStoredResultOfAnOpenCaseIsTheOneNamedWhileTheFormNamesAnotherPayout() {
        fillTheFormWithAnotherPayout();
        assertThat(theFormIsComplete()).as("the form alone would make a result").isTrue();

        assertThat(createDecision()).get().extracting(DisputeCaseDecision::text).asString()
                .contains(Res.get("authorizedRole.mediator.mediationResult.payoutDistributionType.CUSTOM_PAYOUT"),
                        Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"), "0.01000000 BTC",
                        "0.00500000 BTC")
                .doesNotContain(Res.get("authorizedRole.mediator.mediationResult.payoutDistributionType.NO_PAYOUT"),
                        Res.get("authorizedRole.disputeActor.disputeResult.reason.OTHER"));
    }

    @Test
    void anOpenCaseWithoutAResultHasNoDecision() {
        result = Optional.empty();

        assertThat(createDecision()).isEmpty();
    }

    @Test
    void theDecisionIsNotCurrentWhenTheCaseOrItsResultChanged() {
        state = MediationCaseState.RE_OPENED;
        DisputeCaseDecision decision = createDecision().orElseThrow();
        assertThat(decision.isCurrent()).isTrue();

        state = MediationCaseState.CLOSED;
        assertThat(decision.isCurrent()).isFalse();

        state = MediationCaseState.RE_OPENED;
        result = Optional.of(mock(MuSigMediationResult.class));
        assertThat(decision.isCurrent()).isFalse();
    }

    @Test
    void theDecisionOfAClosedCaseIsNotCurrent() {
        state = MediationCaseState.CLOSED;

        assertThat(createDecision().orElseThrow().isCurrent()).isFalse();
    }

    private boolean closeCase() {
        return createDecision().orElseThrow().send().getAsBoolean();
    }

    // A complete form which names no payout for another reason. The section reads the payout context of the contract
    // when it is shown, which this test does not do, so the test sets one.
    private void fillTheFormWithAnotherPayout() {
        JavaFxToolkitExtension.runOnFxThread(() -> section.fillForm(MediationPayoutDistributionType.NO_PAYOUT,
                MediationResultReason.OTHER,
                new MuSigMediationPayoutResolver.PayoutContext(1_000_000, 150_000, 150_000, 5_000, 1_300_000)));
    }

    // The check of the section which enables the close button
    private boolean theFormIsComplete() {
        AtomicBoolean complete = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> complete.set(section.isFormComplete()));
        return complete.get();
    }

    private Optional<DisputeCaseDecision> createDecision() {
        AtomicReference<Optional<DisputeCaseDecision>> decision = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> decision.set(section.createDecision()));
        return decision.get();
    }
}
