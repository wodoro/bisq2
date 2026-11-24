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

import bisq.desktop.testutil.ViewSnapshots;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The layout which the headers of a mediation and an arbitration case share.
 */
public final class DisputeCaseHeaderLayout {
    private DisputeCaseHeaderLayout() {
    }

    // Header blocks from left to right: the traders, the direction between them, the trade ID, the buttons and the menu
    public static List<Node> blocks(HBox header) {
        List<Node> blocks = new ArrayList<>();
        header.getChildren().forEach(child -> {
            if (child instanceof HBox actions) {
                blocks.addAll(actions.getChildren());
            } else {
                blocks.add(child);
            }
        });
        return blocks.stream()
                .filter(node -> node.isVisible() && node.isManaged())
                .sorted(Comparator.comparingDouble(node -> bounds(node).getMinX()))
                .toList();
    }

    public static void assertNothingOverlapsOrIsCut(HBox header, double cardWidth) {
        List<Node> blocks = blocks(header);
        assertThat(blocks).hasSizeGreaterThanOrEqualTo(5);
        for (int i = 1; i < blocks.size(); i++) {
            assertThat(bounds(blocks.get(i)).getMinX() - bounds(blocks.get(i - 1)).getMaxX())
                    .as("Gap before %s", blocks.get(i))
                    .isGreaterThanOrEqualTo(8);
        }
        blocks.stream()
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .forEach(button -> assertThat(ViewSnapshots.isShownInFull(button))
                        .as("Text of %s", button).isTrue());

        Set<Node> profiles = profiles(header);
        profiles.forEach(profile -> {
            Label name = (Label) profile.lookup(".user-profile-display-name");
            assertThat(name.getWidth()).isGreaterThan(20);
            profile.lookupAll(".reputation-score-display .image-view").stream()
                    .map(ImageView.class::cast)
                    .forEach(star -> assertThat(bounds(profile).contains(bounds(star)))
                            .as("Star inside the profile").isTrue());
        });

        // A header which does not fit its card is as wide as its min width, and the page scrolls
        assertThat(header.getWidth()).isEqualTo(Math.max(cardWidth, header.minWidth(-1)));
        blocks.forEach(block -> assertThat(bounds(block).getMaxX())
                .as("%s inside the header", block)
                .isLessThanOrEqualTo(bounds(header).getMaxX() + 0.5));
    }

    public static void assertFitsTheCard(HBox header, double cardWidth, boolean fitsTheCard) {
        assertThat(header.minWidth(-1) <= cardWidth)
                .as("The header of %s px fits %s px", header.minWidth(-1), cardWidth)
                .isEqualTo(fitsTheCard);
    }

    public static void assertTheDescriptionsAndValuesAreOnOneLine(HBox header) {
        List<Node> descriptions = List.copyOf(header.lookupAll(".bisq-easy-open-trades-header-description"));
        assertThat(descriptions).hasSize(3);
        assertOnOneLine(descriptions);

        List<Node> values = new ArrayList<>(header.lookupAll(".user-profile-display-name"));
        values.add(header.lookup(".bisq-easy-open-trades-header-value"));
        assertThat(values).hasSize(3);
        assertOnOneLine(values);
    }

    private static void assertOnOneLine(List<Node> nodes) {
        List<Double> baselines = nodes.stream().map(DisputeCaseHeaderLayout::baseline).toList();
        assertThat(baselines).allSatisfy(baseline ->
                assertThat(baseline).as("%s", baselines).isCloseTo(baselines.getFirst(), within(0.5)));
    }

    private static double baseline(Node node) {
        // The box of a text starts above its baseline
        return node.localToScene(0, node.getLayoutBounds().getMinY() + node.getBaselineOffset()).getY();
    }

    public static Set<Node> profiles(HBox header) {
        Set<Node> profiles = header.lookupAll(".user-profile-display");
        assertThat(profiles).hasSize(2);
        return profiles;
    }

    private static Bounds bounds(Node node) {
        return node.localToScene(node.getLayoutBounds());
    }
}
