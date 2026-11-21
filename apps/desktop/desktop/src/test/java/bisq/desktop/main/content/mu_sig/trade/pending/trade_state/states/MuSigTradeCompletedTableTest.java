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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BU-42: the completed trade table had its trade fee row commented out
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradeCompletedTableTest {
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
    void theTableShowsTheOwnTradeFee() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            // The waiting animation needs the window of its scene, so the table is added to a shown window
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 520);
            MuSigTradeCompletedTable table = new MuSigTradeCompletedTable();
            ((StackPane) stage.getScene().getRoot()).getChildren().add(table);
            table.initialize(new Market("BTC", "EUR", "Bitcoin", "Euro"),
                    new UserProfileDisplay(),
                    true,
                    "0.01000000",
                    "350.00",
                    "SEPA",
                    "c92b6576",
                    Res.get("muSig.tradeFee.none"),
                    "Nov 14, 2023, 10:13 PM",
                    "2 hours",
                    "35000.00",
                    "BTC/EUR",
                    Optional.empty());
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-trade-completed-table");

            List<String> texts = new ArrayList<>();
            collectTexts(table, texts);
            assertThat(texts).containsSubsequence(Res.get("muSig.trade.completed.body.tradeFee"),
                    Res.get("muSig.tradeFee.none"));
            table.dispose();
            stage.hide();
        });
    }

    // warning-path.md rule 18: a trade which closed on the Warning path did not complete as agreed, so it gets no
    // congratulation, and the buyer is not told "I paid" for a payment which the trade did not settle
    @Test
    void aTradeWhichDidNotCompleteAsAgreedShowsTheAgreedAmountsWithoutCongratulation() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 520);
            MuSigTradeCompletedTable table = new MuSigTradeCompletedTable();
            ((StackPane) stage.getScene().getRoot()).getChildren().add(table);
            table.initialize(new Market("BTC", "EUR", "Bitcoin", "Euro"),
                    new UserProfileDisplay(),
                    true,
                    "0.01000000",
                    "350.00",
                    "SEPA",
                    "c92b6576",
                    Res.get("muSig.tradeFee.none"),
                    "Nov 14, 2023, 10:13 PM",
                    "2 hours",
                    "35000.00",
                    "BTC/EUR",
                    Optional.empty());
            String bought = Res.get("muSig.trade.completed.header.myDirection.buyer").toUpperCase();
            String paid = Res.get("muSig.trade.completed.header.myOutcome.buyer").toUpperCase();
            String agreedBtc = Res.get("muSig.trade.completed.header.agreed.btc").toUpperCase();
            String agreedAmount = Res.get("muSig.trade.completed.header.agreed.nonBtc").toUpperCase();
            assertThat(table.isCongratulationVisible()).isTrue();
            assertThat(texts(table)).containsSubsequence(bought, paid).doesNotContain(agreedBtc, agreedAmount);

            table.setCompletedAsAgreed(false);
            assertThat(table.isCongratulationVisible()).isFalse();
            assertThat(texts(table)).containsSubsequence(agreedBtc, agreedAmount).doesNotContain(bought, paid);

            table.setCompletedAsAgreed(true);
            assertThat(table.isCongratulationVisible()).isTrue();
            assertThat(texts(table)).containsSubsequence(bought, paid);
            table.dispose();
            stage.hide();
        });
    }

    private static List<String> texts(Node node) {
        List<String> texts = new ArrayList<>();
        collectTexts(node, texts);
        return texts;
    }

    private static void collectTexts(Node node, List<String> texts) {
        if (node instanceof Labeled labeled) {
            texts.add(labeled.getText());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collectTexts(child, texts));
        }
    }
}
