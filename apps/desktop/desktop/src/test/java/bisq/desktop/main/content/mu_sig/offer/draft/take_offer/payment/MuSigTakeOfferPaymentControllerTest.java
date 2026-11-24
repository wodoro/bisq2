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

package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.payment;

import bisq.account.accounts.Account;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.monetary.Fiat;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.ChipButton;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.mu_sig.use_case.take_offer.amount.TakeOfferAmountService;
import bisq.offer.mu_sig.use_case.take_offer.payment_method.TakeOfferPaymentMethodService;
import bisq.settings.SettingsService;
import com.google.common.collect.ImmutableMap;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTakeOfferPaymentControllerTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");

    private final PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
    private final PaymentMethod<?> sepa = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA);
    private final TakeOfferUseCase takeOfferUseCase = mock(TakeOfferUseCase.class);
    private final TakeOfferPaymentMethodService paymentMethodService = mock(TakeOfferPaymentMethodService.class);
    private final TakeOfferAmountService amountService = new TakeOfferAmountService();
    private final Map<PaymentMethod<?>, List<Account<?, ?>>> accounts = new HashMap<>();
    private List<PaymentMethod<?>> offeredMethods = List.of(halCash, sepa);
    private MuSigTakeOfferPaymentView view;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        accounts.put(halCash, List.of(account(halCash)));
        accounts.put(sepa, List.of(account(sepa)));
        when(takeOfferUseCase.getPaymentMethodService()).thenReturn(paymentMethodService);
        when(takeOfferUseCase.getAmountService()).thenReturn(amountService);
        when(takeOfferUseCase.isPaymentMethodAdmissible(any())).thenReturn(true);
        when(takeOfferUseCase.findBlockingAmountStep(any())).thenReturn(Optional.empty());
        when(paymentMethodService.getAccountsByPaymentMethod()).thenReturn(ImmutableMap.copyOf(accounts));
        when(paymentMethodService.getSelectedAccountByPaymentMethod()).thenReturn(ImmutableMap.of());
        when(paymentMethodService.findTakerSidePaymentMethodSpec(any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> stage.close());
        }
        WaitForAsyncUtils.waitForFxEvents();
        Transitions.setSettingsService(null);
    }

    // Rule 6 of payment-method-amount-step.md. The reason is also shown as text, as a tooltip cannot be reached by
    // keyboard.
    @Test
    void aMethodWhichItsStepExcludesShowsTheStepAsTheReason() {
        excludeByStep(halCash);
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            Label reason = view.amountStepReason();
            assertThat(reason.isVisible()).isTrue();
            assertThat(reason.getText())
                    .isEqualTo(Res.get("muSig.offer.taker.payment.methodNotAdmissible.amountStep", "HalCash", "10 EUR"));
            assertThat(ViewSnapshots.isShownInFull(reason)).isTrue();
            assertThat(ViewSnapshots.isInside(reason, stage.getScene())).isTrue();
            // Centered below the method buttons like the subtitle above them
            Node text = reason.lookup(".text");
            assertThat(text.localToScene(text.getLayoutBounds()).getCenterX())
                    .isCloseTo(stage.getScene().getWidth() / 2, within(2d));
            assertThat(chipOf(halCash).getOpacity()).isLessThan(1);
            assertThat(tooltipOf(chipOf(halCash)).getText()).isEqualTo(reason.getText());
            assertThat(chipOf(sepa).getOpacity()).isEqualTo(1);
            assertThat(tooltipOf(chipOf(sepa))).isNull();
        });
    }

    // Another reason than the step keeps its own text, as a tooltip
    @Test
    void aMethodWhichItsLimitExcludesShowsNoStep() {
        when(takeOfferUseCase.isPaymentMethodAdmissible(halCash)).thenReturn(false);
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.amountStepReason().isVisible()).isFalse();
            assertThat(chipOf(halCash).getOpacity()).isLessThan(1);
            assertThat(tooltipOf(chipOf(halCash)).getText())
                    .isEqualTo(Res.get("muSig.offer.taker.payment.methodNotAdmissible", "HalCash"));
        });
    }

    // With one method the account list takes the place of the buttons
    @Test
    void theOnlyMethodWhichItsStepExcludesShowsTheStepAsTheReason() {
        offeredMethods = List.of(halCash);
        PaymentMethodSpec<?> spec = specOf(halCash);
        doReturn(Optional.of(spec)).when(paymentMethodService).findTakerSidePaymentMethodSpec(halCash);
        excludeByStep(halCash);
        show();

        String reason = Res.get("muSig.offer.taker.payment.methodNotAdmissible.amountStep", "HalCash", "10 EUR");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.singlePaymentMethodAccounts().isVisible()).isTrue();
            assertThat(view.singlePaymentMethodAccounts().getOpacity()).isLessThan(1);
            assertThat(view.singlePaymentMethodAccounts().getTooltip().getText()).isEqualTo(reason);
            assertThat(view.amountStepReason().isVisible()).isTrue();
            assertThat(view.amountStepReason().getText()).isEqualTo(reason);
            assertThat(ViewSnapshots.isInside(view.amountStepReason(), stage.getScene())).isTrue();
            ViewSnapshots.writeIfRequested(stage.getScene(), "take-payment-single-method-step");
        });

        when(takeOfferUseCase.isPaymentMethodAdmissible(halCash)).thenReturn(true);
        amountService.markConstraintsRecomputed();
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.singlePaymentMethodAccounts().getOpacity()).isEqualTo(1);
            assertThat(view.singlePaymentMethodAccounts().getTooltip()).isNull();
            assertThat(view.amountStepReason().isVisible()).isFalse();
        });
    }

    @Test
    void theStepOfAMethodWithoutAnAccountIsNotTold() {
        accounts.remove(halCash);
        when(paymentMethodService.getAccountsByPaymentMethod()).thenReturn(ImmutableMap.copyOf(accounts));
        excludeByStep(halCash);
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.amountStepReason().isVisible()).isFalse();
            assertThat(chipOf(halCash).getOpacity()).isLessThan(1);
        });
    }

    // A price move changes the fiat range of the offer while the step is shown
    @Test
    void theReasonFollowsTheDomain() {
        show();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.amountStepReason().isVisible()).isFalse();
            assertThat(view.amountStepReason().isManaged()).isFalse();
        });

        excludeByStep(halCash);
        amountService.markConstraintsRecomputed();
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(view.amountStepReason().isVisible()).isTrue());

        when(takeOfferUseCase.isPaymentMethodAdmissible(halCash)).thenReturn(true);
        amountService.markConstraintsRecomputed();
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(view.amountStepReason().isVisible()).isFalse());
    }

    // Tooltip.install keeps it in the properties of the node
    private static Tooltip tooltipOf(Node node) {
        return (Tooltip) node.getProperties().get("javafx.scene.control.Tooltip");
    }

    private ChipButton chipOf(PaymentMethod<?> paymentMethod) {
        return view.paymentMethodActions().get(paymentMethod.getPaymentRailName()).getChipButton();
    }

    private void excludeByStep(PaymentMethod<?> paymentMethod) {
        when(takeOfferUseCase.isPaymentMethodAdmissible(paymentMethod)).thenReturn(false);
        when(takeOfferUseCase.findBlockingAmountStep(paymentMethod))
                .thenReturn(Optional.of(Fiat.fromFaceValue(10, "EUR")));
    }

    private void show() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTakeOfferPaymentController controller = new MuSigTakeOfferPaymentController(mock(ServiceProvider.class),
                    takeOfferUseCase, visible -> {
            });
            controller.init(offer());
            view = controller.getView();
            view.getRoot().setMaxHeight(423);
            stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 840, 423);
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    private MuSigOffer offer() {
        List<PaymentMethodSpec<?>> specs = new ArrayList<>();
        offeredMethods.forEach(paymentMethod -> specs.add(specOf(paymentMethod)));
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(BTC_EUR);
        when(offer.getDisplayDirection()).thenReturn(Direction.SELL);
        when(offer.getTakersDisplayDirection()).thenReturn(Direction.BUY);
        when(offer.getQuoteSidePaymentMethodSpecs()).thenReturn(specs);
        return offer;
    }

    private static PaymentMethodSpec<?> specOf(PaymentMethod<?> paymentMethod) {
        PaymentMethodSpec<?> spec = mock(PaymentMethodSpec.class);
        when(spec.getPaymentMethod()).thenAnswer(invocation -> paymentMethod);
        return spec;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Account<?, ?> account(PaymentMethod<?> paymentMethod) {
        Account account = mock(Account.class);
        when(account.getPaymentMethod()).thenReturn(paymentMethod);
        when(account.getAccountName()).thenReturn("Account");
        return account;
    }
}
