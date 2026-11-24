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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price;

import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Browser;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.bisq_easy.trade_wizard.TradeWizardView;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.Node;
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

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The ARS market price may be a street rate (the blue dollar rate), so the amount and price step says so for ARS
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Browser", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferStreetPriceNoticeTest {
    private static final Market BTC_ARS = new Market("BTC", "ARS", "Bitcoin", "Argentine Peso");
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(settingsService.getCookie()).thenReturn(mock(Cookie.class));
        Transitions.setSettingsService(settingsService);
        // The overlay of the amount column asks Browser whether hyperlinks get copied instead of opened
        Browser.initialize(null, settingsService, mock(DontShowAgainService.class));
    }

    @AfterEach
    void tearDown() {
        WaitForAsyncUtils.waitForFxEvents();
        Transitions.setSettingsService(null);
        Browser.initialize(null, null, null);
    }

    // The step is cached: Back, another market and Next activate it again with the new market
    @Test
    void theNoticeFollowsTheMarketOfEachActivation() {
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class, RETURNS_DEEP_STUBS);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferAmountAndPriceController controller = new MuSigCreateOfferAmountAndPriceController(
                    mock(ServiceProvider.class, RETURNS_DEEP_STUBS), createOfferUseCase, new StackPane(), visible -> {
            }, target -> {
            });
            MuSigCreateOfferAmountAndPriceModel model = controller.getModel();

            when(createOfferUseCase.getMarketSelection().getMarket()).thenReturn(BTC_ARS);
            controller.onActivate();
            assertThat(model.getStreetPriceNotice()).contains(arsNotice());
            controller.onDeactivate();

            when(createOfferUseCase.getMarketSelection().getMarket()).thenReturn(BTC_EUR);
            controller.onActivate();
            assertThat(model.getStreetPriceNotice()).isEmpty();
            controller.onDeactivate();

            model.setStreetPriceNotice(Optional.of(arsNotice()));
            controller.reset();
            assertThat(model.getStreetPriceNotice()).isEmpty();
        });
    }

    // At the size of the wizard content the notice fits in one line between the headline and the columns, and it moves
    // neither of them
    @Test
    void theNoticeShowsOnlyWithATextAndMovesNothing() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferAmountAndPriceModel model = new MuSigCreateOfferAmountAndPriceModel();
            model.setHeadline("How much BTC do you want to buy? At which price?");
            VBox amountColumn = column();
            VBox priceColumn = column();
            MuSigCreateOfferAmountAndPriceView view = new MuSigCreateOfferAmountAndPriceView(model,
                    mock(MuSigCreateOfferAmountAndPriceController.class),
                    amountColumn, new VBox(), priceColumn, new VBox());
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg",
                    OverlayModel.WIDTH, TradeWizardView.CONTENT_HEIGHT);
            try {
                StackPane container = (StackPane) view.getRoot().getParent();
                ViewSnapshots.writeIfRequested(stage.getScene(), "create-price-step-without-notice");
                assertThat(view.streetPriceNotice().isVisible()).isFalse();
                assertThat(view.streetPriceNotice().isManaged()).isFalse();
                double columnY = sceneMinY(priceColumn);

                container.getChildren().clear();
                model.setStreetPriceNotice(Optional.of(arsNotice()));
                container.getChildren().setAll(view.getRoot());
                ViewSnapshots.layout(stage.getScene());
                ViewSnapshots.writeIfRequested(stage.getScene(), "create-price-step-street-price-notice-ars");

                assertThat(view.streetPriceNotice().isVisible()).isTrue();
                assertThat(view.streetPriceNotice().isManaged()).isTrue();
                assertThat(view.streetPriceNoticeLabel().getText()).isEqualTo(arsNotice());
                assertThat(ViewSnapshots.isShownInFull(view.streetPriceNoticeLabel())).isTrue();
                assertThat(view.streetPriceNotice().getWidth()).isLessThanOrEqualTo(760);
                assertThat(sceneMinY(priceColumn)).isEqualTo(columnY);
                assertThat(sceneMinY(amountColumn)).isEqualTo(columnY);
                assertThat(view.streetPriceNotice().localToScene(view.streetPriceNotice().getBoundsInLocal()).getMaxY())
                        .isLessThanOrEqualTo(columnY);

                // The next market has no notice
                container.getChildren().clear();
                model.setStreetPriceNotice(Optional.empty());
                container.getChildren().setAll(view.getRoot());
                assertThat(view.streetPriceNotice().isVisible()).isFalse();
                assertThat(view.streetPriceNotice().isManaged()).isFalse();
            } finally {
                ((StackPane) view.getRoot().getParent()).getChildren().clear();
                stage.close();
            }
        });
    }

    private static VBox column() {
        VBox column = new VBox();
        column.setMinSize(340, 250);
        return column;
    }

    private static double sceneMinY(Node node) {
        return node.localToScene(node.getBoundsInLocal()).getMinY();
    }

    private static String arsNotice() {
        return Res.get("muSig.offer.streetPrice.notice.ARS");
    }
}
