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

import bisq.account.accounts.Account;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.Direction;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigTriggerPriceException;
import bisq.offer.mu_sig.TriggerPriceRefusal;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.DraftSnapshot;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.user.banned.RateLimitExceededException;
import com.google.common.collect.ImmutableMap;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.layout.GridPane;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferReviewControllerTest {
    private MuSigService muSigService;
    private MuSigOffer offer;
    private CompletableFuture<BroadcastResult> publishResult;
    private final List<Boolean> mainButtonsVisible = new ArrayList<>();
    private final List<NavigationTarget> closedTo = new ArrayList<>();
    private MuSigCreateOfferReviewController controller;
    private CreateOfferUseCase createOfferUseCase;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        muSigService = mock(MuSigService.class);
        when(muSigService.getSelectedMuSigOffer()).thenReturn(new Observable<>());
        offer = mock(MuSigOffer.class);
        publishResult = new CompletableFuture<>();
        when(muSigService.publishOffer(offer)).thenReturn(publishResult);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);

        createOfferUseCase = mock(CreateOfferUseCase.class);
        WaitForAsyncUtils.asyncFx(() -> {
            controller = new MuSigCreateOfferReviewController(serviceProvider,
                    createOfferUseCase,
                    mainButtonsVisible::add,
                    closedTo::add);
            // What initialize() sets for a draft whose accounts can go to the peer
            controller.getModel().setOffer(offer);
            controller.getModel().setAccountsShareableWithPeer(true);
            // The review itself is not shown: it needs the data of a complete draft, and the popups need only an owner
            StackPane container = new StackPane();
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

    // The Create offer button and the Enter key both publish; a second call must not add and broadcast the offer again
    @Test
    void aSecondPublishWhileTheFirstRunsPublishesNothing() throws Exception {
        onFx(() -> controller.publishOffer());
        onFx(() -> controller.publishOffer());

        verify(muSigService, times(1)).publishOffer(offer);
        assertThat(controller.getModel().isPublishInFlight()).isTrue();
    }

    @Test
    void aPublishedOfferShowsTheSuccessAndIsNotPublishedAgain() throws Exception {
        onFx(() -> controller.publishOffer());

        onFx(() -> publishResult.complete(new BroadcastResult()));

        assertThat(controller.getModel().getShowCreateOfferSuccess().get()).isTrue();
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(mainButtonsVisible).containsExactly(false);
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(1)).publishOffer(offer);
    }

    // The offer is in My offers already (MuSigOfferService.publishAndAddOffer adds it before the broadcast), so the
    // user is told so and taken there, instead of a review which looks as if nothing happened
    @Test
    void aFailedBroadcastIsReportedAndLeadsToMyOffers() throws Exception {
        onFx(() -> controller.publishOffer());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> publishResult.completeExceptionally(new RuntimeException("no peers")));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().getShowCreateOfferSuccess().get()).isFalse();
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(closedTo).isEmpty();
        // The cause is logged, not shown
        assertThat(popupTexts()).noneMatch(text -> text.contains("no peers"))
                .anyMatch(text -> text.startsWith("Your offer is saved in 'My offers'"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-publish-failed-popup"));

        onFx(() -> popupButton(Res.get("action.close")).fire());
        assertThat(closedTo).containsExactly(NavigationTarget.MU_SIG_MY_OFFERS);
    }

    // A publish refused before anything was added can be tried again, for example after the rate limit passed
    @Test
    void aRefusedPublishCanBeTriedAgain() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(new RateLimitExceededException("limit"));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(2)).publishOffer(offer);
    }

    // HenrikJannsen-r1-1: an unchecked exception (MuSig switched off after the review opened) must not leave the
    // in-flight guard set, which made Create offer and Enter do nothing from then on
    @Test
    void anUncheckedExceptionIsReportedAndThePublishCanBeTriedAgain() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(new IllegalArgumentException("not activated"));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(closedTo).isEmpty();
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-publish-error-popup"));
        onFx(() -> popupButton(Res.get("action.close")).fire());
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(2)).publishOffer(offer);
    }

    // A restricted node publishes no offer (trade-restrictions.md rule 1d); the user sees the text of the restriction,
    // not the generic publish error, and can publish once the restriction has ended
    @Test
    void aPublishRefusedByATradeRestrictionShowsTheTextOfTheRestriction() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(TradeRestrictedException.haltTrading())
                .thenThrow(TradeRestrictedException.minVersionRequired("9.9.9"));

        onFx(() -> controller.publishOffer());

        assertThat(popupTexts()).contains(Res.get("trade.error.tradingHalted"));
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(closedTo).isEmpty();
        onFx(() -> popupButton(Res.get("action.close")).fire());

        onFx(() -> controller.publishOffer());

        assertThat(popupTexts()).contains(Res.get("trade.error.minVersionRequired", "9.9.9"));
        onFx(() -> popupButton(Res.get("action.close")).fire());
        verify(muSigService, times(2)).publishOffer(offer);
    }

    // The offer domain refuses such an offer too (MuSigOfferService.publishAndAddOffer); its refusal gets the same text
    // and not the generic publish error
    @Test
    void aRefusalOfTheOfferDomainForAnAccountWhichCannotBeSharedIsExplained() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(new MuSigOfferAccountNotShareableException("offer-id"));

        onFx(() -> controller.publishOffer());

        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        onFx(() -> popupButton(Res.get("action.close")).fire());
    }

    // The market price can move between the amount step, which checked the draft, and the review
    @Test
    void anOfferWhoseReviewedAmountDoesNotFitTheStepIsNotPublished() throws Exception {
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 49_980));
        onFx(() -> controller.initialize());

        onFx(() -> controller.publishOffer());

        // One label per paragraph or one for both, so the first sentence is enough
        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.review.amountStep", "HalCash", "10 EUR"));
        verify(muSigService, never()).publishOffer(any());
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
    }

    @Test
    void anOfferWhoseReviewedAmountFitsTheStepIsPublished() throws Exception {
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 50_000));
        onFx(() -> controller.initialize());

        onFx(() -> controller.publishOffer());

        verify(muSigService, times(1)).publishOffer(offer);
    }

    @Test
    void anOfferWithATriggerPriceIsPublishedTogetherWithIt() throws Exception {
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(45_000, "EUR");
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 50_000));
        when(createOfferUseCase.getTriggerPrice()).thenReturn(Optional.of(triggerPrice));
        when(muSigService.publishOffer(offer, triggerPrice)).thenReturn(publishResult);

        onFx(() -> controller.initialize());
        onFx(() -> controller.publishOffer());

        verify(muSigService).publishOffer(offer, triggerPrice);
        verify(muSigService, never()).publishOffer(any());
        assertThat(controller.getModel().getTriggerPriceWithCode()).contains("45000.00", "BTC/EUR");
        assertThat(controller.getModel().getTriggerPriceDetails())
                .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.condition.below"));
    }

    // The market price met it after the price step. Nothing was added, so the maker can go back and change it.
    @Test
    void aTriggerPriceWhichIsRefusedAtThePublishIsExplained() throws Exception {
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(45_000, "EUR");
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 50_000));
        when(createOfferUseCase.getTriggerPrice()).thenReturn(Optional.of(triggerPrice));
        when(muSigService.publishOffer(offer, triggerPrice)).thenThrow(new MuSigTriggerPriceException(
                new TriggerPriceRefusal(MuSigTriggerPriceException.Reason.ALREADY_MET,
                        Optional.of(PriceQuote.fromFiatPrice(44_000, "EUR"))), "offer-id"));

        onFx(() -> controller.initialize());
        onFx(() -> controller.publishOffer());

        assertThat(popupTexts()).contains(
                Res.get("muSig.offer.create.review.triggerPrice.alreadyMet.below", "44000.00 BTC/EUR"));
        assertThat(popupTexts()).noneMatch(text -> text.contains("45000"));
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
    }

    // The stored direction decides, which is the one of the Bitcoin side: the draft shows buying XMR, and its offer is
    // deactivated above the trigger price
    @Test
    void theTriggerPriceOfAnXmrOfferNamesTheSideOfTheOffer() throws Exception {
        PriceQuote triggerPrice = PriceQuote.fromAltCoinPrice(0.0035, "XMR");
        reviewXmrBuyDraftWithAMarketPrice();
        when(createOfferUseCase.getTriggerPrice()).thenReturn(Optional.of(triggerPrice));
        when(muSigService.publishOffer(offer, triggerPrice)).thenThrow(new MuSigTriggerPriceException(
                new TriggerPriceRefusal(MuSigTriggerPriceException.Reason.ALREADY_MET,
                        Optional.of(PriceQuote.fromAltCoinPrice(0.0036, "XMR"))), "offer-id"));

        onFx(() -> controller.initialize());
        assertThat(controller.getModel().getTriggerPriceWithCode()).contains("0.0035", "XMR/BTC");
        assertThat(controller.getModel().getTriggerPriceDetails())
                .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.condition.above"));

        onFx(() -> controller.publishOffer());
        assertThat(popupTexts()).contains(
                Res.get("muSig.offer.create.review.triggerPrice.alreadyMet.above", "0.00360000 XMR/BTC"));
    }

    @Test
    void aLaterReviewWithoutATriggerPricePublishesWithoutOne() throws Exception {
        controller.getModel().setTriggerPrice(Optional.of(PriceQuote.fromFiatPrice(45_000, "EUR")));
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 50_000));

        onFx(() -> controller.initialize());
        onFx(() -> controller.publishOffer());

        verify(muSigService).publishOffer(offer);
        verify(muSigService, never()).publishOffer(any(), any());
    }

    // The row shows only with a trigger price, and each visit of the review decides again
    @Test
    void theTriggerPriceRowFollowsTheDraftOfEachVisit() {
        reviewHalCashDraft(new BaseSideRangeAmountSpec(30_000, 50_000));
        onFx(() -> {
            MuSigCreateOfferReviewView view = controller.getView();
            StackPane container = (StackPane) stage.getScene().getRoot();
            controller.initialize();
            container.getChildren().setAll(view.getRoot());
            List<Integer> rows = rowIndexes(view);
            assertThat(view.triggerPrice().getScene()).isNull();
            container.getChildren().clear();

            when(createOfferUseCase.getTriggerPrice()).thenReturn(Optional.of(PriceQuote.fromFiatPrice(45_000, "EUR")));
            for (int visit = 0; visit < 2; visit++) {
                controller.initialize();
                container.getChildren().setAll(view.getRoot());
                assertThat(view.triggerPrice().getScene()).isNotNull();
                assertThat(view.triggerPriceDetails().getText())
                        .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.condition.below"));
                container.getChildren().clear();
            }

            when(createOfferUseCase.getTriggerPrice()).thenReturn(Optional.empty());
            controller.initialize();
            container.getChildren().setAll(view.getRoot());
            assertThat(view.triggerPrice().getScene()).isNull();
            assertThat(rowIndexes(view)).isEqualTo(rows);
            container.getChildren().clear();
        });
    }

    private static List<Integer> rowIndexes(MuSigCreateOfferReviewView view) {
        return view.getRoot().getChildren().stream()
                .filter(GridPane.class::isInstance)
                .flatMap(gridPane -> ((GridPane) gridPane).getChildren().stream())
                .map(GridPane::getRowIndex)
                .toList();
    }

    // BT-31: the account payload goes to the taker whole, so an offer backed by an account which carries a Monero private
    // view key is not published; the trade service would reject every take of it
    @Test
    void anOfferWithAnAccountWhichCannotBeSharedWithThePeerIsNotPublished() throws Exception {
        controller.getModel().setAccountsShareableWithPeer(false);
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-account-secret-not-shareable-popup"));
        verify(muSigService, never()).publishOffer(any());
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
    }

    // AccountUtils.canShareWithPeer refuses an account because of the stored private view key alone, also without
    // subaddresses, so both refusal texts name the key as the cause and give a remedy which removes it
    @Test
    void theRefusalTextsNameTheStoredPrivateViewKeyAsTheCause() {
        for (String key : List.of("muSig.offer.create.accountSecretNotShareable.warning",
                "muSig.offer.taker.accountSecretNotShareable.warning")) {
            assertThat(Res.get(key))
                    .contains("stores the private view key")
                    .contains("new Monero account, which stores no private view key")
                    .doesNotContain("without subaddresses");
        }
    }

    // The same refusal through initialize(), which asks the offer domain about the offer of the draft. The answer of
    // the domain decides, not the payload of the draft, which only keeps the fixture realistic; the domain rule itself
    // (AccountUtils.canShareWithPeer over every account of the offer) is pinned by MuSigOfferServiceAccountShareTest.
    @Test
    void aRefusalOfTheAccountsByTheOfferDomainShowsTheAccountTextAndIsNotPublished() throws Exception {
        reviewXmrDraft(moneroPayloadWithPrivateViewKey());
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.initialize());
        assertThat(controller.getModel().isAccountsShareableWithPeer()).isFalse();
        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
        verify(muSigService, never()).publishOffer(any());
    }

    @Test
    void anOfferWhoseAccountsTheOfferDomainAllowsIsPublished() throws Exception {
        reviewXmrDraft(moneroPayloadWithoutPrivateViewKey());
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(true);

        onFx(() -> controller.initialize());
        assertThat(controller.getModel().isAccountsShareableWithPeer()).isTrue();
        onFx(() -> controller.publishOffer());

        verify(muSigService, times(1)).publishOffer(offer);
    }

    // One rule: the review does not judge the accounts of the draft itself. If the offer domain refuses an offer whose
    // draft accounts look shareable, the review refuses it before the publish.
    @Test
    void theReviewTakesTheAccountRuleFromTheOfferDomain() throws Exception {
        reviewXmrDraft(moneroPayloadWithoutPrivateViewKey());
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);

        onFx(() -> controller.initialize());
        onFx(() -> controller.publishOffer());

        verify(muSigService).canShareAccountsWithPeer(offer);
        assertThat(controller.getModel().isAccountsShareableWithPeer()).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
        verify(muSigService, never()).publishOffer(any());
    }

    @Test
    void aResetReviewDoesNotPublishUntilTheAccountsAreCheckedAgain() throws Exception {
        onFx(() -> controller.getModel().reset());

        assertThat(controller.getModel().isAccountsShareableWithPeer()).isFalse();
        onFx(() -> controller.publishOffer());
        verify(muSigService, never()).publishOffer(any());
    }

    // setUp left the offer and the account check of an earlier visit of the review. When the checks of the next visit
    // throw, that offer is not published, and the user gets the generic text instead of the Monero specific one.
    @Test
    void aReviewWhoseChecksThrewDoesNotPublishTheOfferOfAnEarlierVisit() throws Exception {
        when(createOfferUseCase.getHandoff()).thenReturn(Optional.empty());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> assertThatThrownBy(() -> controller.initialize()).isInstanceOf(IllegalStateException.class));
        onFx(() -> controller.publishOffer());

        verify(muSigService, never()).publishOffer(any());
        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupTexts()).contains(Res.get("muSig.offer.create.publishError.warning"))
                .doesNotContain(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-review-not-complete-popup"));
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
    }

    // Undoes the shortcut of setUp, so that only initialize() decides
    private void reviewXmrDraft(MoneroAccountPayload payload) {
        controller.getModel().setAccountsShareableWithPeer(false);
        CryptoPaymentMethod xmr = new CryptoPaymentMethod("XMR");
        Account<?, ?> monero = mock(Account.class);
        doReturn(payload).when(monero).getAccountPayload();
        doReturn(xmr).when(monero).getPaymentMethod();
        when(monero.getAccountName()).thenReturn("XMR account");
        when(createOfferUseCase.getHandoff()).thenReturn(Optional.of(xmrHandoff(xmr, monero)));
        when(muSigService.createAndGetMuSigOffer(any(), any(), any(), any(), any(), any(), any())).thenReturn(offer);
        // The review formats the maker's fee from the offer
        when(offer.getMarket()).thenReturn(MarketRepository.getXmrBtcMarket());
        when(offer.getDirection()).thenReturn(Direction.SELL);
        doReturn(List.of(new CollateralOption(0.25, 0.25))).when(offer).getOfferOptions();
    }

    private void reviewXmrBuyDraftWithAMarketPrice() {
        Market market = MarketRepository.getXmrBtcMarket();
        CryptoPaymentMethod xmr = new CryptoPaymentMethod("XMR");
        Account<?, ?> account = mock(Account.class);
        doReturn(xmr).when(account).getPaymentMethod();
        when(account.getAccountName()).thenReturn("XMR account");
        AmountSpec amountSpec = new QuoteSideFixedAmountSpec(500_000);
        PriceSpec priceSpec = new MarketPriceSpec();
        Optional<PriceQuote> price = Optional.of(PriceQuote.fromAltCoinPrice(0.003, "XMR"));
        List<OfferOption> offerOptions = List.of(new CollateralOption(0.25, 0.25));
        DraftSnapshot snapshot = new DraftSnapshot(market, Direction.BUY, amountSpec, priceSpec,
                ImmutableMap.of(xmr, account), price, price, 0);
        when(createOfferUseCase.getHandoff()).thenReturn(Optional.of(new CreateOfferUseCase.Handoff("offer-id",
                Direction.SELL, market, amountSpec, priceSpec, List.of(xmr), offerOptions, snapshot)));
        when(muSigService.createAndGetMuSigOffer(any(), any(), any(), any(), any(), any(), any())).thenReturn(offer);
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(true);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getDirection()).thenReturn(Direction.SELL);
        doReturn(offerOptions).when(offer).getOfferOptions();
    }

    // At 50,000 EUR per BTC, 20,000 sat are 10 EUR
    private void reviewHalCashDraft(AmountSpec amountSpec) {
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
        Account<?, ?> account = mock(Account.class);
        doReturn(halCash).when(account).getPaymentMethod();
        when(account.getAccountName()).thenReturn("HalCash account");
        PriceSpec priceSpec = new MarketPriceSpec();
        Optional<PriceQuote> price = Optional.of(PriceQuote.fromFiatPrice(50_000, "EUR"));
        List<OfferOption> offerOptions = List.of(new CollateralOption(0.25, 0.25));
        DraftSnapshot snapshot = new DraftSnapshot(market, Direction.SELL, amountSpec, priceSpec,
                ImmutableMap.of(halCash, account), price, price, 0);
        when(createOfferUseCase.getHandoff()).thenReturn(Optional.of(new CreateOfferUseCase.Handoff("offer-id",
                Direction.SELL, market, amountSpec, priceSpec, List.of(halCash), offerOptions, snapshot)));
        when(muSigService.createAndGetMuSigOffer(any(), any(), any(), any(), any(), any(), any())).thenReturn(offer);
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(true);
        // The review formats the maker's fee from the offer
        when(offer.getMarket()).thenReturn(market);
        when(offer.getDirection()).thenReturn(Direction.SELL);
        doReturn(offerOptions).when(offer).getOfferOptions();
    }

    private static MoneroAccountPayload moneroPayloadWithoutPrivateViewKey() {
        return new MoneroAccountPayload("monero-payload", new byte[32], "XMR", "address", false,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static MoneroAccountPayload moneroPayloadWithPrivateViewKey() {
        return new MoneroAccountPayload("monero-payload", new byte[32], "XMR", "address", false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of("main-address"),
                Optional.of("private-view-key"), Optional.of("sub-address"), Optional.of(0), Optional.of(1));
    }

    // A fixed amount XMR offer at a fixed price, as the create offer wizard hands it to the review
    private static CreateOfferUseCase.Handoff xmrHandoff(CryptoPaymentMethod xmr, Account<?, ?> account) {
        Market market = MarketRepository.getXmrBtcMarket();
        AmountSpec amountSpec = new QuoteSideFixedAmountSpec(500_000);
        PriceQuote price = PriceQuote.fromAltCoinPrice(0.003, "XMR");
        PriceSpec priceSpec = new FixPriceSpec(price);
        DraftSnapshot snapshot = new DraftSnapshot(market, Direction.SELL, amountSpec, priceSpec,
                ImmutableMap.of(xmr, account), Optional.of(price), Optional.of(price), 0);
        return new CreateOfferUseCase.Handoff("offer-id", Direction.SELL, market, amountSpec, priceSpec, List.of(xmr),
                List.of(new CollateralOption(0.25, 0.25)), snapshot);
    }

    private Button popupButton(String text) {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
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
