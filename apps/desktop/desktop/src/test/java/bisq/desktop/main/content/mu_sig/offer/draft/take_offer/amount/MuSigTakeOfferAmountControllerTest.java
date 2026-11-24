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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount;

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.TradeAmount;
import bisq.common.observable.Observable;
import bisq.desktop.common.Browser;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.mu_sig.use_case.take_offer.amount.TakeOfferAmountService;
import bisq.presentation.formatters.AmountFormatter;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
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
import java.util.Optional;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BU-22: a buyer who takes a range offer in a fiat market sees the user-specific limit with a Learn more link. The
 * overlay explains the account age limit and offers neither the reputation button nor the reputation wiki page. The
 * step is shown at the size of the take offer wizard content (840 x 423).
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Browser", mode = ResourceAccessMode.READ_WRITE)
class MuSigTakeOfferAmountControllerTest {
    private static final double CONTENT_WIDTH = 840;
    private static final double CONTENT_HEIGHT = 423;
    private static final TradeAmount LIMIT = new TradeAmount(Coin.asBtcFromValue(448_858), Fiat.fromFaceValue(500, "USD"));

    private final TakeOfferAmountService amountService = new TakeOfferAmountService();
    private final List<Boolean> navigationButtonsVisible = new ArrayList<>();
    private Optional<PaymentMethodAmountStep> selectedAmountStep = Optional.empty();
    private MuSigTakeOfferAmountController controller;
    private MuSigTakeOfferAmountView view;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        // The overlay asks Browser whether hyperlinks get copied instead of opened
        Browser.initialize(null, settingsService, mock(DontShowAgainService.class));
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> stage.close());
        }
        WaitForAsyncUtils.waitForFxEvents();
        Browser.initialize(null, null, null);
        Transitions.setSettingsService(null);
    }

    @Test
    void aBuyerWithALimitCanOpenTheAccountAgeOverlayAndCloseIt() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        show();
        String overlayInfo = Res.get("muSig.offer.create.amount.limitInfo.overlay.buyer",
                AmountFormatter.formatAmountWithCode(LIMIT.getQuoteSideAmount(), true));

        onFx(() -> {
            assertThat(view.learnMoreAction().isVisible()).isTrue();
            assertThat(view.learnMoreAction().isManaged()).isTrue();
            assertThat(view.learnMoreAction().getText()).isEqualTo(Res.get("muSig.offer.create.amount.limitInfo.learnMore"));
            assertThat(view.amountLimitInfoOverlayInfo().getText()).isEqualTo(overlayInfo);
            assertThat(overlayInfo.toLowerCase()).doesNotContain("reputation");
            assertThat(view.getOverlay().isVisible()).isFalse();

            view.learnMoreAction().fire();
            ViewSnapshots.layout(stage.getScene());

            assertThat(view.getOverlay().isVisible()).isTrue();
            assertThat(navigationButtonsVisible).containsExactly(false);
            assertThat(labels(view.getOverlay()))
                    .anyMatch(label -> label.getText().equals(Res.get("muSig.offer.create.amount.limitInfo.overlay.headline")))
                    .noneMatch(label -> label.getText().equals(Res.get("muSig.offer.wizard.amount.limitInfo.overlay.headline")));
            assertThat(view.linkToWiki().isVisible()).isFalse();
            assertThat(view.linkToWiki().isManaged()).isFalse();
            assertThat(view.linkToWikiText().isVisible()).isFalse();
            assertThat(view.linkToWikiText().isManaged()).isFalse();
            assertThat(view.learnHowToBuildReputationBox().isVisible()).isFalse();
            assertThat(view.learnHowToBuildReputationBox().isManaged()).isFalse();
            assertThat(ViewSnapshots.isShownInFull(view.amountLimitInfoOverlayInfo())).isTrue();
            assertThat(ViewSnapshots.isInside(view.amountLimitInfoOverlayInfo(), stage.getScene())).isTrue();
            assertThat(ViewSnapshots.isInside(view.closeOverlayButton(), stage.getScene())).isTrue();
            ViewSnapshots.writeIfRequested(stage.getScene(), "take-amount-limit-overlay");

            view.closeOverlayButton().fire();

            assertThat(controller.getIsOverlayVisible().get()).isFalse();
            assertThat(navigationButtonsVisible).containsExactly(false, true);
            return null;
        });
    }

    // The link sits on the line of the limit sentence, as in the create offer amount step
    @Test
    void theLinkIsAlignedWithTheLimitSentence() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        show();

        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            double infoCenterY = view.amountLimitInfo().localToScene(view.amountLimitInfo().getBoundsInLocal()).getCenterY();
            double linkCenterY = view.learnMoreAction().localToScene(view.learnMoreAction().getBoundsInLocal()).getCenterY();
            assertThat(linkCenterY).isCloseTo(infoCenterY, within(1d));
            return null;
        });
    }

    @Test
    void withoutALimitTheInfoAndTheLinkAreHidden() {
        show();

        onFx(() -> {
            assertThat(view.learnMoreAction().isVisible()).isFalse();
            assertThat(view.learnMoreAction().isManaged()).isFalse();
            assertThat(view.amountLimitInfoOverlayInfo().getText()).isEmpty();
            return null;
        });
    }

    // The step observes the limit while it is shown. When the limit becomes empty, the info, the link and the overlay
    // text of the earlier limit go with it
    @Test
    void aLimitWhichGoesAwayClearsTheInfoTheLinkAndTheOverlayText() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        show();
        onFx(() -> {
            assertThat(view.learnMoreAction().isVisible()).isTrue();
            assertThat(view.amountLimitInfoOverlayInfo().getText()).isNotEmpty();
            return null;
        });

        amountService.setUserSpecificTradeAmountLimit(Optional.empty());
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> {
            assertThat(view.learnMoreAction().isVisible()).isFalse();
            assertThat(view.learnMoreAction().isManaged()).isFalse();
            assertThat(view.amountLimitInfoOverlayInfo().getText()).isEmpty();
            return null;
        });
    }

    // A payment method whose amounts are multiples of a step shows a note above the limit. The note follows the domain,
    // as the step of the wizard stays open while the selection can be computed again.
    @Test
    void aSteppedPaymentMethodShowsItsNoteAndAnotherMethodShowsNone() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        selectedAmountStep = Optional.of(new PaymentMethodAmountStep(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH), Fiat.fromFaceValue(10, "EUR")));
        show();

        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            assertThat(view.amountStepNote().isVisible()).isTrue();
            assertThat(view.amountStepNote().getText())
                    .isEqualTo(Res.get("muSig.offer.taker.amount.amountStep.note", "HalCash", "10 EUR"));
            assertThat(ViewSnapshots.isShownInFull(view.amountStepNote())).isTrue();
            assertThat(ViewSnapshots.isInside(view.amountStepNote(), stage.getScene())).isTrue();
            assertThat(ViewSnapshots.isInside(view.amountLimitInfo(), stage.getScene())).isTrue();
            return null;
        });

        selectedAmountStep = Optional.empty();
        amountService.markConstraintsRecomputed();
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> {
            assertThat(view.amountStepNote().isVisible()).isFalse();
            assertThat(view.amountStepNote().isManaged()).isFalse();
            return null;
        });
    }

    // The wizard calls reset() when it closes and init() when it opens the next offer; the link texts come back
    @Test
    void theLinkTextsAreSetAgainWhenTheNextOfferIsTaken() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            StackPane parent = (StackPane) stage.getScene().getRoot();
            parent.getChildren().clear();
            controller.reset();
            controller.init(offer());
            parent.getChildren().add(view.getRoot());
        });
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> {
            assertThat(view.learnMoreAction().getText()).isEqualTo(Res.get("muSig.offer.create.amount.limitInfo.learnMore"));
            assertThat(view.linkToWikiText().getText())
                    .isEqualTo(Res.get("muSig.offer.create.amount.limitInfo.overlay.linkToWikiText"));
            return null;
        });
    }

    @Test
    void detachingTheViewUnbindsTheWikiLink() {
        amountService.setUserSpecificTradeAmountLimit(Optional.of(LIMIT));
        show();

        onFx(() -> {
            ((StackPane) stage.getScene().getRoot()).getChildren().clear();
            return null;
        });
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> {
            assertThat(view.linkToWiki().visibleProperty().isBound()).isFalse();
            assertThat(view.linkToWikiText().managedProperty().isBound()).isFalse();
            return null;
        });
    }

    private void show() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            TakeOfferUseCase takeOfferUseCase = mock(TakeOfferUseCase.class, RETURNS_DEEP_STUBS);
            doReturn(amountService).when(takeOfferUseCase).getAmountService();
            doAnswer(invocation -> selectedAmountStep).when(takeOfferUseCase).findSelectedAmountStep();
            doReturn(Optional.empty()).when(takeOfferUseCase).findAmountStepAsSliderDistance();
            when(takeOfferUseCase.toInputAmount(any())).thenAnswer(invocation ->
                    ((TradeAmount) invocation.getArgument(0)).getQuoteSideAmount());

            controller = new MuSigTakeOfferAmountController(takeOfferUseCase, navigationButtonsVisible::add);
            view = controller.getView();
            controller.init(offer());
            StackPane root = view.getRoot();
            root.setMinHeight(CONTENT_HEIGHT);
            root.setMaxHeight(CONTENT_HEIGHT);
            stage = ViewSnapshots.show(root, "bisq-content-bg", CONTENT_WIDTH, CONTENT_HEIGHT);
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    private static MuSigOffer offer() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(MarketRepository.getUSDBitcoinMarket());
        when(offer.getTakersDisplayDirection()).thenReturn(Direction.BUY);
        return offer;
    }

    private static List<Labeled> labels(Parent parent) {
        List<Labeled> result = new ArrayList<>();
        for (Node child : parent.getChildrenUnmodifiable()) {
            if (child instanceof Labeled labeled) {
                result.add(labeled);
            }
            if (child instanceof Parent childParent) {
                result.addAll(labels(childParent));
            }
        }
        return result;
    }

    private static <T> T onFx(Callable<T> task) {
        List<T> result = new ArrayList<>(1);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            try {
                result.add(task.call());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return result.get(0);
    }
}
