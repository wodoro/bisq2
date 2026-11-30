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

import bisq.account.accounts.Account;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.MuSigTakeOfferWarnings;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferValidationException.Reason;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigTakeOfferRefusedException;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BT-38#2: the review asks the take use case before it creates a trade. A block names its reason in a popup, and a
// hand-off which is gone after the check names the current block, so no trade is created with a stale price.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTakeOfferReviewControllerTest {
    private MuSigService muSigService;
    private TakeOfferUseCase takeOfferUseCase;
    private MuSigTakeOfferReviewController controller;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        muSigService = mock(MuSigService.class);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        when(serviceProvider.getWalletService()).thenReturn(Optional.empty());
        takeOfferUseCase = mock(TakeOfferUseCase.class, RETURNS_DEEP_STUBS);
        when(takeOfferUseCase.getSelectedAccount()).thenReturn(Optional.of(mock(Account.class)));
        when(takeOfferUseCase.getSelectedPaymentMethodSpec()).thenReturn(Optional.of(mock(PaymentMethodSpec.class)));
        when(takeOfferUseCase.getHandoff()).thenReturn(Optional.empty());

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new MuSigTakeOfferReviewController(serviceProvider, takeOfferUseCase, visible -> {
            }, target -> {
            });
            // The amounts which the review shows when it is attached
            MuSigTakeOfferReviewModel model = controller.getModel();
            model.setMuSigOffer(offer());
            model.setTakersBaseSideAmount(Coin.asBtcFromValue(500_000));
            model.setTakersQuoteSideAmount(Fiat.fromFaceValue(500, "USD"));
            // The popups of the review are owned by its root, so the root is shown; it has no take data
            StackPane container = new StackPane(controller.getView().getRoot());
            stage = new Stage();
            stage.setScene(new Scene(container));
            stage.show();
            Overlay.primaryStageOwner = container;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stage != null) {
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // A stale hand-off is still there: only the check of the block reason keeps the take from creating a trade
    @Test
    void aFixedPriceOutsideTheBoundShowsTheBoundAndCreatesNoTrade() throws Exception {
        when(takeOfferUseCase.getHandoffBlockReason()).thenReturn(Optional.of(Reason.FIXED_PRICE_OUT_OF_BOUNDS));
        when(takeOfferUseCase.getHandoff()).thenReturn(Optional.of(new TakeOfferUseCase.Handoff(
                Coin.asBtcFromValue(500_000), Fiat.fromFaceValue(500, "USD"), 1_000_000_000L)));

        onFx(() -> controller.takeOffer());

        assertThat(popupTexts()).contains(MuSigTakeOfferWarnings.validationWarning(Reason.FIXED_PRICE_OUT_OF_BOUNDS, Optional.empty()))
                .anyMatch(text -> text.contains("more than 10% below or more than 50% above"));
        assertNoTrade();
    }

    // The market price moved between the check and the hand-off: the popup names the block of that moment. takeOffer
    // and doTakeOffer each check the block reason before the hand-off, so the third call is the one of the fallback.
    @Test
    void aHandoffWhichIsGoneAfterTheCheckNamesTheCurrentBlock() throws Exception {
        when(takeOfferUseCase.getHandoffBlockReason())
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(Reason.NO_MARKET_PRICE));

        onFx(() -> controller.takeOffer());

        assertThat(popupTexts()).contains(Res.get("muSig.takeOffer.validation.noMarketPrice"));
        verify(takeOfferUseCase).getHandoff();
        verify(takeOfferUseCase, times(3)).getHandoffBlockReason();
        assertNoTrade();
    }

    @Test
    void aHandoffWhichIsGoneWithoutABlockReasonShowsTheInvalidOffer() throws Exception {
        when(takeOfferUseCase.getHandoffBlockReason()).thenReturn(Optional.empty());

        onFx(() -> controller.takeOffer());

        assertThat(popupTexts()).contains(Res.get("muSig.takeOffer.validation.invalidOffer"));
        assertNoTrade();
    }

    // BT-31: the service refuses an account which carries a Monero private view key before any trade exists; the review
    // only explains it, and the take can be tried again with another account
    @Test
    void anAccountWhichCannotBeSharedWithThePeerIsExplained() throws Exception {
        when(takeOfferUseCase.getHandoffBlockReason()).thenReturn(Optional.empty());
        when(takeOfferUseCase.getHandoff()).thenReturn(Optional.of(new TakeOfferUseCase.Handoff(
                Coin.asBtcFromValue(500_000), Fiat.fromFaceValue(500, "USD"), 1_000_000_000L)));
        when(muSigService.takerCreatesProtocol(any(), any(), any(), any(), any(), any(), anyLong()))
                .thenThrow(new MuSigTakeOfferRefusedException(
                        MuSigTakeOfferRefusedException.Reason.ACCOUNT_SECRET_NOT_SHAREABLE, "not shareable"));

        onFx(() -> controller.takeOffer());

        assertThat(popupTexts()).contains(Res.get("muSig.offer.taker.accountSecretNotShareable.warning"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupScene(), "take-offer-account-secret-not-shareable-popup"));
        verify(muSigService, never()).takeOffer(any());
        assertThat(controller.getModel().getTakeOfferStatus().get())
                .isEqualTo(MuSigTakeOfferReviewModel.TakeOfferStatus.NOT_STARTED);
    }

    // The node of the taker refuses a maker below the minimum version for trading of an alert at once, instead of a
    // take which times out; the review shows why, and no trade starts
    @Test
    void aMakerBelowTheMinimumVersionForTradingIsExplained() throws Exception {
        when(takeOfferUseCase.getHandoffBlockReason()).thenReturn(Optional.empty());
        when(takeOfferUseCase.getHandoff()).thenReturn(Optional.of(new TakeOfferUseCase.Handoff(
                Coin.asBtcFromValue(500_000), Fiat.fromFaceValue(500, "USD"), 1_000_000_000L)));
        when(muSigService.takerCreatesProtocol(any(), any(), any(), any(), any(), any(), anyLong()))
                .thenThrow(TradeRestrictedException.makerVersionBelowMinRequired("2.1.14"));

        onFx(() -> controller.takeOffer());

        assertThat(popupTexts()).contains(Res.get("trade.error.makerVersionBelowMinRequired", "2.1.14"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupScene(), "take-offer-maker-version-below-min-popup"));
        verify(muSigService, never()).takeOffer(any());
        assertThat(controller.getModel().getTakeOfferStatus().get())
                .isEqualTo(MuSigTakeOfferReviewModel.TakeOfferStatus.NOT_STARTED);
    }

    private Scene popupScene() {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.getScene() != null)
                .map(Window::getScene)
                .findFirst()
                .orElseThrow();
    }

    private void assertNoTrade() throws Exception {
        verify(muSigService, never()).takerCreatesProtocol(any(), any(), any(), any(), any(), any(), any(Long.class));
        verify(muSigService, never()).takeOffer(any());
        assertThat(controller.getModel().getTakeOfferStatus().get())
                .isEqualTo(MuSigTakeOfferReviewModel.TakeOfferStatus.NOT_STARTED);
    }

    private static MuSigOffer offer() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(MarketRepository.getUSDBitcoinMarket());
        when(offer.getTakersDisplayDirection()).thenReturn(Direction.BUY);
        when(offer.getTakersDirection()).thenReturn(Direction.BUY);
        when(offer.getDirection()).thenReturn(Direction.SELL);
        return offer;
    }

    // The texts of the shown popups
    private List<String> popupTexts() {
        List<String> texts = new ArrayList<>();
        onFx(() -> Window.getWindows().stream()
                .filter(window -> window != stage && window.getScene() != null)
                .forEach(window -> collectTexts(window.getScene().getRoot(), texts)));
        return texts;
    }

    private static void collectTexts(Node node, List<String> texts) {
        if (node instanceof Labeled labeled) {
            texts.add(labeled.getText());
        } else if (node instanceof Text text) {
            texts.add(text.getText());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collectTexts(child, texts));
        }
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
