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
import bisq.desktop.main.content.wallet.WalletTxListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Date;
import java.util.List;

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
    // no horizontal scroll bar. D10b: the view then grew wider than the tab, so the page scrolled and the export button
    // and the right part of the table were out of view. The wallet tabs show the view in a scroll pane which fits it to
    // its width, as here. Now the view keeps the width of the tab and the table scrolls to its last column.
    @Test
    void aNarrowTabScrollsTheTableToTheLastColumn() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            WalletTxsModel model = new WalletTxsModel();
            // An empty table shows no scroll bar, as there is nothing to scroll to
            model.getListItems().add(new WalletTxListItem(new Transaction("txid", List.of(),
                    List.of(new TransactionOutput(1000, "bcrt1qown", new byte[0], true)), 0, 0,
                    new Date(1_700_000_000_000L), 3, 1000, true)));
            WalletTxsView view = new WalletTxsView(model, mock(WalletTxsController.class));
            ScrollPane scrollPane = new ScrollPane(view.getRoot());
            scrollPane.setFitToWidth(true);
            scrollPane.setFitToHeight(true);
            new Scene(scrollPane, NARROW_TAB_WIDTH, 600);
            scrollPane.applyCss();
            scrollPane.layout();

            TableView<?> table = (TableView<?>) view.getRoot().lookup(".table-view");
            assertThat(view.getRoot().getWidth()).isLessThanOrEqualTo(NARROW_TAB_WIDTH);
            assertThat(table.getColumns()).allSatisfy(column ->
                    assertThat(column.getWidth()).isGreaterThanOrEqualTo(column.getMinWidth()));
            assertThat(table.lookupAll(".scroll-bar").stream()
                    .filter(ScrollBar.class::isInstance)
                    .map(ScrollBar.class::cast)
                    .anyMatch(scrollBar -> scrollBar.getOrientation() == Orientation.HORIZONTAL
                            && scrollBar.isVisible() && scrollBar.getMax() > scrollBar.getMin()))
                    .isTrue();
        });
    }
}
