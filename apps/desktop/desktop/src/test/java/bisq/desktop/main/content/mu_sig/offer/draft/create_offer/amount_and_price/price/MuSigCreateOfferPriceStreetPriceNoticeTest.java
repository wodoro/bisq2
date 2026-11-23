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

import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.bisq_easy.trade_wizard.TradeWizardView;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceController;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceModel;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceView;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.control.TextField;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-27: the ARS market price may be a street rate (the blue dollar rate), so the price step says so for ARS
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferPriceStreetPriceNoticeTest {
    private static final Market BTC_ARS = new Market("BTC", "ARS", "Bitcoin", "Argentine Peso");
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");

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

    // The step is cached: Back, another market and Next activate it again with the new market
    @Test
    void theNoticeFollowsTheMarketOfEachActivation() {
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class, RETURNS_DEEP_STUBS);
        when(createOfferUseCase.getPriceSelection().createAndGetPriceSpec()).thenReturn(new MarketPriceSpec());
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferPriceController controller = new MuSigCreateOfferPriceController(
                    mock(ServiceProvider.class, RETURNS_DEEP_STUBS), createOfferUseCase, new StackPane(), visible -> {
            });
            MuSigCreateOfferPriceModel model = controller.getModel();

            when(createOfferUseCase.getMarketSelection().getMarket()).thenReturn(BTC_ARS);
            controller.onActivate();
            assertThat(model.getStreetPriceNotice().get()).isEqualTo(arsNotice());
            controller.onDeactivate();

            when(createOfferUseCase.getMarketSelection().getMarket()).thenReturn(BTC_EUR);
            controller.onActivate();
            assertThat(model.getStreetPriceNotice().get()).isNull();
            controller.onDeactivate();

            model.getStreetPriceNotice().set(arsNotice());
            controller.reset();
            assertThat(model.getStreetPriceNotice().get()).isNull();
        });
    }

    @Test
    void theNoticeShowsOnlyWithATextAndIsUnboundOnDetach() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferPriceModel model = new MuSigCreateOfferPriceModel();
            model.getMarketCodes().set("BTC/ARS");
            model.getPercentageInput().set("0.00");
            model.getPriceAsString().set("");
            MuSigCreateOfferPriceView view = new MuSigCreateOfferPriceView(model,
                    mock(MuSigCreateOfferPriceController.class), new StackPane(), new TextField());
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 400, 420);
            try {
                assertThat(view.streetPriceNotice().isVisible()).isFalse();
                assertThat(view.streetPriceNotice().isManaged()).isFalse();

                model.getStreetPriceNotice().set(arsNotice());
                ViewSnapshots.layout(stage.getScene());
                assertThat(view.streetPriceNotice().isVisible()).isTrue();
                assertThat(view.streetPriceNotice().isManaged()).isTrue();
                assertThat(view.streetPriceNoticeLabel().getText()).isEqualTo(arsNotice());
                // Wrapped within the 340 px of the price column, not cut
                assertThat(view.streetPriceNotice().getWidth()).isLessThanOrEqualTo(340);
                assertThat(ViewSnapshots.isShownInFull(view.streetPriceNoticeLabel())).isTrue();

                ((StackPane) view.getRoot().getParent()).getChildren().clear();
                assertThat(view.streetPriceNotice().visibleProperty().isBound()).isFalse();
                assertThat(view.streetPriceNotice().managedProperty().isBound()).isFalse();
                assertThat(view.streetPriceNoticeLabel().textProperty().isBound()).isFalse();
            } finally {
                stage.close();
            }
        });
    }

    // In the amount and price step at the size of the wizard content, the notice under the price column fits above the
    // wizard buttons, and nothing above it moves: the step, the box of both columns and the price column are aligned to
    // the top
    @Test
    void theNoticeFitsTheStepAndMovesNothingAboveIt() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferPriceModel model = new MuSigCreateOfferPriceModel();
            model.getMarketCodes().set("BTC/ARS");
            model.getPercentageInput().set("0.00");
            model.getPriceAsString().set("");
            MuSigCreateOfferPriceView priceView = new MuSigCreateOfferPriceView(model,
                    mock(MuSigCreateOfferPriceController.class), new StackPane(), new TextField());
            VBox amountColumn = new VBox();
            amountColumn.setPrefWidth(340);
            MuSigCreateOfferAmountAndPriceView stepView = new MuSigCreateOfferAmountAndPriceView(
                    new MuSigCreateOfferAmountAndPriceModel(), mock(MuSigCreateOfferAmountAndPriceController.class),
                    amountColumn, new VBox(), priceView.getRoot(), new VBox());
            Stage stage = ViewSnapshots.show(stepView.getRoot(), "bisq-content-bg",
                    OverlayModel.WIDTH, TradeWizardView.CONTENT_HEIGHT);
            try {
                ViewSnapshots.writeIfRequested(stage.getScene(), "create-price-step-without-notice");
                double inputY = sceneMinY(priceView.percentageInput());

                model.getStreetPriceNotice().set(arsNotice());
                ViewSnapshots.layout(stage.getScene());
                ViewSnapshots.writeIfRequested(stage.getScene(), "create-price-step-street-price-notice-ars");

                assertThat(sceneMinY(priceView.percentageInput())).isEqualTo(inputY);
                assertThat(ViewSnapshots.isShownInFull(priceView.streetPriceNoticeLabel())).isTrue();
                assertThat(ViewSnapshots.isInside(priceView.streetPriceNotice(), stage.getScene())).isTrue();
            } finally {
                ((StackPane) stepView.getRoot().getParent()).getChildren().clear();
                stage.close();
            }
        });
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
        return new MuSigCreateOfferPriceView(model, controller, new StackPane(), new TextField());
    }

    private static double sceneMinY(Node node) {
        return node.localToScene(node.getBoundsInLocal()).getMinY();
    }

    private static String arsNotice() {
        return Res.get("muSig.offer.streetPrice.notice.ARS");
    }
}
