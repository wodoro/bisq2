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

package bisq.desktop.main.content.wallet.receive.address;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// wallet-state.md, Receive address while the wallet recovers, rule 5
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletReceiveAddressControllerTest {
    private static final String ADDRESS = "bcrt1p8wpt9v4frpf3tkn0srd97pksgsxc5hs52lafxwru9kgeephvs7rqjeprhg";

    private final CompletableFuture<ReceiveAddressEntry> address = new CompletableFuture<>();
    private final AtomicReference<Runnable> onRecovering = new AtomicReference<>();
    private WalletService walletService;
    private WalletReceiveAddressController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        // The view's overlay reads whether animations are on
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        walletService = mock(WalletService.class);
        when(walletService.getUnusedAddressWhileRecovering(any())).thenAnswer(invocation -> {
            onRecovering.set(invocation.getArgument(0));
            return address;
        });
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        onFx(() -> {
            controller = new WalletReceiveAddressController(serviceProvider, visible -> {
            }, () -> {
            });
            // The view binds its model once it is in a scene
            stage = new Stage();
            stage.setScene(new Scene(new StackPane(controller.getView().getRoot())));
            stage.show();
        });
    }

    @AfterEach
    void tearDown() {
        onFx(() -> stage.close());
        Transitions.setSettingsService(null);
    }

    @Test
    void aRecoveringWalletShowsThatItSyncsUntilTheAddressComes() {
        WalletReceiveAddressView view = controller.getView();
        onFx(() -> assertThat(view.addressStatusLabel().isVisible()).isFalse());

        onFx(() -> onRecovering.get().run());

        onFx(() -> {
            assertThat(view.addressStatusLabel().isVisible()).isTrue();
            assertThat(view.addressStatusLabel().getText()).isEqualTo(Res.get("wallet.receive.recovering"));
            assertThat(view.addressStatusLabel().getStyleClass()).as("the address still comes")
                    .contains("bisq-text-yellow").doesNotContain("bisq-text-error");
            assertThat(view.addressActions().isDisabled()).as("no address to copy, show or replace").isTrue();
            assertThat(view.copyAction().isVisible()).as("no active looking icon without an address").isFalse();
            assertThat(view.addNoteAction().isVisible()).as("no note without an address").isFalse();
            assertThat(view.confirmationInfoLabel().isVisible()).as("no payment to an address yet").isFalse();
        });

        onFx(() -> address.complete(new ReceiveAddressEntry(ADDRESS)));

        onFx(() -> {
            assertThat(controller.getReceiveAddress().get()).isEqualTo(ADDRESS);
            assertThat(view.addressStatusLabel().isVisible()).isFalse();
            assertThat(view.addressActions().isDisabled()).isFalse();
            assertThat(view.copyAction().isVisible()).isTrue();
            assertThat(view.addNoteAction().isVisible()).isTrue();
            assertThat(view.confirmationInfoLabel().isVisible()).isTrue();
        });
    }

    @Test
    void aWalletWithoutAChainSourceShowsItsOwnText() {
        onFx(() -> address.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "GetUnusedAddress failed", Optional.of("start musigd with --wallet-peer"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.ILLEGAL_STATE))));

        WalletReceiveAddressView view = controller.getView();
        onFx(() -> {
            assertThat(view.addressStatusLabel().isVisible()).isTrue();
            assertThat(view.addressStatusLabel().getText()).isEqualTo(Res.get("wallet.receive.noChainSource"));
            assertThat(view.addressStatusLabel().getStyleClass()).as("no address comes")
                    .contains("bisq-text-error").doesNotContain("bisq-text-yellow");
            assertThat(view.addressActions().isDisabled()).isTrue();
            assertThat(controller.getReceiveAddress().get()).isNull();
        });
    }

    // A wallet which refuses at once calls back before getUnusedAddressWhileRecovering returns
    @Test
    void aRefusalBeforeTheRequestReturnedShowsThatTheWalletSyncs() {
        WalletService walletService = mock(WalletService.class);
        when(walletService.getUnusedAddressWhileRecovering(any())).thenAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return new CompletableFuture<ReceiveAddressEntry>();
        });
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        AtomicReference<WalletReceiveAddressController> refusedAtOnce = new AtomicReference<>();
        onFx(() -> {
            refusedAtOnce.set(new WalletReceiveAddressController(serviceProvider, visible -> {
            }, () -> {
            }));
            stage.setScene(new Scene(new StackPane(refusedAtOnce.get().getView().getRoot())));
        });

        onFx(() -> assertThat(refusedAtOnce.get().getView().addressStatusLabel().getText())
                .isEqualTo(Res.get("wallet.receive.recovering")));
    }

    @Test
    void closingTheScreenCancelsTheRequest() {
        onFx(() -> onRecovering.get().run());

        onFx(() -> controller.reset());

        assertThat(address.isCancelled()).isTrue();
        onFx(() -> assertThat(controller.getView().addressStatusLabel().isVisible()).isFalse());

        // A retry which was already under way still calls back after the cancel
        onFx(() -> onRecovering.get().run());

        onFx(() -> assertThat(controller.getView().addressStatusLabel().isVisible()).isFalse());
    }

    // The cancel completes the request, and that completion is not a failure to show
    @Test
    void leavingTheScreenCancelsTheRequest() {
        onFx(() -> controller.onDeactivate());

        assertThat(address.isCancelled()).isTrue();
        onFx(() -> assertThat(controller.getView().addressStatusLabel().isVisible()).isFalse());
    }

    // The service asks no more after such a failure, so the screen must not keep promising an address
    @Test
    void anotherFailureSaysThatNoAddressComesAndHowToTryAgain() {
        onFx(() -> onRecovering.get().run());

        onFx(() -> address.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "GetUnusedAddress failed", Optional.of("the wallet store could not be written"), null,
                Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED), Optional.of(MusigdReason.STORE_FAILURE))));

        WalletReceiveAddressView view = controller.getView();
        onFx(() -> {
            assertThat(view.addressStatusLabel().isVisible()).isTrue();
            assertThat(view.addressStatusLabel().getText()).isEqualTo(Res.get("wallet.receive.noAddress"));
            assertThat(view.addressStatusLabel().getStyleClass()).as("no address comes")
                    .contains("bisq-text-error").doesNotContain("bisq-text-yellow");
            assertThat(view.addressActions().isDisabled()).isTrue();
            assertThat(view.copyAction().isVisible()).isFalse();
            assertThat(view.tryAgainAction().isVisible()).as("the screen offers to ask again").isTrue();
        });
    }

    // A transient failure, such as a restart of the daemon during a long scan, ends the request. The user asks again
    // in place instead of closing and opening the window
    @Test
    void tryAgainAfterAnotherFailureStartsANewRequest() {
        onFx(() -> address.completeExceptionally(storeFailure()));
        CompletableFuture<ReceiveAddressEntry> second = new CompletableFuture<>();
        AtomicInteger requests = new AtomicInteger();
        when(walletService.getUnusedAddressWhileRecovering(any())).thenAnswer(invocation -> {
            requests.incrementAndGet();
            onRecovering.set(invocation.getArgument(0));
            return second;
        });

        WalletReceiveAddressView view = controller.getView();
        onFx(() -> view.tryAgainAction().fire());

        assertThat(requests.get()).isEqualTo(1);
        onFx(() -> {
            assertThat(view.addressStatusLabel().isVisible()).as("the failure no longer holds").isFalse();
            assertThat(view.tryAgainAction().isVisible()).as("a request runs").isFalse();
        });

        onFx(() -> onRecovering.get().run());

        onFx(() -> {
            assertThat(view.addressStatusLabel().getText()).isEqualTo(Res.get("wallet.receive.recovering"));
            assertThat(view.tryAgainAction().isVisible()).isFalse();
        });

        onFx(() -> second.complete(new ReceiveAddressEntry(ADDRESS)));

        onFx(() -> {
            assertThat(controller.getReceiveAddress().get()).isEqualTo(ADDRESS);
            assertThat(view.tryAgainAction().isVisible()).isFalse();
        });
    }

    // Asking again does not help a daemon without a wallet peer, and while the wallet recovers the screen asks by itself
    @Test
    void noTryAgainWhileTheWalletRecoversOrWithoutAChainSource() {
        WalletReceiveAddressView view = controller.getView();
        onFx(() -> assertThat(view.tryAgainAction().isVisible()).isFalse());

        onFx(() -> onRecovering.get().run());
        onFx(() -> assertThat(view.tryAgainAction().isVisible()).isFalse());

        onFx(() -> address.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "GetUnusedAddress failed", Optional.of("start musigd with --wallet-peer"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.ILLEGAL_STATE))));
        onFx(() -> {
            assertThat(view.addressStatusLabel().getText()).isEqualTo(Res.get("wallet.receive.noChainSource"));
            assertThat(view.tryAgainAction().isVisible()).isFalse();
        });
    }

    @Test
    void closingTheScreenHidesTryAgain() {
        onFx(() -> address.completeExceptionally(storeFailure()));
        WalletReceiveAddressView view = controller.getView();
        onFx(() -> assertThat(view.tryAgainAction().isVisible()).isTrue());

        onFx(() -> controller.reset());

        onFx(() -> assertThat(view.tryAgainAction().isVisible()).isFalse());
    }

    // Back from the QR code step the screen is shown again; it keeps the address, which can be a new one the user
    // created, and asks for none
    @Test
    void aScreenShownAgainWithItsAddressAsksForNoOther() {
        onFx(() -> address.complete(new ReceiveAddressEntry(ADDRESS)));
        AtomicInteger requests = new AtomicInteger();
        when(walletService.getUnusedAddressWhileRecovering(any())).thenAnswer(invocation -> {
            requests.incrementAndGet();
            return new CompletableFuture<ReceiveAddressEntry>();
        });

        onFx(() -> {
            controller.onDeactivate();
            controller.onActivate();
        });

        assertThat(requests.get()).isZero();
        onFx(() -> assertThat(controller.getReceiveAddress().get()).isEqualTo(ADDRESS));
    }

    // A screen left without an address and shown again asks again; the callbacks of the cancelled request change
    // nothing
    @Test
    void aScreenShownAgainWithoutAnAddressAsksAgain() {
        AtomicReference<Runnable> firstOnRecovering = new AtomicReference<>(onRecovering.get());
        CompletableFuture<ReceiveAddressEntry> second = new CompletableFuture<>();
        when(walletService.getUnusedAddressWhileRecovering(any())).thenAnswer(invocation -> {
            onRecovering.set(invocation.getArgument(0));
            return second;
        });

        onFx(() -> {
            controller.onDeactivate();
            controller.onActivate();
        });
        assertThat(address.isCancelled()).isTrue();
        onFx(() -> firstOnRecovering.get().run());

        WalletReceiveAddressView view = controller.getView();
        onFx(() -> {
            assertThat(view.addressStatusLabel().isVisible()).isFalse();
            assertThat(controller.getReceiveAddress().get()).isNull();
        });

        onFx(() -> second.complete(new ReceiveAddressEntry(ADDRESS)));

        onFx(() -> assertThat(controller.getReceiveAddress().get()).isEqualTo(ADDRESS));
    }

    // One request per screen also when it is activated again without having been left: the older request would
    // otherwise keep asking until the wallet recovers, with no callback that reaches the screen
    @Test
    void aSecondRequestCancelsTheOlderOne() {
        CompletableFuture<ReceiveAddressEntry> second = new CompletableFuture<>();
        when(walletService.getUnusedAddressWhileRecovering(any())).thenReturn(second);

        onFx(() -> controller.onActivate());

        assertThat(address.isCancelled()).isTrue();
        onFx(() -> second.complete(new ReceiveAddressEntry(ADDRESS)));
        onFx(() -> assertThat(controller.getReceiveAddress().get()).isEqualTo(ADDRESS));
    }

    private static WalletException storeFailure() {
        return new WalletException(WalletException.Reason.DAEMON_ERROR, "GetUnusedAddress failed",
                Optional.of("the wallet store could not be written"), null, Optional.empty(),
                Optional.of(MusigdOutcome.MAYBE_APPLIED), Optional.of(MusigdReason.STORE_FAILURE));
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
