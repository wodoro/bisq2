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

import com.google.common.annotations.VisibleForTesting;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Places the window of a detached chat at the header of its case, inside the visible bounds of the screen with the
 * header. The header can be near the edge of the screen.
 */
public final class DetachedWindowBounds {
    private static final double PREF_WIDTH = 1100;
    private static final double PREF_HEIGHT = 700;
    private static final double MIN_WIDTH = 600;
    private static final double MIN_HEIGHT = 400;

    private DetachedWindowBounds() {
    }

    /**
     * @param caseHeader is shown in the app window, so the chat with it must not have been moved yet
     */
    public static void apply(Stage detachedWindow, Node caseHeader) {
        Window appWindow = caseHeader.getScene().getWindow();
        Point2D headerPosition = caseHeader.localToScreen(0, 0);
        Point2D anchor = new Point2D(Math.round(headerPosition.getX()), Math.round(headerPosition.getY()));
        Rectangle2D bounds = find(anchor,
                new Rectangle2D(appWindow.getX(), appWindow.getY(), appWindow.getWidth(), appWindow.getHeight()),
                Screen.getScreens().stream().map(Screen::getVisualBounds).toList(),
                Optional.ofNullable(Screen.getPrimary()).map(Screen::getVisualBounds));
        applyBounds(detachedWindow, bounds);
    }

    /**
     * The window is not narrower than the header of its case, unless the screen is.
     *
     * @param caseHeader is shown in the detached window
     */
    public static void applyMinWidth(Stage detachedWindow, Region caseHeader) {
        double frameWidth = detachedWindow.getWidth() - detachedWindow.getScene().getWidth();
        double screenWidth = Screen.getScreensForRectangle(detachedWindow.getX(), detachedWindow.getY(),
                        detachedWindow.getWidth(), detachedWindow.getHeight())
                .stream()
                .mapToDouble(screen -> screen.getVisualBounds().getWidth())
                .min()
                .orElse(Double.MAX_VALUE);
        detachedWindow.setMinWidth(findMinWidth(caseHeader.minWidth(-1), frameWidth, screenWidth));
    }

    @VisibleForTesting
    static double findMinWidth(double headerMinWidth, double frameWidth, double screenWidth) {
        return Math.min(Math.max(MIN_WIDTH, Math.ceil(headerMinWidth + frameWidth)), screenWidth);
    }

    @VisibleForTesting
    static void applyBounds(Stage detachedWindow, Rectangle2D bounds) {
        // The window would not get smaller than its min size
        detachedWindow.setMinWidth(Math.min(MIN_WIDTH, bounds.getWidth()));
        detachedWindow.setMinHeight(Math.min(MIN_HEIGHT, bounds.getHeight()));
        detachedWindow.setX(bounds.getMinX());
        detachedWindow.setY(bounds.getMinY());
        detachedWindow.setWidth(bounds.getWidth());
        detachedWindow.setHeight(bounds.getHeight());
    }

    @VisibleForTesting
    static Rectangle2D find(Point2D anchor,
                            Rectangle2D appWindow,
                            List<Rectangle2D> screens,
                            Optional<Rectangle2D> primaryScreen) {
        return screens.stream()
                .filter(screen -> screen.contains(anchor))
                .findFirst()
                .or(() -> screens.stream()
                        .filter(screen -> screen.intersects(appWindow))
                        .max(Comparator.comparingDouble(screen -> overlap(screen, appWindow))))
                .or(() -> primaryScreen)
                .map(screen -> fit(anchor, screen))
                .orElseGet(() -> new Rectangle2D(anchor.getX(), anchor.getY(), PREF_WIDTH, PREF_HEIGHT));
    }

    @VisibleForTesting
    static Rectangle2D fit(Point2D anchor, Rectangle2D screen) {
        double width = Math.min(PREF_WIDTH, screen.getWidth());
        double height = Math.min(PREF_HEIGHT, screen.getHeight());
        double x = Math.max(screen.getMinX(), Math.min(anchor.getX(), screen.getMaxX() - width));
        double y = Math.max(screen.getMinY(), Math.min(anchor.getY(), screen.getMaxY() - height));
        return new Rectangle2D(x, y, width, height);
    }

    private static double overlap(Rectangle2D screen, Rectangle2D window) {
        double width = Math.min(screen.getMaxX(), window.getMaxX()) - Math.max(screen.getMinX(), window.getMinX());
        double height = Math.min(screen.getMaxY(), window.getMaxY()) - Math.max(screen.getMinY(), window.getMinY());
        return width * height;
    }
}
