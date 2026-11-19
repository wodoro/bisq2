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

package bisq.desktop.main.content.mu_sig.offer.draft.components;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

// BU-15: the review header of a crypto market range stacked the two ranges in its one row and showed the price
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigReviewDataDisplayTest {
    private static final double REVIEW_WIDTH = 760;

    @Test
    void aCryptoRangeShowsBothRangesInOneRowWithoutThePrice() {
        assertTheRangeFits(display -> {
        }, "mu-sig-review-header-xmr-range");
    }

    // Ranges with two-digit and three-digit amounts of eight decimals each, as a large XMR trade has (javafx-r2-3)
    @Test
    void aWideCryptoRangeStillFitsTheReviewWidth() {
        assertTheRangeFits(display -> {
            display.setToSendMinAmount("10.00000000");
            display.setToSendMaxOrFixedAmount("99.00000000");
            display.setToReceiveMinAmount("100.00000000");
            display.setToReceiveMaxOrFixedAmount("999.00000000");
        }, "mu-sig-review-header-xmr-wide-range");
    }

    private static void assertTheRangeFits(Consumer<MuSigReviewDataDisplay> amounts, String snapshotName) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigReviewDataDisplay display = header(true);
            amounts.accept(display);
            // The width of the review header in the take and create review (live screenshots: x 80 to 840)
            Stage stage = ViewSnapshots.show(display.getRoot(), "bisq-content-bg", REVIEW_WIDTH, 120);
            ViewSnapshots.writeIfRequested(stage.getScene(), snapshotName);

            assertThat(texts(display)).contains("YOU PAY", "YOU RECEIVE").doesNotContain("PRICE");
            // Each box gets at least its preferred width, so no amount wraps or is cut
            for (Node child : display.getRoot().getChildren()) {
                assertThat(child.getBoundsInParent().getWidth())
                        .as("%s is not narrower than its content", child)
                        .isGreaterThanOrEqualTo(child.prefWidth(-1));
            }
            for (Node child : display.getRoot().getChildren()) {
                assertThat(child.getBoundsInParent().getMaxY())
                        .as("%s ends inside the header row", child)
                        .isLessThanOrEqualTo(display.getRoot().getHeight());
                assertThat(child.getBoundsInParent().getMaxX())
                        .as("%s ends inside the review width", child)
                        .isLessThanOrEqualTo(REVIEW_WIDTH);
            }
            stage.hide();
        });
    }

    @Test
    void aFixedAmountShowsThePrice() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigReviewDataDisplay display = header(false);
            Stage stage = ViewSnapshots.show(display.getRoot(), "bisq-content-bg", REVIEW_WIDTH, 120);

            assertThat(texts(display)).contains("YOU PAY", "YOU RECEIVE", "PRICE");
            stage.hide();
        });
    }

    // A buyer of XMR pays BTC and receives XMR
    private static MuSigReviewDataDisplay header(boolean isRange) {
        MuSigReviewDataDisplay display = new MuSigReviewDataDisplay();
        display.setDirection("BUY MONERO");
        display.setToSendAmountDescription("YOU PAY");
        display.setToSendCode("BTC");
        display.setToSendMinAmount("0.00100000");
        display.setToSendMaxOrFixedAmount("0.01000000");
        display.setToReceiveAmountDescription("YOU RECEIVE");
        display.setToReceiveCode("XMR");
        display.setToReceiveMinAmount("0.30000000");
        display.setToReceiveMaxOrFixedAmount("3.00000000");
        display.setPriceDescription("PRICE");
        display.setPrice("300.00000000");
        display.setPriceCode("XMR/BTC");
        display.setRangeAmount(isRange);
        return display;
    }

    private static List<String> texts(MuSigReviewDataDisplay display) {
        List<String> texts = new ArrayList<>();
        collectTexts(display.getRoot(), texts);
        return texts;
    }

    private static void collectTexts(Node node, List<String> texts) {
        if (node instanceof Text text) {
            texts.add(text.getText());
        } else if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collectTexts(child, texts));
        }
    }
}
