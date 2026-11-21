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
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.MuSigMediationCaseListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The close screen ends only for a closed case (DisputeCaseCloseConfirmation.close), so closeCase reports the state
// of the case after the service call, not the branch it took
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationResultSectionTest {
    private MuSigMediatorService mediatorService;
    private MuSigMediationCase mediationCase;
    private MuSigMediationResultSection section;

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
        when(mediationCase.getMediationCaseState()).thenReturn(MediationCaseState.RE_OPENED, MediationCaseState.CLOSED);

        assertThat(closeCase()).isTrue();
        verify(mediatorService).closeReOpenedMediationCase(mediationCase);
    }

    @Test
    void aReOpenedCaseWhichTheServiceLeftOpenIsReportedOpen() {
        when(mediationCase.getMediationCaseState()).thenReturn(MediationCaseState.RE_OPENED);

        assertThat(closeCase()).isFalse();
        verify(mediatorService).closeReOpenedMediationCase(mediationCase);
    }

    @Test
    void aCaseWhoseResultTheServiceRefusedIsReportedOpen() {
        when(mediationCase.getMediationCaseState()).thenReturn(MediationCaseState.RE_OPENED);
        doThrow(new IllegalArgumentException("MuSigMediationResult contractHash does not match contract"))
                .when(mediatorService).closeReOpenedMediationCase(mediationCase);

        assertThat(closeCase()).isFalse();
    }

    @Test
    void anOpenCaseWithoutAResultIsNotSentAndReportedOpen() {
        when(mediationCase.getMediationCaseState()).thenReturn(MediationCaseState.OPEN);

        assertThat(closeCase()).isFalse();
        verify(mediatorService, never()).closeMediationCase(any(), any());
    }

    private boolean closeCase() {
        AtomicBoolean closed = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> closed.set(section.closeCase()));
        return closed.get();
    }
}
