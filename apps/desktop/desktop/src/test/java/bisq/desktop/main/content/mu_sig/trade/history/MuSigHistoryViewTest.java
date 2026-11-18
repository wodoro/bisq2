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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import javafx.scene.control.Label;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigHistoryViewTest {
    // The tab showed the class name of the view to every user with MuSig activated
    @Test
    void theHistoryTabShowsThatTheHistoryIsNotAvailableYet() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryView view = new MuSigHistoryView(new MuSigHistoryModel(), mock(MuSigHistoryController.class));

            assertThat(view.getRoot().lookupAll(".label"))
                    .filteredOn(Label.class::isInstance)
                    .map(node -> ((Label) node).getText())
                    .contains(Res.get("muSig.trade.history.notAvailable"))
                    .doesNotContain(MuSigHistoryView.class.getSimpleName());
        });
    }
}
