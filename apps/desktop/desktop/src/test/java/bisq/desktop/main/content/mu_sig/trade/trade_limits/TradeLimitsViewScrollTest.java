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

package bisq.desktop.main.content.mu_sig.trade.trade_limits;

import bisq.common.observable.Observable;
import bisq.desktop.CssConfig;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.View;
import bisq.desktop.main.content.mu_sig.trade.trade_limits.algorithm.MuSigTradeLimitsAlgorithmController;
import bisq.desktop.main.content.mu_sig.trade.trade_limits.overview.TradeLimitsOverviewController;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The overview is taller than the overlay. When the overlay window is shown, or another tab leads back to the
 * overview, the scene focuses its Next button at the bottom; the page must still open at its top, where its headline
 * is. The view is shown as the overlay shows it: in a window which exists before the page is set, and is shown after.
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class TradeLimitsViewScrollTest {
    private TradeLimitsModel model;
    private TradeLimitsView view;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                stage.getScene().setRoot(new StackPane());
                stage.close();
            });
        }
        WaitForAsyncUtils.waitForFxEvents();
        Transitions.setSettingsService(null);
    }

    @Test
    void theOverviewOpensAtItsTop() throws TimeoutException {
        View<?, ?, ?> overview = page(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Host host = new Host();
            model = host.model();
            view = host.getView();
            Scene scene = new Scene(new StackPane(view.getRoot()), OverlayModel.WIDTH + 60, OverlayModel.HEIGHT + 140);
            CssConfig.addAllCss(scene);
            stage = new Stage();
            stage.setScene(scene);
            model.getView().set(overview);
            stage.show();
        });

        awaitFocusOnThePage();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            ScrollPane scrollPane = view.getScrollPane();
            assertThat(overview.getRoot().getLayoutBounds().getHeight())
                    .isGreaterThan(scrollPane.getViewportBounds().getHeight());
            assertThat(scrollPane.getVvalue()).isEqualTo(0);
            // Not the Next button below the fold
            assertThat(stage.getScene().getFocusOwner()).isSameAs(overview.getRoot());
        });
    }

    // A focus move by the user, from one node of the page to another, keeps the scroll position
    @Test
    void aFocusMoveOnThePageKeepsTheScrollPosition() throws TimeoutException {
        theOverviewOpensAtItsTop();
        Node nextButton = onFx(() -> view.getScrollPane().getContent().lookup(".button"));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            view.getScrollPane().setVvalue(1);
            nextButton.requestFocus();
        });
        WaitForAsyncUtils.waitForFxEvents();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(stage.getScene().getFocusOwner()).isSameAs(nextButton);
            assertThat(view.getScrollPane().getVvalue()).isEqualTo(1);
        });
    }

    @Test
    void theOverviewOpensAtItsTopAfterAnotherTab() throws TimeoutException {
        theOverviewOpensAtItsTop();
        View<?, ?, ?> algorithm = page(false);
        View<?, ?, ?> overview = page(true);

        JavaFxToolkitExtension.runOnFxThread(() -> model.getView().set(algorithm));
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> view.getScrollPane().getContent() == algorithm.getRoot());
        JavaFxToolkitExtension.runOnFxThread(() -> model.getView().set(overview));
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> view.getScrollPane().getContent() == overview.getRoot());
        awaitFocusOnThePage();

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(view.getScrollPane().getVvalue()).isEqualTo(0));
    }

    // The real controller and view; the test sets the pages itself instead of the app's navigation
    private static final class Host extends TradeLimitsController {
        Host() {
            super(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
        }

        TradeLimitsModel model() {
            return model;
        }

        @Override
        public void onActivateInternal() {
        }

        @Override
        public void onDeactivateInternal() {
        }
    }

    private static View<?, ?, ?> page(boolean overview) {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        View<?, ?, ?>[] page = new View<?, ?, ?>[1];
        JavaFxToolkitExtension.runOnFxThread(() -> page[0] = overview
                ? new TradeLimitsOverviewController(serviceProvider).getView()
                : new MuSigTradeLimitsAlgorithmController(serviceProvider).getView());
        return page[0];
    }

    private static <T> T onFx(Supplier<T> supplier) {
        List<T> result = new ArrayList<>(1);
        JavaFxToolkitExtension.runOnFxThread(() -> result.add(supplier.get()));
        return result.get(0);
    }

    // The scene gives the focus at a pulse; the reset runs after it
    private void awaitFocusOnThePage() throws TimeoutException {
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> isOnThePage(stage.getScene().getFocusOwner()));
        WaitForAsyncUtils.waitForFxEvents();
    }

    private boolean isOnThePage(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (current == view.getScrollPane().getContent()) {
                return true;
            }
        }
        return false;
    }
}
