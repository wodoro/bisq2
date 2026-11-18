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

package bisq.desktop.main.content.trade_apps.overview;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.mu_sig.MuSigService;
import bisq.presentation.formatters.DateFormatter;
import bisq.settings.SettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class TradeOverviewControllerTest {
    // The user's switch and whether MuSig runs differ during a wind-down. The card's "Coming soon" follows whether
    // MuSig runs, the dev mode button follows the switch.
    @Test
    void theCardFollowsWhetherMuSigRunsAndTheButtonFollowsTheUsersSwitch() {
        Observable<Boolean> usersSwitch = new Observable<>(false);
        Observable<Boolean> muSigRuns = new Observable<>(false);
        TradeOverviewController controller = controller(usersSwitch, muSigRuns);
        TradeOverviewModel model = controller.getModel();
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);

        JavaFxToolkitExtension.runOnFxThread(() -> usersSwitch.set(true));
        assertThat(model.getIsMuSigActivated().get()).isTrue();
        assertThat(model.getMuSigRuns().get()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> muSigRuns.set(true));
        assertThat(model.getMuSigRuns().get()).isTrue();

        // Wind-down: the user switched off, MuSig still runs for the open trades
        JavaFxToolkitExtension.runOnFxThread(() -> usersSwitch.set(false));
        assertThat(model.getIsMuSigActivated().get()).isFalse();
        assertThat(model.getMuSigRuns().get()).isTrue();

        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);
    }

    @Test
    void theModelIgnoresChangesAfterDeactivation() {
        Observable<Boolean> usersSwitch = new Observable<>(false);
        Observable<Boolean> muSigRuns = new Observable<>(false);
        TradeOverviewController controller = controller(usersSwitch, muSigRuns);
        TradeOverviewModel model = controller.getModel();
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            usersSwitch.set(true);
            muSigRuns.set(true);
        });

        assertThat(model.getIsMuSigActivated().get()).isFalse();
        assertThat(model.getMuSigRuns().get()).isFalse();
    }

    @Test
    void theMuSigCardNamesNoReleaseWhileTheActivationDateIsNotSet() {
        assertThat(TradeOverviewController.muSigReleaseDate(Optional.empty())).isEmpty();
    }

    @Test
    void theMuSigCardNamesTheActivationDateAsRelease() {
        long activationDate = 1_790_000_000_000L;

        assertThat(TradeOverviewController.muSigReleaseDate(Optional.of(activationDate)))
                .isEqualTo(DateFormatter.formatDate(activationDate))
                .isNotBlank();
    }

    private static TradeOverviewController controller(Observable<Boolean> usersSwitch, Observable<Boolean> muSigRuns) {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getMuSigActivated()).thenReturn(usersSwitch);
        MuSigService muSigService = mock(MuSigService.class);
        when(muSigService.getMuSigActivated()).thenReturn(muSigRuns);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        TradeOverviewController[] controller = new TradeOverviewController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new TradeOverviewController(serviceProvider));
        return controller[0];
    }
}
