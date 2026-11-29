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

import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.components.controls.WrappingText;
import bisq.i18n.Res;
import bisq.presentation.formatters.TimeFormatter;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import javax.annotation.Nullable;

public class MuSigFormUtils {
    // Bitcoin's target block interval; the real one varies, so the texts say "about" and that block times vary
    private static final long TARGET_BLOCK_INTERVAL_MS = 10 * 60 * 1000;

    /**
     * The approximate time for the given number of blocks at the target block interval, for example "7h 20min".
     */
    public static String approximateTimeForBlocks(long blocks) {
        return TimeFormatter.formatAgeCompact(Math.max(1, blocks) * TARGET_BLOCK_INTERVAL_MS);
    }

    public static WrappingText getHeadline() {
        return getHeadline(null);
    }

    public static WrappingText getHeadline(@Nullable String text) {
        return new WrappingText(text, "bisq-easy-trade-state-headline");
    }

    public static WrappingText getInfo() {
        return getInfo(null);
    }

    public static WrappingText getInfo(@Nullable String text) {
        return new WrappingText(text, "bisq-easy-trade-state-info");
    }

    // The reason why a payment step is disabled on the Warning path (step-failures.md rule 13b)
    public static Label getWarningPathHint() {
        return getStepHint(Res.get("muSig.trade.state.paymentStep.warningPath.hint"));
    }

    // A yellow line under the button of a payment step, hidden until the view shows it
    public static Label getStepHint(@Nullable String text) {
        Label hint = new Label(text);
        hint.setWrapText(true);
        hint.getStyleClass().add("bisq-text-yellow");
        hint.setVisible(false);
        hint.setManaged(false);
        return hint;
    }

    public static MaterialTextField getTextField(String description, String value, boolean isEditable) {
        MaterialTextField field = new MaterialTextField(description, null);
        field.setText(value);
        field.showCopyIcon();
        field.setEditable(isEditable);
        VBox.setMargin(field, new Insets(0, 0, 0, 0));
        if (isEditable) {
            UIThread.runOnNextRenderFrame(field::requestFocus);
        }
        return field;
    }

    public static MaterialTextArea addTextArea(String description, String value, boolean isEditable) {
        MaterialTextArea field = new MaterialTextArea(description, null);
        field.setText(value);
        field.showCopyIcon();
        field.setEditable(isEditable);
        field.setFixedHeight(107);
        VBox.setMargin(field, new Insets(0, 0, 0, 0));
        if (isEditable) {
            UIThread.runOnNextRenderFrame(field::requestFocus);
        }
        return field;
    }
}
