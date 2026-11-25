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

import bisq.account.protocol_type.TradeProtocolType;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.mu_sig.MuSigService;
import bisq.presentation.formatters.DateFormatter;
import bisq.settings.SettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;
import java.util.stream.Stream;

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

    // A protocol built on MuSig has no release of its own to name before MuSig is released
    @ParameterizedTest
    @EnumSource(value = TradeProtocolType.class, names = {"LIQUID_MU_SIG", "BISQ_LIGHTNING"})
    void theCardOfAProtocolBuiltOnMuSigNamesNoRelease(TradeProtocolType tradeProtocolType) {
        assertThat(releaseDateOfCard(tradeProtocolType)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"SUBMARINE, Q3/26", "MONERO_SWAP, Q2/27", "LIQUID_SWAP, Q3/27", "BSQ_SWAP, Q4/27"})
    void theCardsOfTheOtherUpcomingProtocolsNameTheirEstimate(TradeProtocolType tradeProtocolType, String estimate) {
        assertThat(releaseDateOfCard(tradeProtocolType)).isEqualTo(estimate);
    }

    private static String releaseDateOfCard(TradeProtocolType tradeProtocolType) {
        TradeOverviewModel model = controller(new Observable<>(false), new Observable<>(false)).getModel();
        return Stream.concat(model.getMainProtocols().stream(), model.getMoreProtocols().stream())
                .filter(item -> item.getTradeProtocolType() == tradeProtocolType)
                .map(ProtocolListItem::getReleaseDate)
                .findAny()
                .orElseThrow();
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
