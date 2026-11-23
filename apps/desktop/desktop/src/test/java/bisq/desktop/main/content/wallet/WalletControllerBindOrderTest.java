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

package bisq.desktop.main.content.wallet;

import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.NavigationTestHost;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static bisq.desktop.main.content.wallet.WalletViewTestSupport.mockController;
import static bisq.desktop.main.content.wallet.WalletViewTestSupport.modelOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BI-12: the service writes the state first and the flag last, from its own threads. The controller subscribes to the
 * two one after the other on the JavaFX thread, so the service can write both between the two subscriptions, or before
 * them. These tests run the service's writes exactly there and check that the model never holds the initial NOT_SET_UP
 * as a known state of a wallet which exists, so no reader of the model, the wallet page included, can take it for an
 * answer.
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletControllerBindOrderTest {
    private final HookedObservable<WalletService.State> state = new HookedObservable<>(WalletService.State.NOT_SET_UP);
    private final HookedObservable<Boolean> stateKnown = new HookedObservable<>(false);
    // Runs once, after the first addObserver call on either observable returned
    private final AtomicBoolean hookPending = new AtomicBoolean(true);
    private Runnable betweenTheBinds = () -> {
    };
    private WalletService walletService;
    private NavigationTestHost overlay;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        walletService = mock(WalletService.class);
        when(walletService.getState()).thenReturn(state);
        when(walletService.getStateKnown()).thenReturn(stateKnown);
        // As WalletService.getKnownState, which reads both under the lock of their writes; here one writer thread has
        // finished before each read
        when(walletService.getKnownState()).thenAnswer(invocation -> stateKnown.get()
                ? Optional.of(state.get())
                : Optional.empty());
        overlay = NavigationTestHost.register(NavigationTarget.OVERLAY);
    }

    @AfterEach
    void tearDown() {
        overlay.close();
        Transitions.setSettingsService(null);
    }

    @Test
    void anAnswerBetweenTheBindsNeverShowsTheSetupPageOfARecordedWallet() {
        betweenTheBinds = () -> writeFromTheService(WalletService.State.LOCKED);

        List<Optional<WalletService.State>> values = bindAndAttach();

        assertThat(values).doesNotContain(Optional.of(WalletService.State.NOT_SET_UP));
        assertThat(values.get(values.size() - 1)).isEqualTo(Optional.of(WalletService.State.LOCKED));
        assertThat(overlay.received()).doesNotContain(NavigationTarget.SETUP_WALLET);
    }

    // The common path: the service knows its state before the wallet page opens for the first time
    @Test
    void aStateKnownBeforeTheBindsNeverShowsTheSetupPageOfARecordedWallet() {
        writeFromTheService(WalletService.State.LOCKED);

        List<Optional<WalletService.State>> values = bindAndAttach();

        assertThat(values).doesNotContain(Optional.of(WalletService.State.NOT_SET_UP));
        assertThat(values.get(values.size() - 1)).isEqualTo(Optional.of(WalletService.State.LOCKED));
        assertThat(overlay.received()).doesNotContain(NavigationTarget.SETUP_WALLET);
    }

    @Test
    void aFreshInstallAnswerBetweenTheBindsShowsTheSetupPageOnce() {
        betweenTheBinds = () -> writeFromTheService(WalletService.State.NOT_SET_UP);

        List<Optional<WalletService.State>> values = bindAndAttach();

        assertThat(values.get(values.size() - 1)).isEqualTo(Optional.of(WalletService.State.NOT_SET_UP));
        assertThat(overlay.received()).containsExactly(NavigationTarget.SETUP_WALLET);
    }

    // The binds and the attach of the view run in one JavaFX task, as when the wallet page opens; the queued updates
    // run after it. A listener on the model before the binds sees every value which the model ever holds.
    private List<Optional<WalletService.State>> bindAndAttach() {
        List<Optional<WalletService.State>> values = new CopyOnWriteArrayList<>();
        Stage[] stage = new Stage[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            WalletController controller = new WalletController(serviceProvider());
            WalletModel model = modelOf(controller);
            model.getKnownWalletState().addListener((observable, oldValue, newValue) -> values.add(newValue));
            values.add(model.getKnownWalletState().get());

            controller.bindWalletState(walletService);

            WalletView view = new WalletView(model, mockController(model));
            stage[0] = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 1247, 813);
        });
        JavaFxToolkitExtension.runOnFxThread(() -> stage[0].hide());
        return values;
    }

    // As WalletService.setState: the state first, the flag last, on a thread of the service
    private void writeFromTheService(WalletService.State answer) {
        Thread writer = new Thread(() -> {
            state.set(answer);
            stateKnown.set(true);
        });
        writer.start();
        try {
            writer.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private ServiceProvider serviceProvider() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        return serviceProvider;
    }

    private class HookedObservable<T> extends Observable<T> {
        HookedObservable(T value) {
            super(value);
        }

        @Override
        public Pin addObserver(Consumer<T> observer) {
            Pin pin = super.addObserver(observer);
            if (hookPending.compareAndSet(true, false)) {
                betweenTheBinds.run();
            }
            return pin;
        }
    }
}
