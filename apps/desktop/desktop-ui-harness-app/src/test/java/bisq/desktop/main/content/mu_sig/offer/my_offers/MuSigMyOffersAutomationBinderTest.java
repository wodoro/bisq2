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

package bisq.desktop.main.content.mu_sig.offer.my_offers;

import bisq.desktop.components.controls.Switch;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.geometry.Orientation;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigMyOffersAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheScopeAndTheCreateOfferButton() {
        MuSigMyOffersView view = new MuSigMyOffersView(new MuSigMyOffersModel(), mock(MuSigMyOffersController.class));

        assertNoScope(view.getRoot());

        new MuSigMyOffersAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-my-offers");
        assertId(view.createOfferButton(), "create-offer");
    }

    // The cells reuse their nodes and hide the marker and the hint of a row which does not need them
    @Test
    void theSwitchAndTheMarkersAreTaggedOnlyWhileTheyShow() {
        Switch activeSwitch = new Switch();
        activeSwitch.getStyleClass().add(MuSigMyOffersView.ACTIVE_SWITCH_STYLE_CLASS);
        Label hiddenMarker = new Label();
        hiddenMarker.getStyleClass().add(MuSigMyOffersView.MARKER_STYLE_CLASS);
        hiddenMarker.setVisible(false);
        Label marker = new Label();
        marker.getStyleClass().add(MuSigMyOffersView.MARKER_STYLE_CLASS);
        Label hint = new Label();
        hint.getStyleClass().add(MuSigMyOffersView.NO_FRESH_PRICE_HINT_STYLE_CLASS);
        hint.setVisible(false);
        ScrollBar verticalBar = new ScrollBar();
        verticalBar.setOrientation(Orientation.VERTICAL);
        ScrollBar horizontalBar = new ScrollBar();
        horizontalBar.setOrientation(Orientation.HORIZONTAL);
        horizontalBar.setMax(100);
        VBox table = new VBox(new HBox(activeSwitch, hiddenMarker), new HBox(marker, hint), verticalBar,
                horizontalBar);

        MuSigMyOffersAutomationBinder.tagCells(table);

        assertId(activeSwitch, MuSigMyOffersAutomationBinder.ACTIVE_SWITCH_ID);
        assertNoId(hiddenMarker);
        assertId(marker, MuSigMyOffersAutomationBinder.MARKER_ID);
        assertNoId(hint);
        assertNoId(verticalBar);
        assertId(horizontalBar, MuSigMyOffersAutomationBinder.HORIZONTAL_SCROLL_BAR_ID);

        marker.setVisible(false);
        hiddenMarker.setVisible(true);
        hint.setVisible(true);
        horizontalBar.setMax(0);
        MuSigMyOffersAutomationBinder.tagCells(table);

        assertNoId(marker);
        assertId(hiddenMarker, MuSigMyOffersAutomationBinder.MARKER_ID);
        assertId(hint, MuSigMyOffersAutomationBinder.NO_FRESH_PRICE_ID);
        assertNoId(horizontalBar);
    }
}
