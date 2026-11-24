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

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The rows of a description and a value which the sections of a mediation and an arbitration case share.
 */
public final class DisputeCaseRows {
    private DisputeCaseRows() {
    }

    // For the first rows, as long as their values have one line and no button
    public static void assertTextsAreEven(VBox section, int numRows) {
        List<Double> baselines = rows(section).stream()
                .limit(numRows)
                .map(row -> baseline(row.getChildren().getFirst()))
                .toList();
        assertThat(baselines).hasSize(numRows);
        double distance = baselines.get(1) - baselines.get(0);
        for (int i = 1; i < baselines.size(); i++) {
            assertThat(baselines.get(i) - baselines.get(i - 1))
                    .as("Distance to the row before of %s in %s", i, baselines)
                    .isCloseTo(distance, within(0.5));
        }
    }

    public static void assertDescriptionsAreBesideTheirValues(VBox section, int numRows) {
        assertThat(rows(section).stream().limit(numRows)).allSatisfy(row ->
                assertThat(baseline(firstLabel(row.getChildren().get(1))))
                        .as("Baseline of the value of %s", ((Label) row.getChildren().getFirst()).getText())
                        .isCloseTo(baseline(row.getChildren().getFirst()), within(1d)));
    }

    public static HBox row(VBox section, String description) {
        return rows(section).stream()
                .filter(row -> description.equals(((Label) row.getChildren().getFirst()).getText()))
                .findFirst()
                .orElseThrow();
    }

    public static Label value(HBox row) {
        return firstLabel(row.getChildren().get(1));
    }

    // The section has its headline and the box of its rows, or the box only
    private static List<HBox> rows(VBox section) {
        return ((VBox) section.getChildren().getLast()).getChildren().stream()
                .filter(Node::isManaged)
                .map(HBox.class::cast)
                .toList();
    }

    private static Label firstLabel(Node node) {
        if (node instanceof Label label) {
            return label;
        }
        return ((Parent) node).getChildrenUnmodifiable().stream()
                .filter(Node::isManaged)
                .findFirst()
                .map(DisputeCaseRows::firstLabel)
                .orElseThrow();
    }

    private static double baseline(Node node) {
        return node.localToScene(0, node.getBaselineOffset()).getY();
    }
}
