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

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// RW-26: the receive screen says when a payment to the address shows in the wallet
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletReceiveAddressViewTest {
    // The content area of the receive overlay (OverlayModel 920x550)
    private static final double WIDTH = 920;
    private static final double HEIGHT = 450;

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
            JavaFxToolkitExtension.runOnFxThread(stage::hide);
        }
        Transitions.setSettingsService(null);
    }

    @Test
    void theConfirmationInfoIsShownInFullUnderTheAddress() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            WalletReceiveAddressModel model = new WalletReceiveAddressModel();
            WalletReceiveAddressView view = new WalletReceiveAddressView(model, mock(WalletReceiveAddressController.class));
            stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", WIDTH, HEIGHT);

            assertThat(view.confirmationInfoLabel().getText())
                    .isEqualTo(Res.get("wallet.receive.confirmationInfo"));
            assertThat(view.confirmationInfoLabel().isVisible()).isTrue();
            assertThat(view.confirmationInfoLabel().getScene()).isSameAs(stage.getScene());
            assertThat(ViewSnapshots.isShownInFull(view.confirmationInfoLabel())).isTrue();
            assertThat(ViewSnapshots.isInside(view.confirmationInfoLabel(), stage.getScene())).isTrue();
        });
    }
}
