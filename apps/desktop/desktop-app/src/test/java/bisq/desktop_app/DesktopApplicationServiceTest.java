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

package bisq.desktop_app;

import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.platform.PlatformUtils;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.wallet.WalletService;
import bisq.wallet.vo.BalanceBreakdown;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.File;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DesktopApplicationServiceTest {
    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    // BI-24: the wiring which the trade and the wallet tests each replace with a stand-in (wallet-state.md rule 9)
    @Test
    void theWalletSyncReportAndANewMusigdInstanceReachTheMuSigTrades() {
        WalletService walletService = mock(WalletService.class);
        Observable<Boolean> walletSynced = new Observable<>(false);
        when(walletService.getWalletSynced()).thenReturn(walletSynced);
        when(walletService.getState()).thenReturn(new Observable<>(WalletService.State.OPEN));
        when(walletService.onDaemonInstanceChanged()).thenReturn(CompletableFuture.completedFuture(null));
        MuSigService muSigService = mock(MuSigService.class);

        Pin walletSyncedPin = DesktopApplicationService.passWalletSyncReport(walletService, muSigService);
        walletSynced.set(true);

        verify(muSigService).onWalletSyncedChanged(false, true);
        verify(muSigService).onWalletSyncedChanged(true, true);
        ArgumentCaptor<Runnable> handler = ArgumentCaptor.forClass(Runnable.class);
        verify(muSigService).setNewDaemonInstanceHandler(handler.capture());
        handler.getValue().run();
        verify(walletService).onDaemonInstanceChanged();

        walletSyncedPin.unbind();
        walletSynced.set(false);
        verifyNoMoreInteractions(muSigService);
    }

    // The second argument says whether the wallet is open; a synced report of a wallet which is not open resumes nothing
    @Test
    void theWalletSyncReportOfAWalletWhichIsNotOpenReachesTheMuSigTradesAsNotOpen() {
        WalletService walletService = mock(WalletService.class);
        Observable<Boolean> walletSynced = new Observable<>(false);
        when(walletService.getWalletSynced()).thenReturn(walletSynced);
        Observable<WalletService.State> state = new Observable<>(WalletService.State.OPEN);
        when(walletService.getState()).thenReturn(state);
        MuSigService muSigService = mock(MuSigService.class);

        Pin walletSyncedPin = DesktopApplicationService.passWalletSyncReport(walletService, muSigService);
        state.set(WalletService.State.LOCKED);
        walletSynced.set(true);

        verify(muSigService).onWalletSyncedChanged(false, true);
        verify(muSigService).onWalletSyncedChanged(true, false);
        walletSyncedPin.unbind();
    }

    // BT-55: the spendable balance reaches the maker's funds check; no balance is no balance
    @Test
    void theSpendableBalanceReachesTheMuSigTrades() {
        WalletService walletService = mock(WalletService.class);
        Observable<BalanceBreakdown> balance = new Observable<>();
        when(walletService.getBalanceBreakdown()).thenReturn(balance);
        MuSigService muSigService = mock(MuSigService.class);

        Pin balancePin = DesktopApplicationService.passSpendableBalance(walletService, muSigService);
        balance.set(new BalanceBreakdown(2_000, 2_500, 0, 300, 0, 500));

        verify(muSigService).onSpendableBalanceChanged(Optional.empty());
        verify(muSigService).onSpendableBalanceChanged(Optional.of(2_000L));
        balancePin.unbind();
        balance.set(new BalanceBreakdown(3_000, 3_000, 0, 0, 0, 0));
        verifyNoMoreInteractions(muSigService);
    }

    // The popup adds a period after the message in every language, so a message which ends with one would end with two.
    @Test
    void theStartupErrorLeavesTheFinalPeriodToThePopup() {
        String message = DesktopApplicationService.getStartupErrorMessage(new CompletionException(
                new IllegalStateException("Run Bisq on a Whonix-Workstation, which uses the Tor of the Gateway.")));

        assertThat(message).isEqualTo("Run Bisq on a Whonix-Workstation, which uses the Tor of the Gateway");
        assertThat(Res.get("popup.startup.error", message)).endsWith("Gateway.");
        assertThat(DesktopApplicationService.getStartupErrorMessage(new IllegalStateException("Tor did not start")))
                .isEqualTo("Tor did not start");
    }

    // The report button of the error popup copies the message into a bug report, so the message masks the home
    // directory, as the log zip does. The Tor library names the path of external_tor.config in its message.
    @Test
    void theStartupErrorMasksTheHomeDirectory() {
        Path homeDirectoryPath = PlatformUtils.getHomeDirectoryPath().toAbsolutePath();
        assumeTrue(homeDirectoryPath.getNameCount() > 0, "The home directory is the root of the file system");
        Path configPathInHome = Path.of(".local", "share", "Bisq2", "tor", "external_tor.config");

        String message = DesktopApplicationService.getStartupErrorMessage(new CompletionException(
                new IllegalStateException("Start the external Tor or correct " +
                        homeDirectoryPath.resolve(configPathInHome) + ".")));

        assertThat(message)
                .doesNotContain(homeDirectoryPath.toString())
                .isEqualTo("Start the external Tor or correct <HOME_DIR>" + File.separator + configPathInHome);
    }
}
