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

package bisq.desktop.main.content.wallet.dashboard;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// wallet-state.md, Receive address while the wallet recovers, rule 7
@ExtendWith(JavaFxToolkitExtension.class)
class WalletDashboardViewTest {
    private WalletDashboardModel model;
    private WalletDashboardView view;
    private Stage stage;

    @BeforeEach
    void setUp() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            model = new WalletDashboardModel();
            view = new WalletDashboardView(model, mock(WalletDashboardController.class));
            stage = new Stage();
            // Smaller than the headless screen, which the dashboard's own size exceeds
            stage.setScene(new Scene(new StackPane(view.getRoot()), 800, 600));
            stage.show();
        });
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> stage.close());
    }

    @Test
    void theDashboardSaysWhileTheWalletSyncs() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.syncingInfo().isVisible()).isFalse();
            assertThat(view.syncingInfo().isManaged()).isFalse();

            model.getWalletSyncing().set(true);

            assertThat(view.syncingInfo().isVisible()).isTrue();
            assertThat(view.syncingInfo().isManaged()).isTrue();
            assertThat(view.syncingText().getText()).isEqualTo(Res.get("wallet.dashboard.syncing"));

            model.getWalletSyncing().set(false);

            assertThat(view.syncingInfo().isVisible()).isFalse();
        });
    }
}
