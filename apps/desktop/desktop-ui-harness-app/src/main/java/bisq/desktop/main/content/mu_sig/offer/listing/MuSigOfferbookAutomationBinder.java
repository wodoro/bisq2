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

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;
import javafx.beans.value.ChangeListener;
import javafx.scene.Node;
import javafx.scene.Parent;

public final class MuSigOfferbookAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigOfferbookView> {
    static final String TAKE_OFFER_ID = "take-offer";
    private static final String TAGGER_KEY = MuSigOfferbookAutomationBinder.class.getName();

    @Override
    public Class<MuSigOfferbookView> viewType() {
        return MuSigOfferbookView.class;
    }

    @Override
    public void bind(MuSigOfferbookView view) {
        scope(view.getRoot(), "mu-sig-offerbook");
        id(view.createOfferAction(), "create-offer");

        // The table creates and reuses its cells after the view attached. After each layout pass the selector moves
        // to the take button of the first offer row which has one.
        if (view.offerTable() instanceof Parent table && !table.getProperties().containsKey(TAGGER_KEY)) {
            ChangeListener<Boolean> tagger = (observable, oldValue, needsLayout) -> {
                if (!needsLayout) {
                    tagFirstTakeOfferButton(table);
                }
            };
            table.getProperties().put(TAGGER_KEY, tagger);
            table.needsLayoutProperty().addListener(tagger);
            tagFirstTakeOfferButton(table);
        }
    }

    static void tagFirstTakeOfferButton(Parent table) {
        boolean tagged = false;
        for (Node button : table.lookupAll("." + MuSigOfferbookView.TAKE_OFFER_BUTTON_STYLE_CLASS)) {
            button.getProperties().remove(DesktopAutomationMetadata.ID_KEY);
            if (!tagged && button.isVisible() && button.getParent() != null) {
                DesktopAutomationMetadata.setId(button, TAKE_OFFER_ID);
                tagged = true;
            }
        }
    }
}
