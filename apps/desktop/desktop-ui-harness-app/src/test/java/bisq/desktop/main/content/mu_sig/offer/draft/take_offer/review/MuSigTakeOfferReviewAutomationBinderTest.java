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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.review;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.layout.HBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigTakeOfferReviewAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        MuSigTakeOfferReviewView view = new MuSigTakeOfferReviewView(new MuSigTakeOfferReviewModel(),
                mock(MuSigTakeOfferReviewController.class), new HBox());

        assertNoScope(view.getRoot());

        new MuSigTakeOfferReviewAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-take-offer-review");
        assertId(view.securityDepositDetailsLabel(), "security-deposit-details");
        assertId(view.escrowNoticeLabel(), "escrow-notice");
        assertId(view.streetPriceNotice(), "street-price-notice");
    }
}
