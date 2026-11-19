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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.control.Button;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigOfferbookAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsOfferbookSelectorsOutsideProductionView() {
        MuSigOfferbookView view = new MuSigOfferbookView(new MuSigOfferbookModel(), mock(MuSigOfferbookController.class));

        assertNoScope(view.getRoot());
        assertNoId(view.createOfferAction());

        new MuSigOfferbookAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-offerbook");
        assertId(view.createOfferAction(), "create-offer");
    }

    // The offer table reuses its cells, so the selector follows the first visible take button
    @Test
    void theFirstVisibleTakeButtonCarriesTheSelector() {
        Button first = takeButton();
        Button second = takeButton();
        VBox table = new VBox(first, second);

        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertId(first, "take-offer");
        assertNoId(second);

        first.setVisible(false);
        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertNoId(first);
        assertId(second, "take-offer");
    }

    @Test
    void aTableWithoutOffersHasNoTakeSelector() {
        Button other = new Button();
        VBox table = new VBox(other);

        MuSigOfferbookAutomationBinder.tagFirstTakeOfferButton(table);

        assertNoId(other);
    }

    private static Button takeButton() {
        Button button = new Button();
        button.getStyleClass().add(MuSigOfferbookView.TAKE_OFFER_BUTTON_STYLE_CLASS);
        return button;
    }
}
