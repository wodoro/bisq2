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

import bisq.desktop.components.overlay.Popup;
import com.google.common.annotations.VisibleForTesting;
import bisq.i18n.Res;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Asks a second time before a late receipt confirmation, or one without current chain data
 * (seller-release-cutoff.md). The keyboard and the window never confirm: Cancel has the focus and is the default
 * button, Enter closes only from Cancel, and Escape and the close request of the window close without an action. The
 * confirmation is the action button, which runs only on a click or on Space after the user moved the focus to it, and
 * not within the fade-in time after the popup opened, also with animations off.
 */
final class MuSigLateReleasePopup extends Popup {
    // The popup opens right after the usual question, so the second click of a double click on that question could
    // confirm unseen: a node takes clicks also while it is transparent. The guard spans the fade-in of
    // Overlay.animateDisplay and stays with animations off, as the double click does not depend on the fade
    static final long CONFIRM_GUARD_MS = DISPLAY_ANIMATION_MILLIS;

    private final LongSupplier nanoClock;
    private long displayedAtNanos;

    MuSigLateReleasePopup(String headline, String message, Runnable onConfirmed) {
        this(headline, message, onConfirmed, System::nanoTime);
    }

    @VisibleForTesting
    MuSigLateReleasePopup(String headline, String message, Runnable onConfirmed, LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        headline(headline);
        warning(message);
        actionButtonText(Res.get("muSig.trade.state.phase3a.lateRelease.confirm"));
        onAction(onConfirmed);
        closeButtonText(Res.get("action.cancel"));
    }

    @Override
    public void onReadyForDisplay() {
        super.onReadyForDisplay();
        closeButton.requestFocus();
    }

    @Override
    protected void animateDisplay() {
        displayedAtNanos = nanoClock.getAsLong();
        super.animateDisplay();
    }

    @Override
    protected void addButtons() {
        super.addButtons();

        actionButton.setDefaultButton(false);
        closeButton.setDefaultButton(true);
        // The buttons can still be pressed while the popup fades in or out
        EventHandler<ActionEvent> actionHandler = actionButton.getOnAction();
        actionButton.setOnAction(event -> {
            if (!getIsHiddenProperty().get() && isPastTheGuard()) {
                actionHandler.handle(event);
            }
        });
    }

    private boolean isPastTheGuard() {
        return nanoClock.getAsLong() - displayedAtNanos >= TimeUnit.MILLISECONDS.toNanos(CONFIRM_GUARD_MS);
    }

    @Override
    protected void setupKeyHandler(Scene scene) {
        super.setupKeyHandler(scene);

        // A focused button takes the Enter key before the scene, so Enter is filtered here
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                event.consume();
                if (scene.getFocusOwner() == closeButton && !getIsHiddenProperty().get()) {
                    doClose();
                }
            }
        });
    }
}
