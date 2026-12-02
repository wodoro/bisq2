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


package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components;

import bisq.common.monetary.Coin;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.authorized_role.DisputeCaseDecision;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.MuSigArbitrationCaseListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitrationPayoutResolver;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResult;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// MuSigArbitrationCaseCloseResultTest covers the input form
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitrationResultSectionTest {
    private MuSigArbitrationCase arbitrationCase;
    private MuSigArbitrationResultSection section;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        arbitrationCase = mock(MuSigArbitrationCase.class);
        MuSigArbitrationCaseListItem listItem = mock(MuSigArbitrationCaseListItem.class);
        when(listItem.getMuSigArbitrationCase()).thenReturn(arbitrationCase);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            section = new MuSigArbitrationResultSection(serviceProvider);
            section.setArbitrationCaseListItem(listItem);
        });
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void anOpenCaseWithoutAResultHasNoDecision() {
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.OPEN);

        assertThat(createDecision()).isEmpty();
    }

    // The service closes an open case with its stored result and ignores the form, so the decision names the stored
    // result, also while the form is empty or names another payout
    @Test
    void aStoredResultOfAnOpenCaseIsTheOneNamed() {
        MuSigArbitrationResult result = mock(MuSigArbitrationResult.class);
        when(result.getArbitrationPayoutDistributionType()).thenReturn(ArbitrationPayoutDistributionType.CUSTOM_PAYOUT);
        when(result.getArbitrationResultReason()).thenReturn(ArbitrationResultReason.BANK);
        when(result.getBuyerPayoutAmount()).thenReturn(1_000_000L);
        when(result.getSellerPayoutAmount()).thenReturn(500_000L);
        when(arbitrationCase.getMuSigArbitrationResult()).thenReturn(Optional.of(result));
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.OPEN);

        assertThat(createDecision()).get().extracting(DisputeCaseDecision::text).asString()
                .contains(Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"), "0.01000000 BTC",
                        "0.00500000 BTC");
    }

    @Test
    void aStoredResultOfAnOpenCaseIsTheOneNamedWhileTheFormNamesAnotherPayout() {
        MuSigArbitrationResult result = mock(MuSigArbitrationResult.class);
        when(result.getArbitrationPayoutDistributionType()).thenReturn(ArbitrationPayoutDistributionType.CUSTOM_PAYOUT);
        when(result.getArbitrationResultReason()).thenReturn(ArbitrationResultReason.BANK);
        when(result.getBuyerPayoutAmount()).thenReturn(1_000_000L);
        when(result.getSellerPayoutAmount()).thenReturn(500_000L);
        when(arbitrationCase.getMuSigArbitrationResult()).thenReturn(Optional.of(result));
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.OPEN);
        fillTheFormWithAnotherPayout();
        assertThat(theFormIsComplete()).as("the form alone would make a result").isTrue();

        assertThat(createDecision()).get().extracting(DisputeCaseDecision::text).asString()
                .contains(Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"), "0.01000000 BTC",
                        "0.00500000 BTC")
                .doesNotContain(Res.get("authorizedRole.disputeActor.disputeResult.reason.OTHER"), "0.00200000 BTC",
                        "0.01100000 BTC");
    }

    // A closed case is not closed again with another result
    @Test
    void theDecisionOfAClosedCaseIsNotCurrent() {
        MuSigArbitrationResult result = mock(MuSigArbitrationResult.class);
        when(result.getArbitrationPayoutDistributionType()).thenReturn(ArbitrationPayoutDistributionType.CUSTOM_PAYOUT);
        when(result.getArbitrationResultReason()).thenReturn(ArbitrationResultReason.BANK);
        when(arbitrationCase.getMuSigArbitrationResult()).thenReturn(Optional.of(result));
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.CLOSED);

        assertThat(createDecision().orElseThrow().isCurrent()).isFalse();
    }

    // A complete form which names another custom payout for another reason. The section reads the payout context of
    // the contract when it is shown, which this test does not do, so the test sets one.
    private void fillTheFormWithAnotherPayout() {
        JavaFxToolkitExtension.runOnFxThread(() -> section.fillForm(ArbitrationPayoutDistributionType.CUSTOM_PAYOUT,
                ArbitrationResultReason.OTHER,
                Coin.asBtcFromValue(200_000),
                Coin.asBtcFromValue(1_100_000),
                new MuSigArbitrationPayoutResolver.PayoutContext(1_000_000, 150_000, 150_000, 1_300_000)));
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
