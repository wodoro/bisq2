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

package bisq.desktop.main.content.wallet.settings;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import javafx.beans.InvalidationListener;
import javafx.beans.property.Property;
import javafx.beans.property.StringProperty;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-29: the wallet password card of the settings (password-protection.md, Change of the wallet password)
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletSettingsPasswordChangeTest {
    private static final String CURRENT = "Wallet-Pa55!";
    private static final String NEW = "Wallet-Pa55!new";

    private WalletService walletService;
    private final Observable<Boolean> walletSynced = new Observable<>(true);
    private CompletableFuture<Void> changeResult;
    private WalletSettingsController controller;
    private WalletSettingsModel model;
    private StackPane container;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        walletService = mock(WalletService.class);
        when(walletService.getSeedBackupVerified()).thenReturn(new Observable<>(false));
        when(walletService.getWalletSynced()).thenReturn(walletSynced);
        // The hint flag, which is false for an unknown sync state; the card must not decide by it
        when(walletService.getWalletSyncing()).thenReturn(new Observable<>(false));
        when(walletService.getSeedWords(any())).thenReturn(new CompletableFuture<>());
        changeResult = new CompletableFuture<>();
        when(walletService.changePassword(any(), any())).thenReturn(changeResult);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new WalletSettingsController(serviceProvider);
            model = controller.getModel();
            container = new StackPane(controller.getView().getRoot());
            Overlay.primaryStageOwner = container;
            stage = new Stage();
            stage.setScene(new Scene(container, 1000, 800));
            stage.show();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stage != null) {
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // The daemon would hold the change behind its sync until the client's deadline, which reports an unknown outcome
    @Test
    void whileTheWalletSyncsNoChangeIsSent() {
        onFx(() -> walletSynced.set(false));
        fill(CURRENT, NEW, NEW);
        assertThat(model.getPasswordChangeAllowed().get()).isFalse();

        onFx(() -> controller.onChangePassword());
        verify(walletService, never()).changePassword(any(), any());
        assertThat(model.getPasswordChangeRunning().get()).isFalse();

        onFx(() -> walletSynced.set(true));
        assertThat(model.getPasswordChangeAllowed().get()).isTrue();
    }

    // After a failed IsWalletReady and between a direct open and its first answer the service does not know whether
    // the wallet syncs: getWalletSyncing is false then, and getWalletSynced is false too. The card counts it as syncing.
    @Test
    void whileTheSyncStateIsUnknownNoChangeIsSent() {
        onFx(() -> walletSynced.set(false));
        fill(CURRENT, NEW, NEW);
        assertThat(model.getPasswordChangeAllowed().get()).isFalse();

        onFx(() -> controller.onChangePassword());
        verify(walletService, never()).changePassword(any(), any());

        onFx(() -> walletSynced.set(true));
        assertThat(model.getPasswordChangeAllowed().get()).isTrue();
    }

    @Test
    void aValidChangeSendsBothPasswordsOnceAndClearsTheForm() {
        fill(CURRENT, NEW, NEW);
        assertThat(model.getPasswordChangeAllowed().get()).isTrue();
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.onChangePassword());
        assertThat(model.getPasswordChangeRunning().get()).isTrue();
        onFx(() -> changeResult.complete(null));

        verify(walletService, times(1)).changePassword(CURRENT, NEW);
        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(Res.get("wallet.settings.password.success"));
        assertFormEmpty();
        assertThat(model.getPasswordChangeRunning().get()).isFalse();
        assertThat(model.getPasswordChangeStatus().get()).isEmpty();
    }

    @Test
    void anInvalidFormNeverReachesTheDaemon() {
        String[][] invalidForms = {
                {"", NEW, NEW},
                {CURRENT, "", ""},
                {CURRENT, "weakpassword", "weakpassword"},
                {CURRENT, "Sh0rt!", "Sh0rt!"},
                {CURRENT, "Aa1!" + "x".repeat(97), "Aa1!" + "x".repeat(97)},
                {CURRENT, CURRENT, CURRENT},
                {CURRENT, NEW, NEW + "x"},
                {CURRENT, NEW, ""}};
        for (String[] form : invalidForms) {
            fill(form[0], form[1], form[2]);
            assertThat(model.getPasswordChangeAllowed().get()).as(String.join(" | ", form)).isFalse();
            assertThat(((WalletSettingsView) controller.getView()).changePasswordAction().isDisabled()).isTrue();
            onFx(() -> controller.onChangePassword());
        }
        verify(walletService, never()).changePassword(any(), any());
    }

    @Test
    void theFormNamesAMismatchAndAnUnchangedPassword() {
        fill(CURRENT, NEW, NEW + "x");
        assertThat(model.getPasswordChangeFormHintKey().get()).isEqualTo("wallet.settings.password.mismatch");

        fill(CURRENT, CURRENT, CURRENT);
        assertThat(model.getPasswordChangeFormHintKey().get()).isEqualTo("wallet.settings.password.same");

        fill(CURRENT, NEW, NEW);
        assertThat(model.getPasswordChangeFormHintKey().get()).isEmpty();
    }

    @Test
    void aSecondClickWhileTheChangeRunsSendsNothing() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());

        onFx(() -> controller.onChangePassword());

        verify(walletService, times(1)).changePassword(any(), any());
        assertThat(model.getPasswordChangeAllowed().get()).isFalse();
    }

    @Test
    void aWrongCurrentPasswordClearsOnlyTheCurrentField() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> changeResult.completeExceptionally(failure(WalletException.Reason.WRONG_PASSWORD)));

        assertThat(model.getCurrentPassword().get()).isEmpty();
        assertThat(model.getNewPassword().get()).isEqualTo(NEW);
        assertThat(model.getConfirmPassword().get()).isEqualTo(NEW);
        assertThat(model.getPasswordChangeStatus().get()).isEqualTo(Res.get("wallet.settings.password.error.wrongPassword"));
        assertThat(model.getPasswordChangeRunning().get()).isFalse();
        assertThat(Window.getWindows()).hasSize(windowsBefore);
    }

    // The status answers the form as it was sent; a corrected field must not stand next to the old error
    @Test
    void anEditOfTheFormRemovesTheStatusOfTheLastChange() {
        List<StringProperty> fields = List.of(model.getCurrentPassword(), model.getNewPassword(),
                model.getConfirmPassword());
        for (int i = 0; i < fields.size(); i++) {
            StringProperty field = fields.get(i);
            fill(CURRENT, NEW, NEW);
            onFx(() -> controller.onChangePassword());
            CompletableFuture<Void> result = changeResult;
            changeResult = new CompletableFuture<>();
            when(walletService.changePassword(any(), any())).thenReturn(changeResult);
            onFx(() -> result.completeExceptionally(failure(WalletException.Reason.WRONG_PASSWORD)));
            assertThat(model.getPasswordChangeStatus().get()).isNotEmpty();

            onFx(() -> field.set(field.get() + "x"));

            assertThat(model.getPasswordChangeStatus().get()).as("field %d", i).isEmpty();
        }
    }

    @Test
    void anotherRefusalClearsTheFormAndSaysThatNothingChanged() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> changeResult.completeExceptionally(failure(WalletException.Reason.INVALID_REQUEST)));

        assertFormEmpty();
        assertThat(model.getPasswordChangeStatus().get()).isEqualTo(Res.get("wallet.settings.password.error.invalid"));
        assertThat(Window.getWindows()).hasSize(windowsBefore);
    }

    @Test
    void anUnknownOutcomeClearsTheFormAndAsksToKeepBothPasswords() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> changeResult.completeExceptionally(failure(WalletException.Reason.CALL_TIMED_OUT)));

        String unknown = Res.get("wallet.settings.password.error.outcomeUnknown");
        assertFormEmpty();
        assertThat(model.getPasswordChangeStatus().get()).isEqualTo(unknown);
        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(unknown);
    }

    // The change can have closed the wallet, and the unlock screen then does not say which password to try
    @Test
    void theTextOfAnUnknownOutcomeSaysWhichPasswordToTryFirst() {
        assertThat(Res.get("wallet.settings.password.error.outcomeUnknown"))
                .contains("The wallet may now be locked. Unlock it with the new password first");
    }

    @Test
    void aStatedMaybeAppliedOutcomeOfAWrongPasswordIsAnUnknownOutcome() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());

        onFx(() -> changeResult.completeExceptionally(new WalletException(WalletException.Reason.WRONG_PASSWORD,
                "failed", Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED))));

        assertFormEmpty();
        assertThat(model.getPasswordChangeStatus().get())
                .isEqualTo(Res.get("wallet.settings.password.error.outcomeUnknown"));
    }

    @Test
    void leavingTheScreenDropsAllThreePasswordsAndTheStatus() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> model.getPasswordChangeStatus().set("old status"));

        onFx(() -> container.getChildren().clear());

        assertFormEmpty();
        assertThat(model.getPasswordChangeStatus().get()).isEmpty();
    }

    @Test
    void aSuccessAfterTheScreenWasLeftIsShownAsAPopupAndTouchesNoModelField() {
        completeAfterLeaving(null, Res.get("wallet.settings.password.success"));
    }

    @Test
    void anUnknownOutcomeAfterTheScreenWasLeftIsShownAsAPopupAndTouchesNoModelField() {
        completeAfterLeaving(failure(WalletException.Reason.CALL_TIMED_OUT),
                Res.get("wallet.settings.password.error.outcomeUnknown"));
    }

    @Test
    void aRefusalAfterTheScreenWasLeftIsShownAsAPopupAndTouchesNoModelField() {
        completeAfterLeaving(failure(WalletException.Reason.WRONG_PASSWORD),
                Res.get("wallet.settings.password.error.wrongPassword"));
    }

    // The fields stay disabled until the daemon answers, so no second change can start meanwhile
    @Test
    void aChangeStillRunningWhenTheUserComesBackKeepsTheFormDisabledUntilItEnds() {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        onFx(() -> container.getChildren().clear());

        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));
        assertThat(model.getPasswordChangeRunning().get()).isTrue();
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        verify(walletService, times(1)).changePassword(any(), any());

        onFx(() -> changeResult.complete(null));
        assertThat(model.getPasswordChangeRunning().get()).isFalse();
        assertFormEmpty();
    }

    @Test
    void aChangeWhichEndedWhileTheScreenWasLeftFreesTheFormOnReturn() {
        completeAfterLeaving(null, Res.get("wallet.settings.password.success"));

        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));

        assertThat(model.getPasswordChangeRunning().get()).isFalse();
        fill(CURRENT, NEW, NEW);
        assertThat(model.getPasswordChangeAllowed().get()).isTrue();
    }

    private void completeAfterLeaving(WalletException failure, String expectedPopupMessage) {
        fill(CURRENT, NEW, NEW);
        onFx(() -> controller.onChangePassword());
        onFx(() -> container.getChildren().clear());
        AtomicInteger modelChanges = new AtomicInteger();
        InvalidationListener countChange = observable -> modelChanges.incrementAndGet();
        List<Property<?>> fields = List.of(model.getCurrentPassword(), model.getNewPassword(),
                model.getConfirmPassword(), model.getPasswordChangeRunning(), model.getPasswordChangeStatus());
        onFx(() -> fields.forEach(field -> field.addListener(countChange)));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> {
            if (failure == null) {
                changeResult.complete(null);
            } else {
                changeResult.completeExceptionally(failure);
            }
        });

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(expectedPopupMessage);
        assertThat(modelChanges.get()).isZero();
        onFx(() -> fields.forEach(field -> field.removeListener(countChange)));
    }

    private void fill(String current, String newPassword, String confirm) {
        onFx(() -> {
            model.getCurrentPassword().set(current);
            model.getNewPassword().set(newPassword);
            model.getConfirmPassword().set(confirm);
        });
    }

    private void assertFormEmpty() {
        assertThat(model.getCurrentPassword().get()).isEmpty();
        assertThat(model.getNewPassword().get()).isEmpty();
        assertThat(model.getConfirmPassword().get()).isEmpty();
    }

    private static WalletException failure(WalletException.Reason reason) {
        return new WalletException(reason, "failed", Optional.empty(), null);
    }

    // The popups are windows of their own; their message is a label with the overlay message style
    private static List<String> popupMessages() {
        try {
            return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                    .map(Window::getScene)
                    .filter(Objects::nonNull)
                    .flatMap(scene -> scene.getRoot().lookupAll(".overlay-message").stream())
                    .filter(Label.class::isInstance)
                    .map(node -> ((Label) node).getText())
                    .toList()).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
