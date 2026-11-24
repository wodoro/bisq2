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


package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.price;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferPriceViewTest {
    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    // Every test detaches its views, which stops their price spec timer, so no timer runs after this
    @AfterEach
    void tearDown() {
        WaitForAsyncUtils.waitForFxEvents();
        Transitions.setSettingsService(null);
    }

    // Attaching the view schedules updatePriceSpec after 100 ms; a view detached before that must not run it. A second
    // view, attached after the first one, is the positive control: its timer runs, and as it was scheduled later, the
    // timer of the first view would have run by then.
    @Test
    void detachingTheViewStopsItsPendingPriceSpecUpdate() {
        MuSigCreateOfferPriceController detachedController = mock(MuSigCreateOfferPriceController.class);
        MuSigCreateOfferPriceController attachedController = mock(MuSigCreateOfferPriceController.class);
        List<Stage> stages = new ArrayList<>();
        List<MuSigCreateOfferPriceView> views = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferPriceView detached = usdView(detachedController);
            stages.add(ViewSnapshots.show(detached.getRoot(), "bisq-content-bg", 400, 420));
            MuSigCreateOfferPriceView attached = usdView(attachedController);
            stages.add(ViewSnapshots.show(attached.getRoot(), "bisq-content-bg", 400, 420));
            views.add(attached);
            ((StackPane) detached.getRoot().getParent()).getChildren().clear();
        });
        try {
            verify(attachedController, timeout(5000)).onUpdatePriceSpec();
            WaitForAsyncUtils.waitForFxEvents();
            verify(detachedController, never()).onUpdatePriceSpec();
        } finally {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                ((StackPane) views.get(0).getRoot().getParent()).getChildren().clear();
                stages.forEach(Stage::close);
            });
        }
    }

    private static MuSigCreateOfferPriceView usdView(MuSigCreateOfferPriceController controller) {
        MuSigCreateOfferPriceModel model = new MuSigCreateOfferPriceModel();
        model.getMarketCodes().set("BTC/USD");
        model.getPercentageInput().set("0.00");
        model.getPriceAsString().set("");
        return new MuSigCreateOfferPriceView(model, controller, new StackPane(), new TextField(),
                new HBox(), new TextField(), new Label());
    }
}
