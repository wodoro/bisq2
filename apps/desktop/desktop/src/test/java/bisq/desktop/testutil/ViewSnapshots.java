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

package bisq.desktop.testutil;

import bisq.desktop.CssConfig;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Shows a view in a window with the application's style sheets, so that a test can check its layout. With the
 * environment variable BISQ_VIEW_SNAPSHOT_DIR set to a directory, it also writes a PNG of the window there, for a
 * visual review of screens which the UI harness cannot reach. Must be called on the JavaFX application thread.
 */
public final class ViewSnapshots {
    private static final String SNAPSHOT_DIR_ENV = "BISQ_VIEW_SNAPSHOT_DIR";

    private ViewSnapshots() {
    }

    // The background style class stands in for the container the view is shown in (for example bisq-content-bg)
    public static Stage show(Parent viewRoot, String backgroundStyleClass, double width, double height) {
        StackPane container = new StackPane(viewRoot);
        container.getStyleClass().add(backgroundStyleClass);
        Scene scene = new Scene(container, width, height);
        CssConfig.addAllCss(scene);
        Stage stage = new Stage();
        stage.setScene(scene);
        stage.show();
        layout(scene);
        return stage;
    }

    // A view which shows profiles has timers, which stop when the view is removed from its scene. Hiding the window alone
    // keeps the view in memory for the rest of the test run.
    public static void close(Stage stage) {
        stage.hide();
        if (stage.getScene() != null) {
            stage.getScene().setRoot(new StackPane());
        }
    }

    public static void layout(Scene scene) {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
    }

    public static boolean isInside(Node node, Scene scene) {
        var bounds = node.localToScene(node.getBoundsInLocal());
        return bounds.getMinX() >= 0 && bounds.getMinY() >= 0
                && bounds.getMaxX() <= scene.getWidth() && bounds.getMaxY() <= scene.getHeight();
    }

    // A label which does not fit shows its text cut with an ellipsis in its text node. The graphic can have one as well.
    public static boolean isShownInFull(Labeled labeled) {
        return labeled.getChildrenUnmodifiable().stream()
                .anyMatch(node -> node instanceof Text text && text.getText().equals(labeled.getText()));
    }

    // A popup window of a test has no style sheets, as the app adds them to the primary scene only
    public static void writePopupIfRequested(Scene popupScene, String name) {
        if (System.getenv(SNAPSHOT_DIR_ENV) == null) {
            return;
        }
        CssConfig.addAllCss(popupScene);
        layout(popupScene);
        // The window was sized for the default style
        popupScene.getWindow().sizeToScene();
        layout(popupScene);
        writeIfRequested(popupScene, name);
    }

    public static void writeIfRequested(Scene scene, String name) {
        String dir = System.getenv(SNAPSHOT_DIR_ENV);
        if (dir == null || dir.isBlank()) {
            return;
        }
        WritableImage image = scene.snapshot(null);
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        BufferedImage bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                bufferedImage.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        try {
            Path directory = Files.createDirectories(Path.of(dir));
            ImageIO.write(bufferedImage, "png", directory.resolve(name + ".png").toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
