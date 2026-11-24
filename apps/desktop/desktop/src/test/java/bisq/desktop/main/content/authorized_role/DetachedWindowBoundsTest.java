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
package bisq.desktop.main.content.authorized_role;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(JavaFxToolkitExtension.class)
class DetachedWindowBoundsTest {
    private static final Rectangle2D LARGE_SCREEN = new Rectangle2D(0, 0, 2560, 1440);

    @Test
    void aWindowWhichFitsStaysAtItsAnchor() {
        assertThat(DetachedWindowBounds.fit(new Point2D(700, 300), LARGE_SCREEN))
                .isEqualTo(new Rectangle2D(700, 300, 1100, 700));
    }

    @Test
    void aWindowBeyondTheRightEdgeMovesLeft() {
        assertThat(DetachedWindowBounds.fit(new Point2D(1290, 95), new Rectangle2D(0, 0, 1440, 900)))
                .isEqualTo(new Rectangle2D(340, 95, 1100, 700));
    }

    @Test
    void aWindowBeyondTheBottomEdgeMovesUp() {
        assertThat(DetachedWindowBounds.fit(new Point2D(700, 1200), LARGE_SCREEN))
                .isEqualTo(new Rectangle2D(700, 740, 1100, 700));
    }

    // The header is scrolled out of view above, or the app window is partly outside the screen
    @Test
    void anAnchorBeforeTheScreenMovesIntoIt() {
        assertThat(DetachedWindowBounds.fit(new Point2D(-60, -200), new Rectangle2D(0, 25, 2560, 1415)))
                .isEqualTo(new Rectangle2D(0, 25, 1100, 700));
    }

    @ParameterizedTest
    @CsvSource({"500, 0, 2560, 600", "629.4, 0, 2560, 630", "629, 16, 2560, 645", "700, 16, 640, 640"})
    void theMinWidthIsTheOneOfTheHeader(double headerMinWidth, double frameWidth, double screenWidth, double minWidth) {
        assertThat(DetachedWindowBounds.findMinWidth(headerMinWidth, frameWidth, screenWidth)).isEqualTo(minWidth);
    }

    @Test
    void aWindowLargerThanTheScreenShrinks() {
        assertThat(DetachedWindowBounds.fit(new Point2D(300, 200), new Rectangle2D(0, 25, 1024, 675)))
                .isEqualTo(new Rectangle2D(0, 25, 1024, 675));
    }

    // The bounds of a scaled screen are fractions: its right edge minus its width can be less than its left edge
    @Test
    void aWindowAsWideAsAScaledScreenStartsAtItsLeftEdge() {
        Rectangle2D scaledScreen = new Rectangle2D(-327.68, 0, 877.23, 1000);
        assertThat(scaledScreen.getMaxX() - scaledScreen.getWidth()).isLessThan(scaledScreen.getMinX());

        assertThat(DetachedWindowBounds.fit(new Point2D(-327.68 + 100, 100), scaledScreen).getMinX())
                .isEqualTo(-327.68);
    }

    @Test
    void aWindowOnASecondScreenLeftOfThePrimaryOneStaysThere() {
        Rectangle2D leftScreen = new Rectangle2D(-1920, 0, 1920, 1080);

        assertThat(find(new Point2D(-500, 100), new Rectangle2D(-1500, 0, 1400, 900), LARGE_SCREEN, leftScreen))
                .isEqualTo(new Rectangle2D(-1100, 100, 1100, 700));
    }

    @Test
    void aWindowAcrossTwoScreensOpensOnTheScreenOfItsAnchor() {
        Rectangle2D rightScreen = new Rectangle2D(2560, 0, 1920, 1080);
        // Most of the app window is on the right screen
        Rectangle2D appWindow = new Rectangle2D(2400, 100, 1400, 900);

        assertThat(find(new Point2D(2500, 400), appWindow, LARGE_SCREEN, rightScreen))
                .isEqualTo(new Rectangle2D(1460, 400, 1100, 700));
        assertThat(find(new Point2D(2600, 400), appWindow, LARGE_SCREEN, rightScreen))
                .isEqualTo(new Rectangle2D(2600, 380, 1100, 700));
    }

    // The app window is partly below the screen, and the anchor with it
    @Test
    void anAnchorOutsideOfAllScreensUsesTheScreenWithMostOfTheAppWindow() {
        Rectangle2D rightScreen = new Rectangle2D(2560, 0, 1920, 1080);
        Rectangle2D appWindow = new Rectangle2D(2400, 600, 1400, 900);

        assertThat(find(new Point2D(2700, 1450), appWindow, LARGE_SCREEN, rightScreen))
                .isEqualTo(new Rectangle2D(2700, 380, 1100, 700));
    }

    @Test
    void anAppWindowOutsideOfAllScreensUsesThePrimaryScreen() {
        assertThat(DetachedWindowBounds.find(new Point2D(5000, 5000),
                new Rectangle2D(5000, 5000, 1400, 900),
                List.of(new Rectangle2D(-1920, 0, 1920, 1080), LARGE_SCREEN),
                Optional.of(LARGE_SCREEN)))
                .isEqualTo(new Rectangle2D(1460, 740, 1100, 700));
    }

    @Test
    void withoutAScreenTheWindowOpensAtItsAnchor() {
        assertThat(DetachedWindowBounds.find(new Point2D(1290, 95),
                new Rectangle2D(0, 0, 1400, 900),
                List.of(),
                Optional.empty()))
                .isEqualTo(new Rectangle2D(1290, 95, 1100, 700));
    }

    @ParameterizedTest
    @CsvSource({"50.4, 30.4", "600, 500"})
    void theWindowOpensAtTheHeaderOfItsCaseInsideTheScreen(double headerX, double headerY) {
        Region header = new Region();
        header.setPrefSize(200, 60);
        header.relocate(headerX, headerY);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            Stage appWindow = ViewSnapshots.show(new Pane(header), "bisq-content-bg", 900, 600);
            appWindow.setX(screen.getMinX() + 20);
            appWindow.setY(screen.getMinY() + 10);
            Point2D position = header.localToScreen(0, 0);
            Stage window = new Stage();

            DetachedWindowBounds.apply(window, header);

            assertThat(window.getX()).isEqualTo(Math.min(Math.round(position.getX()), screen.getMaxX() - 1100));
            assertThat(window.getY()).isEqualTo(Math.min(Math.round(position.getY()), screen.getMaxY() - 700));
            assertThat(window.getWidth()).isEqualTo(1100);
            assertThat(window.getHeight()).isEqualTo(700);
            assertThat(window.getMinWidth()).isEqualTo(600);
            assertThat(window.getMinHeight()).isEqualTo(400);
            ViewSnapshots.close(appWindow);
        });
    }

    @Test
    void theMinSizeIsNotLargerThanTheScreen() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Stage window = new Stage();
            DetachedWindowBounds.applyBounds(window,
                    DetachedWindowBounds.fit(new Point2D(100, 100), new Rectangle2D(0, 0, 480, 320)));

            assertThat(window.getWidth()).isEqualTo(480);
            assertThat(window.getHeight()).isEqualTo(320);
            assertThat(window.getMinWidth()).isEqualTo(480);
            assertThat(window.getMinHeight()).isEqualTo(320);
        });
    }

    private static Rectangle2D find(Point2D anchor, Rectangle2D appWindow, Rectangle2D... screens) {
        return DetachedWindowBounds.find(anchor, appWindow, List.of(screens), Optional.of(screens[0]));
    }
}
