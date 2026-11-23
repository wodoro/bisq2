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
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import javafx.scene.Node;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static bisq.desktop.main.content.wallet.WalletViewTestSupport.mockController;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The locked, unavailable and missing wallet pages need a wallet record or a daemon answer, and the checking page
 * shows only until the first answer, so the UI harness cannot show them with the mock wallet. This test lays them out
 * at the content size of a 1440x900 and of a 1024x640 window and checks that every control is shown in full.
 */
@ExtendWith(JavaFxToolkitExtension.class)
class WalletStatePagesLayoutTest {
    // Window size minus the left navigation and the top bar
    private static final double[][] CONTENT_SIZES = {{1247, 813}, {831, 553}};

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @ParameterizedTest
    @EnumSource(value = WalletService.State.class, names = {"LOCKED", "UNAVAILABLE", "MISSING"})
    void everyControlOfTheStatePageIsShownInFull(WalletService.State state) {
        for (double[] size : CONTENT_SIZES) {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                WalletModel model = new WalletModel();
                model.getKnownWalletState().set(Optional.of(state));
                WalletView view = new WalletView(model, mockController(model));
                Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", size[0], size[1]);
                try {
                    List<Node> controls = controls(view);
                    assertThat(controls).isNotEmpty();
                    for (Node control : controls) {
                        assertThat(ViewSnapshots.isInside(control, stage.getScene()))
                                .as("%s inside the window at %s", control, (int) size[0])
                                .isTrue();
                        if (control instanceof Labeled labeled && !labeled.isWrapText()) {
                            assertThat(ViewSnapshots.isShownInFull(labeled))
                                    .as("%s not cut at %s", labeled.getText(), (int) size[0])
                                    .isTrue();
                        }
                    }
                    ViewSnapshots.writeIfRequested(stage.getScene(),
                            "wallet-" + state.name().toLowerCase(Locale.ROOT) + "-" + (int) size[0]);
                } finally {
                    stage.hide();
                }
            });
        }
    }

    // BI-12: the page shown until the first answer of the daemon
    @Test
    void theCheckingPageIsShownInFull() {
        for (double[] size : CONTENT_SIZES) {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                WalletModel model = new WalletModel();
                WalletView view = new WalletView(model, mockController(model));
                Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", size[0], size[1]);
                try {
                    Labeled headline = (Labeled) view.checkingHeadline().orElseThrow();
                    assertThat(headline.getScene()).isSameAs(stage.getScene());
                    List<Node> labels = view.getRoot().lookupAll(".label").stream().filter(Node::isVisible).toList();
                    assertThat(labels).contains(headline);
                    for (Node label : labels) {
                        assertThat(ViewSnapshots.isInside(label, stage.getScene()))
                                .as("%s inside the window at %s", label, (int) size[0])
                                .isTrue();
                        assertThat(ViewSnapshots.isShownInFull((Labeled) label))
                                .as("%s not cut at %s", ((Labeled) label).getText(), (int) size[0])
                                .isTrue();
                    }
                    ViewSnapshots.writeIfRequested(stage.getScene(), "wallet-checking-" + (int) size[0]);
                } finally {
                    stage.hide();
                }
            });
        }
    }

    private static List<Node> controls(WalletView view) {
        List<Node> controls = new ArrayList<>(view.getRoot().lookupAll(".label"));
        controls.addAll(view.getRoot().lookupAll(".button"));
        view.unlockPasswordInput().map(TextInputControl.class::cast).ifPresent(controls::add);
        return controls.stream().filter(Node::isVisible).toList();
    }
}
