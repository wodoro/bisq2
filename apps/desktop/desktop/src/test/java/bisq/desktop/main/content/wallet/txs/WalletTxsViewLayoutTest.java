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

package bisq.desktop.main.content.wallet.txs;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class WalletTxsViewLayoutTest {
    private static final double NARROW_TAB_WIDTH = 700;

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

    // D10: in a window narrower than about 1227 px the table cut off its last column, "Broadcast again", and showed
    // no horizontal scroll bar. The wallet tabs show the view in a scroll pane which fits it to its width, as here.
    @Test
    void aNarrowTabScrollsInsteadOfCuttingOffTheLastColumn() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            WalletTxsView view = new WalletTxsView(new WalletTxsModel(), mock(WalletTxsController.class));
            ScrollPane scrollPane = new ScrollPane(view.getRoot());
            scrollPane.setFitToWidth(true);
            scrollPane.setFitToHeight(true);
            new Scene(scrollPane, NARROW_TAB_WIDTH, 600);
            scrollPane.applyCss();
            scrollPane.layout();

            assertThat(view.getRoot().getWidth()).isGreaterThan(NARROW_TAB_WIDTH);
            assertThat(view.getRoot().getWidth() - view.getRoot().getPadding().getLeft()
                    - view.getRoot().getPadding().getRight())
                    .isGreaterThanOrEqualTo(view.minTableWidth());
        });
    }
}
