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
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import javafx.scene.Node;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The UI harness (RestoreWalletPopupAutomationBinder in desktop-ui-harness-app) has no i18n on its classpath and finds
 * the restore form by its structure. This test keeps that structure in the gated tests: a change of the form must
 * change the binder too.
 */
@ExtendWith(JavaFxToolkitExtension.class)
class RestoreWalletPopupLayoutTest {
    // The overlay reads the animation setting when it is built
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

    @Test
    void theFormHoldsOneSeedWordsAreaAndTwoPasswordFieldsAsDirectChildren() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            RestoreWalletPopup popup = new RestoreWalletPopup(mock(WalletService.class), () -> {
            });
            List<Node> children = popup.content().getChildren();

            assertThat(children).filteredOn(MaterialTextArea.class::isInstance).hasSize(1);
            assertThat(children).filteredOn(MaterialPasswordField.class::isInstance).hasSize(2);
            // The seed words come before the password and its confirmation
            int seedWords = indexOf(children, MaterialTextArea.class);
            int password = indexOf(children, MaterialPasswordField.class);
            assertThat(seedWords).isLessThan(password);
        });
    }

    private static int indexOf(List<Node> children, Class<?> type) {
        for (int i = 0; i < children.size(); i++) {
            if (type.isInstance(children.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
