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

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.MuSigArbitrationCaseListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitratorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The close screen ends only for a closed case (DisputeCaseCloseConfirmation.close), so closeCase reports the state
// of the case after the service call. The open path with a result needs the full input form, which the mediation
// section test covers for the same code shape
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitrationResultSectionTest {
    private MuSigArbitratorService arbitratorService;
    private MuSigArbitrationCase arbitrationCase;
    private MuSigArbitrationResultSection section;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        arbitratorService = serviceProvider.getSupportService().getMuSigArbitratorService();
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
    void anOpenCaseWithoutAResultIsNotSentAndReportedOpen() {
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.OPEN);

        assertThat(closeCase()).isFalse();
        verify(arbitratorService, never()).closeArbitrationCase(any(), any());
    }

    @Test
    void aClosedCaseIsReportedClosedWithoutASecondResult() {
        when(arbitrationCase.getArbitrationCaseState()).thenReturn(ArbitrationCaseState.CLOSED);

        assertThat(closeCase()).isTrue();
        verify(arbitratorService, never()).closeArbitrationCase(any(), any());
    }

    private boolean closeCase() {
        AtomicBoolean closed = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> closed.set(section.closeCase()));
        return closed.get();
    }
}
