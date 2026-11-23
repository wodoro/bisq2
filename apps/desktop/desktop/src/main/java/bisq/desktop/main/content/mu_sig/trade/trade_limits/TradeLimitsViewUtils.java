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

package bisq.desktop.main.content.mu_sig.trade.trade_limits;

import bisq.desktop.common.Icons;
import bisq.desktop.components.controls.UnorderedList;
import bisq.i18n.Res;
import de.jensd.fx.fontawesome.AwesomeIcon;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Optional;

public class TradeLimitsViewUtils {
    public static Label getHeadline(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("bisq-text-headline-2");
        return label;
    }

    public static Label getSubHeadline(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("bisq-sub-title-label");
        VBox.setMargin(label, new Insets(10, 0, 0, 0));
        return label;
    }

    public static Label getInfo(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("bisq-text-13");
        return label;
    }

    public static UnorderedList getUnorderedList(String text) {
        return new UnorderedList(text, "bisq-text-13", 7, 5);
    }

    // The pages describe the planned account age tiers and trade rate limit; the note says that they do not apply yet
    public static Optional<HBox> findAccountAgeNotActiveNote(boolean accountAgeTiersActive) {
        if (accountAgeTiersActive) {
            return Optional.empty();
        }
        // Grey like the other information notes of the MuSig screens; yellow stays for warnings
        Label icon = Icons.getIcon(AwesomeIcon.WARNING_SIGN, "1.2em");
        icon.getStyleClass().add("text-fill-grey-dimmed");
        icon.setMinWidth(Region.USE_PREF_SIZE);
        Label text = new Label(Res.get("muSig.trade.limits.accountAgeNotActive.note"));
        text.getStyleClass().add("bisq-text-13");
        text.setWrapText(true);
        text.setMinHeight(Region.USE_PREF_SIZE);
        HBox note = new HBox(10, icon, text);
        note.setAlignment(Pos.TOP_LEFT);
        VBox.setMargin(note, new Insets(0, 0, 10, 0));
        return Optional.of(note);
    }

}
