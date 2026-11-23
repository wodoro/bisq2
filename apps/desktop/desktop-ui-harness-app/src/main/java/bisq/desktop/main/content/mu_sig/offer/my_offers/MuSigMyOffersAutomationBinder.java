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

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop.main.content.mu_sig.offer.listing.MuSigOfferbookAutomationBinder;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ScrollBar;

public final class MuSigMyOffersAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigMyOffersView> {
    static final String ACTIVE_SWITCH_ID = "active-switch";
    static final String MARKER_ID = "marker";
    static final String NO_FRESH_PRICE_ID = "no-fresh-price";
    static final String HORIZONTAL_SCROLL_BAR_ID = "horizontal-scroll-bar";

    @Override
    public Class<MuSigMyOffersView> viewType() {
        return MuSigMyOffersView.class;
    }

    @Override
    public void bind(MuSigMyOffersView view) {
        scope(view.getRoot(), "mu-sig-my-offers");
        id(view.createOfferButton(), "create-offer");
        // The table creates and reuses its cells after the view attached, so the selectors follow the layout pulses
        MuSigOfferbookAutomationBinder.tagAfterEveryLayout(view.getTableView().getTableView(),
                MuSigMyOffersAutomationBinder::tagCells);
    }

    static void tagCells(Parent table) {
        MuSigOfferbookAutomationBinder.tagFirstVisible(table, MuSigMyOffersView.ACTIVE_SWITCH_STYLE_CLASS,
                ACTIVE_SWITCH_ID);
        MuSigOfferbookAutomationBinder.tagFirstVisible(table, MuSigMyOffersView.MARKER_STYLE_CLASS, MARKER_ID);
        MuSigOfferbookAutomationBinder.tagFirstVisible(table, MuSigMyOffersView.NO_FRESH_PRICE_HINT_STYLE_CLASS,
                NO_FRESH_PRICE_ID);
        tagHorizontalScrollBar(table);
    }

    // The bar shows only while the columns do not fit
    static void tagHorizontalScrollBar(Parent table) {
        boolean tagged = false;
        for (Node node : table.lookupAll(".scroll-bar")) {
            if (!(node instanceof ScrollBar scrollBar) || scrollBar.getOrientation() != Orientation.HORIZONTAL) {
                continue;
            }
            scrollBar.getProperties().remove(DesktopAutomationMetadata.ID_KEY);
            if (!tagged && scrollBar.isVisible() && scrollBar.getMax() > scrollBar.getMin()) {
                DesktopAutomationMetadata.setId(scrollBar, HORIZONTAL_SCROLL_BAR_ID);
                tagged = true;
            }
        }
    }
}
