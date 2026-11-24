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

import javafx.scene.control.Button;
import javafx.scene.layout.Region;

/**
 * A button in the header of a MuSig mediation or arbitration case. It always shows its text in full; the profiles of
 * the traders give way in a small window.
 */
public class DisputeCaseHeaderButton extends Button {
    private static final double MIN_WIDTH = 110;

    public DisputeCaseHeaderButton(String text) {
        super(text);

        setMinWidth(Region.USE_PREF_SIZE);
        getStyleClass().add("dispute-case-header-button");
    }

    @Override
    protected double computePrefWidth(double height) {
        return Math.max(MIN_WIDTH, super.computePrefWidth(height));
    }
}
