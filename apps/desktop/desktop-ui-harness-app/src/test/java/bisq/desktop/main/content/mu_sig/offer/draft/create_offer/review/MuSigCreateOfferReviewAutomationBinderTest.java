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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.review;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.layout.HBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigCreateOfferReviewAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        MuSigCreateOfferReviewView view = new MuSigCreateOfferReviewView(new MuSigCreateOfferReviewModel(),
                mock(MuSigCreateOfferReviewController.class), new HBox());

        assertNoScope(view.getRoot());
        assertNoId(view.triggerPrice());

        new MuSigCreateOfferReviewAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-create-offer-review");
        assertId(view.triggerPrice(), "trigger-price");
        assertId(view.triggerPriceDetails(), "trigger-price-details");
    }
}
