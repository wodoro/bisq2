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

package bisq.desktop.main.content.mu_sig.offer.my_offers;

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.DesktopModel;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.BisqMenuItem;
import bisq.desktop.components.controls.Switch;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.components.table.RichTableView;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferPolicyTexts;
import bisq.desktop.main.left.LeftNavView;
import bisq.desktop.testutil.DesktopUiTest;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigOfferAccountMissingException;
import bisq.mu_sig.MuSigService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigOfferPolicy;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigTriggerPriceMetException;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.presentation.formatters.PriceFormatter;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigNewTradesNotAllowedException;
import bisq.trade.mu_sig.NoUsableBurningmanSnapshotException;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.profile.UserProfile;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.testfx.api.FxRobot;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * My offers lists the own offers of the store, also the deactivated ones, and switches an offer through the facade.
 * The switch shows the state of the store, never the state which a click asked for (BU-20).
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMyOffersControllerTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    // The opacities of the dimmed data of a deactivated row in mu_sig.css
    private static final double RESTING_DIMMED_OPACITY = 0.6;
    private static final double HOVERED_OR_SELECTED_DIMMED_OPACITY = 0.75;
    private static final List<String> UNDIMMED_CELL_STYLE_CLASSES = List.of("mu-sig-my-offers-active-cell",
            "mu-sig-my-offers-trigger-price-cell", "mu-sig-my-offers-actions-cell");

    private final ObservableSet<MuSigOffer> myOffers = new ObservableSet<>();
    private final ObservableSet<String> deactivatedOfferIds = new ObservableSet<>();
    private final NetworkId makerNetworkId = networkId();
    private final ObservableHashMap<Market, MarketPrice> marketPrices = new ObservableHashMap<>();
    private MuSigService muSigService;
    private ServiceProvider serviceProvider;
    private MuSigMyOffersController controller;
    private Stage stage;
    private boolean activated;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(settingsService.getSelectedMuSigMarket()).thenReturn(new Observable<>(BTC_USD));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        muSigService = mock(MuSigService.class);
        when(muSigService.getObservableMyOffers()).thenReturn(myOffers);
        when(muSigService.getObservableDeactivatedOfferIds()).thenReturn(deactivatedOfferIds);
        when(muSigService.isDeactivated(any()))
                .thenAnswer(invocation -> deactivatedOfferIds.contains(invocation.<MuSigOffer>getArgument(0).getId()));
        when(muSigService.isNewTradesAllowed()).thenReturn(true);
        when(muSigService.findTriggerPrice(any())).thenReturn(Optional.empty());
        when(muSigService.canShareAccountsWithPeer(any())).thenReturn(true);
        when(muSigService.hasAccountForAnOfferedPaymentMethod(any())).thenReturn(true);
        when(muSigService.hasFreshMarketPrice(any())).thenReturn(true);
        MarketPriceService marketPriceService = mock(MarketPriceService.class, RETURNS_DEEP_STUBS);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPrices);

        serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
        when(serviceProvider.getUserService().getUserIdentityService().getMyUserProfileIds())
                .thenReturn(Set.of("my-profile"));
        when(serviceProvider.getUserService().getUserProfileService().findUserProfile(any()))
                .thenReturn(Optional.of(mock(UserProfile.class, RETURNS_DEEP_STUBS)));

        WaitForAsyncUtils.asyncFx(() -> {
            // The periodic refresh does not run within a test, so a stubbing after the activation does not race with
            // a call of the mock on the UI thread; the tests of the refresh choose a short interval
            controller = new MuSigMyOffersController(serviceProvider, TimeUnit.HOURS.toMillis(1));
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
        WaitForAsyncUtils.asyncFx(() -> {
            if (activated) {
                controller.onDeactivate();
            }
            List.copyOf(Window.getWindows()).forEach(Window::hide);
            if (stage != null) {
                stage.close();
            }
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // The offerbook no longer holds a deactivated offer; My offers reads the store
    @Test
    void aDeactivatedOwnOfferIsListedWithItsSwitchOff() {
        MuSigOffer offer = offer("offer-deactivated");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());

        activate();

        assertThat(listedOfferIds()).containsExactly(offer.getId());
        MuSigMyOfferRowState rowState = rowState(offer);
        assertThat(rowState.getActivated().get()).isFalse();
        assertThat(rowState.getSwitchDisabled().get()).isFalse();
        assertThat(rowState.getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
        verify(muSigService, never()).getObservableOffers();
    }

    @Test
    void aDeactivationByTheStoreTurnsTheSwitchOffAndKeepsTheRow() {
        MuSigOffer offer = offer("offer-active");
        myOffers.add(offer);
        activate();
        assertThat(rowState(offer).getActivated().get()).isTrue();

        deactivatedOfferIds.add(offer.getId());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(listedOfferIds()).containsExactly(offer.getId());
        assertThat(rowState(offer).getActivated().get()).isFalse();
    }

    // A removal adds the id to the deactivated ids and removes the offer, in no fixed order
    @Test
    void aRemovedOfferLeavesTheList() {
        MuSigOffer offer = offer("offer-removed");
        myOffers.add(offer);
        activate();

        deactivatedOfferIds.add(offer.getId());
        myOffers.remove(offer);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(listedOfferIds()).isEmpty();
        assertThat(controllerModel().findRowState(offer.getId())).isEmpty();
    }

    // The view attaches after onActivate and sorts and exports the items, so they are listed within onActivate
    @Test
    void theOffersAreListedWithinTheActivation() {
        MuSigOffer offer = offer("offer-at-open");
        myOffers.add(offer);
        List<String> listedInOnActivate = new ArrayList<>();

        onFx(() -> {
            controller.onActivate();
            controllerModel().getMuSigMyOffersListItems()
                    .forEach(item -> listedInOnActivate.add(item.getOffer().getId()));
        });
        activated = true;

        assertThat(listedInOnActivate).containsExactly(offer.getId());
    }

    // A store change notifies inside the write of the store. When the switch made it, that is on the UI thread, which
    // must not resync there: the resync would run under the locks of the store and of the trigger price.
    @Test
    void aStoreChangeMadeByTheSwitchIsHandledOutsideTheStoreWrite() throws Exception {
        MuSigOffer offer = offer("offer-store-lock");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        Object storeLock = new Object();
        List<Boolean> readUnderTheStoreLock = new ArrayList<>();
        doAnswer(invocation -> {
            readUnderTheStoreLock.add(Thread.holdsLock(storeLock));
            return deactivatedOfferIds.contains(invocation.<MuSigOffer>getArgument(0).getId());
        }).when(muSigService).isDeactivated(any());
        doAnswer(invocation -> {
            synchronized (storeLock) {
                deactivatedOfferIds.remove(offer.getId());
            }
            return new CompletableFuture<BroadcastResult>();
        }).when(muSigService).activateOffer(offer);
        activate();

        onFx(() -> controller.onSetActive(offer, true));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(readUnderTheStoreLock).isNotEmpty().containsOnly(false);
        assertThat(rowState(offer).getActivated().get()).isTrue();
    }

    // A store change on the UI thread just before My offers is left is handled after it was left; it lists nothing
    @Test
    void aStoreChangeHandledAfterMyOffersWasLeftListsNothing() {
        myOffers.add(offer("offer-listed"));
        activate();

        onFx(() -> {
            myOffers.add(offer("offer-added-before-leaving"));
            controller.onDeactivate();
        });
        activated = false;
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(listedOfferIds()).isEmpty();
        assertThat(controllerModel().getRowStateByOfferId()).isEmpty();
    }

    // The row states are built again when My offers opens; a call which still runs keeps its switch disabled
    @Test
    void anActivationStaysPendingWhenMyOffersOpensAgainWhileItRuns() throws Exception {
        MuSigOffer offer = offer("offer-pending-reopened");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        CompletableFuture<BroadcastResult> activation = new CompletableFuture<>();
        when(muSigService.activateOffer(offer)).thenReturn(activation);
        activate();
        onFx(() -> controller.onSetActive(offer, true));

        onFx(() -> controller.onDeactivate());
        activate();
        onFx(() -> controller.onSetActive(offer, true));

        assertThat(rowState(offer).getPending().get()).isTrue();
        assertThat(rowState(offer).getSwitchDisabled().get()).isTrue();
        verify(muSigService, times(1)).activateOffer(offer);

        onFx(() -> activation.complete(null));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(offer).getPending().get()).isFalse();
    }

    @Test
    void anActivationIsPendingUntilItsResultArrivesAndThenShowsTheStore() throws Exception {
        MuSigOffer offer = offer("offer-pending");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        CompletableFuture<BroadcastResult> activation = new CompletableFuture<>();
        when(muSigService.activateOffer(offer)).thenReturn(activation);
        activate();

        onFx(() -> controller.onSetActive(offer, true));
        onFx(() -> controller.onSetActive(offer, true));

        MuSigMyOfferRowState rowState = rowState(offer);
        assertThat(rowState.getPending().get()).isTrue();
        assertThat(rowState.getSwitchDisabled().get()).isTrue();
        assertThat(rowState.getActivated().get()).isFalse();
        assertThat(rowState.getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.pending.tooltip"));
        verify(muSigService, times(1)).activateOffer(offer);

        deactivatedOfferIds.remove(offer.getId());
        activation.complete(mock(BroadcastResult.class));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState.getPending().get()).isFalse();
        assertThat(rowState.getActivated().get()).isTrue();
        assertThat(popupTexts()).isEmpty();
    }

    @Test
    void aRefusedActivationLeavesTheOfferDeactivatedAndTellsWhy() throws Exception {
        MuSigOffer offer = offer("offer-refused");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(60_000, "USD");
        when(muSigService.findTriggerPrice(offer.getId())).thenReturn(Optional.of(triggerPrice));
        when(muSigService.activateOffer(offer)).thenThrow(new MuSigTriggerPriceMetException(offer.getId()));
        activate();

        onFx(() -> controller.onSetActive(offer, true));

        assertThat(rowState(offer).getActivated().get()).isFalse();
        assertThat(rowState(offer).getPending().get()).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.offer.mine.activate.triggerPriceMet.warning",
                PriceFormatter.formatWithCode(triggerPrice)));
    }

    // The second trigger price check, the check of new trades after the publish and a failed publish complete the
    // future exceptionally
    @Test
    void aRefusalThroughTheFutureIsExplainedToo() throws Exception {
        MuSigOffer offer = offer("offer-refused-later");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        CompletableFuture<BroadcastResult> activation = new CompletableFuture<>();
        when(muSigService.activateOffer(offer)).thenReturn(activation);
        activate();

        onFx(() -> controller.onSetActive(offer, true));
        activation.completeExceptionally(new CompletionException(new MuSigNewTradesNotAllowedException()));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(offer).getActivated().get()).isFalse();
        assertThat(rowState(offer).getPending().get()).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.offer.mine.activate.newTradesNotAllowed.warning"));
    }

    // MuSigService.deactivateOffer fails only by a throw before the flag flips (a failed removal from the network
    // completes its future normally). The offer stays active: the switch shows the store, and the maker is told.
    @Test
    void aFailedDeactivationLeavesTheOfferActiveAndTellsWhy() {
        MuSigOffer offer = offer("offer-deactivation-fails");
        myOffers.add(offer);
        when(muSigService.deactivateOffer(offer)).thenThrow(new IllegalStateException("store"));
        activate();

        onFx(() -> controller.onSetActive(offer, false));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(offer).getActivated().get()).isTrue();
        assertThat(rowState(offer).getPending().get()).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.offer.mine.deactivate.failed.warning"));
    }

    // MuSigService.activateOffer refuses an offer with an account which cannot go to the peer before its trigger price
    @Test
    void anActivationRefusedForTheAccountTellsWhy() throws Exception {
        MuSigOffer offer = offer("offer-refused-account");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);
        when(muSigService.activateOffer(offer)).thenThrow(new MuSigOfferAccountNotShareableException(offer.getId()));
        activate();
        List<Stage> viewStage = new ArrayList<>();
        onFx(() -> viewStage.add(ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500)));

        onFx(() -> activeSwitch().fire());
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> assertThat(activeSwitch().isSelected()).isFalse());
        assertThat(rowState(offer).getPending().get()).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.offer.mine.activate.accountNotShareable.warning"));
        onFx(() -> Window.getWindows().stream()
                .filter(window -> window != stage && window != viewStage.get(0) && window.getScene() != null)
                .findFirst()
                .ifPresent(popup -> ViewSnapshots.writePopupIfRequested(popup.getScene(),
                        "my-offers-account-not-shareable-refusal-popup")));
        onFx(() -> {
            viewStage.get(0).hide();
            ((StackPane) viewStage.get(0).getScene().getRoot()).getChildren().clear();
        });
    }

    @Test
    void aBannedMakerIsNotToldAboutTheBan() throws Exception {
        MuSigOffer offer = offer("offer-banned");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        when(muSigService.activateOffer(offer)).thenThrow(new UserProfileBannedException("my-profile"));
        activate();

        onFx(() -> controller.onSetActive(offer, true));

        assertThat(rowState(offer).getPending().get()).isFalse();
        assertThat(popupTexts()).isEmpty();
    }

    @Test
    void aDeactivationGoesThroughTheFacade() {
        MuSigOffer offer = offer("offer-deactivate");
        myOffers.add(offer);
        when(muSigService.deactivateOffer(offer)).thenAnswer(invocation -> {
            deactivatedOfferIds.add(offer.getId());
            return CompletableFuture.completedFuture(null);
        });
        activate();

        onFx(() -> controller.onSetActive(offer, false));
        WaitForAsyncUtils.waitForFxEvents();

        verify(muSigService, times(1)).deactivateOffer(offer);
        assertThat(rowState(offer).getActivated().get()).isFalse();
        assertThat(rowState(offer).getPending().get()).isFalse();
    }

    // While new trades are closed, a deactivated offer cannot be activated; an active one can still be deactivated
    @Test
    void whileNewTradesAreNotAllowedOnlyTheDeactivationIsOffered() {
        when(muSigService.isNewTradesAllowed()).thenReturn(false);
        MuSigOffer active = offer("offer-closed-active");
        MuSigOffer deactivated = offer("offer-closed-deactivated");
        myOffers.add(active);
        myOffers.add(deactivated);
        deactivatedOfferIds.add(deactivated.getId());

        activate();

        assertThat(rowState(active).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isTrue();
        assertThat(rowState(deactivated).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.newTradesNotAllowed.tooltip"));
    }

    static Stream<Arguments> tradeRestrictions() {
        return Stream.of(
                Arguments.of(TradeRestrictedException.haltTrading(), "trade.error.tradingHalted"),
                Arguments.of(TradeRestrictedException.minVersionRequired("9.9.9"), "trade.error.minVersionRequired"));
    }

    // A halt or a required version keeps the published offers (trade-restrictions.md rule 1d), but no take of them
    // completes and none can be activated, so the rows name the restriction and offer only the deactivation
    @ParameterizedTest
    @MethodSource("tradeRestrictions")
    void whileTradingIsRestrictedTheRowsNameTheRestrictionAndOnlyTheDeactivationIsOffered(
            TradeRestrictedException restriction, String textKey) {
        when(muSigService.findTradeRestriction()).thenReturn(Optional.of(restriction));
        MuSigOffer active = offer("offer-restricted-active");
        MuSigOffer deactivated = offer("offer-restricted-deactivated");
        myOffers.add(active);
        myOffers.add(deactivated);
        deactivatedOfferIds.add(deactivated.getId());

        activate();

        String restrictionText = Res.get(textKey, "9.9.9");
        assertThat(rowState(active).getMarkerTooltip().get()).isEqualTo(restrictionText);
        assertThat(rowState(active).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip"));
        assertThat(rowState(active).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(deactivated).getMarkerTooltip().get()).isEqualTo(restrictionText);
        assertThat(rowState(deactivated).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.activationRefused.tooltip"));
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isTrue();
    }

    // The rows read the restriction at each update, so a restriction which begins or ends while My offers is shown
    // reaches them with the next update, as a change of whether new trades are allowed does
    @Test
    void aRestrictionWhichBeginsAndEndsWhileMyOffersIsShownReachesTheRows() {
        MuSigOffer active = offer("offer-restriction-comes-active");
        MuSigOffer deactivated = offer("offer-restriction-comes-deactivated");
        myOffers.add(active);
        myOffers.add(deactivated);
        deactivatedOfferIds.add(deactivated.getId());
        activate();
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isFalse();

        when(muSigService.findTradeRestriction()).thenReturn(Optional.of(TradeRestrictedException.haltTrading()));
        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();

        String halted = Res.get("trade.error.tradingHalted");
        assertThat(rowState(active).getMarkerTooltip().get()).isEqualTo(halted);
        assertThat(rowState(deactivated).getMarkerTooltip().get()).isEqualTo(halted);
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isTrue();

        when(muSigService.findTradeRestriction()).thenReturn(Optional.empty());
        marketPrices.put(BTC_USD, freshPrice(61_500));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(active).getMarkerTooltip().get()).isEmpty();
        assertThat(rowState(deactivated).getMarkerTooltip().get()).isEmpty();
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(deactivated).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
    }

    // The restriction is the same for every row, and finding one builds an exception, so an update of the rows reads
    // it once
    @Test
    void anUpdateOfTheRowsReadsTheRestrictionOnce() {
        myOffers.add(offer("offer-restriction-read-a"));
        myOffers.add(offer("offer-restriction-read-b"));
        myOffers.add(offer("offer-restriction-read-c"));
        activate();
        clearInvocations(muSigService);

        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();

        verify(muSigService, times(1)).findTradeRestriction();
    }

    // While new trades are not allowed, MuSig withdraws the activated offers from the network and refuses every take
    // (activation.md rule 12), so an active row does not claim that it can be taken and offers no "go to offer". It
    // comes back once new trades are allowed again.
    @Test
    void anActiveOfferWhileNewTradesAreNotAllowedIsMarkedAndOffersNoGoToOffer() {
        AtomicBoolean newTradesAllowed = new AtomicBoolean(false);
        when(muSigService.isNewTradesAllowed()).thenAnswer(invocation -> newTradesAllowed.get());
        MuSigOffer active = offer("offer-wind-down-active");
        MuSigOffer notShareable = offer("offer-wind-down-not-shareable");
        MuSigOffer deactivated = offer("offer-wind-down-deactivated");
        myOffers.add(active);
        myOffers.add(notShareable);
        myOffers.add(deactivated);
        deactivatedOfferIds.add(deactivated.getId());
        when(muSigService.canShareAccountsWithPeer(notShareable)).thenReturn(false);

        activate();

        String newTradesNotAllowed = Res.get("muSig.offer.mine.table.cell.newTradesNotAllowed.tooltip");
        String notTaken = Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip");
        assertThat(rowState(active).getMarkerTooltip().get()).isEqualTo(newTradesNotAllowed);
        assertThat(rowState(active).getSwitchTooltip().get()).isEqualTo(notTaken);
        assertThat(rowState(active).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(active).getGoToOfferShown().get()).isFalse();
        // The permanent reason first
        assertThat(rowState(notShareable).getMarkerTooltip().get()).isEqualTo(
                Res.get("muSig.offer.mine.table.cell.accountNotShareable.tooltip") + "\n\n" + newTradesNotAllowed);
        // The disabled switch of a deactivated offer says why
        assertThat(rowState(deactivated).getMarkerTooltip().get()).isEmpty();
        writeSnapshotsOfTheSelectedRow(active, "my-offers-new-trades-not-allowed");
        // Closing the snapshot window left My offers
        activate();

        newTradesAllowed.set(true);
        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(active).getMarkerTooltip().get()).isEmpty();
        assertThat(rowState(active).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.activated.tooltip"));
        assertThat(rowState(active).getGoToOfferShown().get()).isTrue();
    }

    // Rule 20 of trigger-price.md: the trigger price column and the marker of a deactivation by the trigger price
    @Test
    void aMetTriggerPriceShowsThePriceAndMarksTheOffer() {
        MuSigOffer offer = offer("offer-trigger-met");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(60_000, "USD");
        when(muSigService.findTriggerPrice(offer.getId())).thenReturn(Optional.of(triggerPrice));
        when(muSigService.isTriggerPriceMet(offer)).thenReturn(true);

        activate();

        MuSigMyOfferRowState rowState = rowState(offer);
        assertThat(rowState.getTriggerPrice().get()).isEqualTo(PriceFormatter.formatWithCode(triggerPrice));
        assertThat(rowState.getTriggerPriceMet().get()).isTrue();
        assertThat(rowState.getNoFreshMarketPrice().get()).isFalse();
    }

    @Test
    void anOfferWithoutATriggerPriceShowsNoneAndNoHint() {
        MuSigOffer offer = offer("offer-no-trigger");
        myOffers.add(offer);
        when(muSigService.hasFreshMarketPrice(any())).thenReturn(false);

        activate();

        MuSigMyOfferRowState rowState = rowState(offer);
        assertThat(rowState.getTriggerPrice().get()).isEqualTo(Res.get("data.na"));
        assertThat(rowState.getTriggerPriceQuote().get()).isEmpty();
        assertThat(rowState.getTriggerPriceMet().get()).isFalse();
        assertThat(rowState.getNoFreshMarketPrice().get()).isFalse();
    }

    // Rule 15: without a fresh market price the maker refuses every take of an offer with a trigger price
    @Test
    void aTriggerPriceWithoutAFreshMarketPriceShowsTheHint() {
        MuSigOffer offer = offer("offer-no-fresh-price");
        myOffers.add(offer);
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenReturn(false);

        activate();

        assertThat(rowState(offer).getNoFreshMarketPrice().get()).isTrue();
    }

    @Test
    void aPriceUpdateRefreshesTheMarker() {
        MuSigOffer offer = offer("offer-price-update");
        myOffers.add(offer);
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        activate();
        assertThat(rowState(offer).getTriggerPriceMet().get()).isFalse();

        when(muSigService.isTriggerPriceMet(offer)).thenReturn(true);
        marketPrices.put(BTC_USD, new MarketPrice(PriceQuote.fromFiatPrice(59_000, "USD"),
                System.currentTimeMillis(), mock(MarketPriceProviderInfo.class)));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(offer).getTriggerPriceMet().get()).isTrue();
    }

    @Test
    void aRecoveredMarketPriceClearsTheMarkerAndOffersTheActivation() {
        MuSigOffer offer = offer("offer-price-recovers");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(offer)).thenReturn(true);
        activate();
        assertThat(rowState(offer).getMarkerTooltip().get()).isNotEmpty();

        when(muSigService.isTriggerPriceMet(offer)).thenReturn(false);
        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();

        MuSigMyOfferRowState rowState = rowState(offer);
        assertThat(rowState.getTriggerPriceMet().get()).isFalse();
        assertThat(rowState.getMarkerTooltip().get()).isEmpty();
        assertThat(rowState.getSwitchDisabled().get()).isFalse();
        assertThat(rowState.getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
    }

    // MuSig can wind down or come back while My offers is shown
    @Test
    void theSwitchFollowsWhetherNewTradesAreAllowedWhileMyOffersIsShown() {
        when(muSigService.isNewTradesAllowed()).thenReturn(false);
        MuSigOffer offer = offer("offer-new-trades-come-back");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        activate();
        assertThat(rowState(offer).getSwitchDisabled().get()).isTrue();

        when(muSigService.isNewTradesAllowed()).thenReturn(true);
        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(rowState(offer).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(offer).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
    }

    // A price turns stale without an update; only the periodic refresh shows it
    @Test
    void aPriceWhichTurnsStaleShowsTheHintWithoutAPriceUpdate() throws Exception {
        useControllerWithFreshnessCheckEvery(50);
        MuSigOffer offer = offer("offer-price-turns-stale");
        myOffers.add(offer);
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        // Stubbed once before the refresh runs: a stubbing while the FX thread calls the mock is not safe
        AtomicBoolean freshMarketPrice = new AtomicBoolean(true);
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenAnswer(invocation -> freshMarketPrice.get());
        activate();
        assertThat(rowState(offer).getNoFreshMarketPrice().get()).isFalse();

        freshMarketPrice.set(false);

        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> rowState(offer).getNoFreshMarketPrice().get());
    }

    // The account rule depends on the offer and the accounts only: a price update does not check it again, the
    // periodic refresh does, as an account can be added or removed
    @Test
    void theAccountsAreCheckedByThePeriodicRefreshAndNotOnAPriceUpdate() throws Exception {
        MuSigOffer offer = offer("offer-account-refresh");
        myOffers.add(offer);
        activate();
        clearInvocations(muSigService);

        marketPrices.put(BTC_USD, freshPrice(61_000));
        WaitForAsyncUtils.waitForFxEvents();
        verify(muSigService, never()).canShareAccountsWithPeer(any());

        onFx(() -> controller.onDeactivate());
        // Stubbed once before the refresh runs: a stubbing while the FX thread calls the mock is not safe
        AtomicBoolean shareable = new AtomicBoolean(true);
        when(muSigService.canShareAccountsWithPeer(offer)).thenAnswer(invocation -> shareable.get());
        useControllerWithFreshnessCheckEvery(50);
        activate();
        assertThat(rowState(offer).getAccountNotShareable().get()).isFalse();
        shareable.set(false);
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> rowState(offer).getAccountNotShareable().get());
    }

    // A change of the store, for example several deactivations at once, checks the accounts of the added rows only
    @Test
    void aStoreChangeChecksTheAccountsOfTheAddedOffersOnly() {
        MuSigOffer listed = offer("offer-account-listed");
        MuSigOffer added = offer("offer-account-added");
        myOffers.add(listed);
        activate();
        clearInvocations(muSigService);

        deactivatedOfferIds.add(listed.getId());
        myOffers.add(added);
        WaitForAsyncUtils.waitForFxEvents();

        verify(muSigService, never()).canShareAccountsWithPeer(listed);
        verify(muSigService, times(1)).canShareAccountsWithPeer(added);
        assertThat(rowState(listed).getActivated().get()).isFalse();
        assertThat(rowState(added).getAccountNotShareable().get()).isFalse();
    }

    // OfferOptionUtil.findAccountFromSaltedAccountId throws for two accounts with the same salted id. One such offer
    // must not stop the update of the other rows; the offer domain does not publish it either, so it is marked.
    @Test
    void anAccountCheckWhichFailsMarksItsOfferAndTheOtherRowsAreUpdated() {
        MuSigOffer broken = offer("offer-account-check-fails");
        MuSigOffer other = offer("offer-account-check-works");
        myOffers.add(broken);
        myOffers.add(other);
        when(muSigService.canShareAccountsWithPeer(broken)).thenThrow(new IllegalArgumentException("two accounts"));
        when(muSigService.findTriggerPrice(any())).thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));

        activate();

        assertThat(rowState(broken).getAccountNotShareable().get()).isTrue();
        assertThat(rowState(broken).getAccountCheckFailed().get()).isTrue();
        // Not the Monero text: the accounts of such an offer may be shareable
        assertThat(rowState(broken).getMarkerTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.accountCheckFailed.tooltip"));
        assertThat(rowState(broken).getGoToOfferShown().get()).isFalse();
        assertThat(rowState(other).getAccountNotShareable().get()).isFalse();
        assertThat(rowState(other).getTriggerPrice().get()).isNotEmpty();
    }

    // The checks run again at every refresh, so a check which keeps failing logs its warning with the stack trace once
    @Test
    void aCheckWhichKeepsFailingIsAWarningOnce() {
        useControllerWithFreshnessCheckEvery(50);
        Logger logger = (Logger) LoggerFactory.getLogger(MuSigMyOffersController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MuSigOffer offer = offer("offer-checks-keep-failing");
            myOffers.add(offer);
            when(muSigService.canShareAccountsWithPeer(offer)).thenThrow(new IllegalArgumentException("two accounts"));
            when(muSigService.findTriggerPrice(offer.getId()))
                    .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
            when(muSigService.isTriggerPriceMet(offer)).thenThrow(new IllegalArgumentException("another market"));
            activate();

            // The periodic refresh runs both checks again, a price update the trigger price check
            verify(muSigService, timeout(10_000).atLeast(3)).canShareAccountsWithPeer(offer);
            marketPrices.put(BTC_USD, freshPrice(61_000));
            WaitForAsyncUtils.waitForFxEvents();
            verify(muSigService, atLeast(4)).isTriggerPriceMet(offer);
            List<String> warnings = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
            assertThat(warnings).filteredOn(warning -> warning.startsWith("The accounts of my offer")).hasSize(1);
            assertThat(warnings).filteredOn(warning -> warning.startsWith("The trigger price of my offer")).hasSize(1);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void theTriggerPriceColumnSortsByValueAndOffersWithoutOneLast() {
        MuSigOffer high = offer("offer-trigger-105000");
        MuSigOffer low = offer("offer-trigger-99000");
        MuSigOffer none = offer("offer-trigger-none");
        myOffers.add(high);
        myOffers.add(low);
        myOffers.add(none);
        when(muSigService.findTriggerPrice(high.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(105_000, "USD")));
        when(muSigService.findTriggerPrice(low.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(99_000, "USD")));
        activate();

        List<String> sortedIds = new ArrayList<>();
        String title = Res.get("muSig.offer.mine.table.header.triggerPrice").toUpperCase(Locale.ROOT);
        onFx(() -> {
            @SuppressWarnings("unchecked")
            Comparator<MuSigOfferListItem> comparator = (Comparator<MuSigOfferListItem>) controller.getView()
                    .getTableView().getTableView().getColumns().stream()
                    .filter(BisqTableColumn.class::isInstance)
                    .map(BisqTableColumn.class::cast)
                    .filter(column -> title.equals(column.getHeaderForCsv()))
                    .findFirst()
                    .orElseThrow()
                    .getComparator();
            controllerModel().getMuSigMyOffersListItems().stream()
                    .sorted(comparator)
                    .map(item -> item.getOffer().getId())
                    .forEach(sortedIds::add);
        });

        assertThat(sortedIds).containsExactly(low.getId(), high.getId(), none.getId());
    }

    // An active offer with a marker is not taken: its switch does not say that it can be, and an offer whose publish
    // the account rule refuses is not in the offerbook, so there is no "go to offer"
    @Test
    void anActiveOfferWithAMarkerDoesNotClaimThatItCanBeTaken() {
        MuSigOffer notShareable = offer("offer-active-not-shareable");
        MuSigOffer noFreshPrice = offer("offer-active-no-fresh-price");
        MuSigOffer plain = offer("offer-active-plain");
        myOffers.add(notShareable);
        myOffers.add(noFreshPrice);
        myOffers.add(plain);
        when(muSigService.canShareAccountsWithPeer(notShareable)).thenReturn(false);
        when(muSigService.findTriggerPrice(noFreshPrice.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenReturn(false);

        activate();

        String notTaken = Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip");
        assertThat(rowState(notShareable).getSwitchTooltip().get()).isEqualTo(notTaken);
        assertThat(rowState(notShareable).getGoToOfferShown().get()).isFalse();
        assertThat(rowState(noFreshPrice).getSwitchTooltip().get()).isEqualTo(notTaken);
        assertThat(rowState(noFreshPrice).getGoToOfferShown().get()).isTrue();
        assertThat(rowState(plain).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.activated.tooltip"));
        assertThat(rowState(plain).getGoToOfferShown().get()).isTrue();
    }

    // A deactivated offer whose activation is refused does not invite a click to activate it; its marker names why.
    // Without a fresh market price the activation is allowed (rule 18 of trigger-price.md) and a deactivated offer is
    // not taken anyway, so that alone gives no marker; the trigger price column still shows the hint.
    @Test
    void aDeactivatedOfferWhoseActivationIsRefusedSaysSoAndAMissingMarketPriceAloneDoesNot() {
        MuSigOffer met = offer("offer-deactivated-met");
        MuSigOffer notShareable = offer("offer-deactivated-not-shareable");
        MuSigOffer noFreshPrice = offer("offer-deactivated-no-fresh-price");
        for (MuSigOffer offer : List.of(met, notShareable, noFreshPrice)) {
            myOffers.add(offer);
            deactivatedOfferIds.add(offer.getId());
        }
        when(muSigService.findTriggerPrice(met.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(met)).thenReturn(true);
        when(muSigService.canShareAccountsWithPeer(notShareable)).thenReturn(false);
        when(muSigService.findTriggerPrice(noFreshPrice.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenReturn(false);

        activate();

        String refused = Res.get("muSig.offer.mine.table.cell.active.deactivated.activationRefused.tooltip");
        assertThat(rowState(met).getSwitchTooltip().get()).isEqualTo(refused);
        assertThat(rowState(met).getMarkerTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.triggerPrice.met.tooltip"));
        assertThat(rowState(notShareable).getSwitchTooltip().get()).isEqualTo(refused);
        assertThat(rowState(notShareable).getMarkerTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.accountNotShareable.tooltip"));
        assertThat(List.of(rowState(met), rowState(notShareable)))
                .allSatisfy(rowState -> assertThat(rowState.getSwitchDisabled().get()).isFalse());
        assertThat(rowState(noFreshPrice).getMarkerTooltip().get()).isEmpty();
        assertThat(rowState(noFreshPrice).getNoFreshMarketPrice().get()).isTrue();
        assertThat(rowState(noFreshPrice).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
        // The harness cannot reach this state: dev mode always has a market price
        writeSnapshotsOfTheSelectedRow(noFreshPrice, "my-offers-deactivated-no-fresh-price");
    }

    // The facade refuses the activation of an offer none of whose payment methods has an account, before every other
    // offer check, and the maker refuses every take of it. That reason does not go away, so it comes first, a
    // deactivated such offer does not invite a click, and an active one does not claim that it can be taken.
    @Test
    void anOfferWithoutAPaymentAccountIsMarkedWithThatReasonFirst() {
        MuSigOffer deactivated = offer("offer-no-account-deactivated");
        MuSigOffer deactivatedAndMet = offer("offer-no-account-deactivated-met");
        MuSigOffer active = offer("offer-no-account-active");
        for (MuSigOffer offer : List.of(deactivated, deactivatedAndMet, active)) {
            myOffers.add(offer);
            when(muSigService.hasAccountForAnOfferedPaymentMethod(offer)).thenReturn(false);
        }
        deactivatedOfferIds.add(deactivated.getId());
        deactivatedOfferIds.add(deactivatedAndMet.getId());
        when(muSigService.findTriggerPrice(deactivatedAndMet.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(deactivatedAndMet)).thenReturn(true);

        activate();

        String accountMissing = Res.get("muSig.offer.mine.table.cell.accountMissing.tooltip");
        String refused = Res.get("muSig.offer.mine.table.cell.active.deactivated.activationRefused.tooltip");
        assertThat(rowState(deactivated).getMarkerTooltip().get()).isEqualTo(accountMissing);
        assertThat(rowState(deactivated).getSwitchTooltip().get()).isEqualTo(refused);
        assertThat(rowState(deactivated).getSwitchDisabled().get()).isFalse();
        assertThat(rowState(deactivatedAndMet).getMarkerTooltip().get()).isEqualTo(
                accountMissing + "\n\n" + Res.get("muSig.offer.mine.table.cell.triggerPrice.met.tooltip"));
        assertThat(rowState(active).getMarkerTooltip().get()).isEqualTo(accountMissing);
        assertThat(rowState(active).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip"));
        assertThat(rowState(active).getGoToOfferShown().get()).isFalse();
        assertThat(rowState(active).getSwitchAccessibleText().get()).endsWith(accountMissing);
    }

    // An account added later ends the reason at the next periodic refresh
    @Test
    void anAccountAddedForTheOfferClearsTheMarkerAtTheNextRefresh() throws Exception {
        useControllerWithFreshnessCheckEvery(50);
        MuSigOffer offer = offer("offer-account-added");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        AtomicBoolean hasAccount = new AtomicBoolean(false);
        when(muSigService.hasAccountForAnOfferedPaymentMethod(offer)).thenAnswer(invocation -> hasAccount.get());
        activate();
        assertThat(rowState(offer).getMarkerTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.accountMissing.tooltip"));

        hasAccount.set(true);
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> rowState(offer).getMarkerTooltip().get().isEmpty());

        assertThat(rowState(offer).getSwitchTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip"));
    }

    // A selected or hovered row has a lighter background (#2b2b2b, #383838) than a resting one, so the dimmed data of
    // a deactivated row is dimmed less there, to keep its dimmest text at 4.5:1 (WCAG AA). The switch, the trigger
    // price and the actions stay undimmed in every state.
    @Test
    void aSelectedDeactivatedRowIsDimmedLessAndItsSwitchIsNotDimmed() {
        MuSigOffer deactivated = offer("offer-dimmed-deactivated");
        MuSigOffer active = offer("offer-dimmed-active");
        myOffers.add(deactivated);
        myOffers.add(active);
        deactivatedOfferIds.add(deactivated.getId());
        activate();

        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                    DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
            TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
            int index = rowIndex(table, deactivated);
            assertThat(dataCellOpacities(table, index)).containsOnly(RESTING_DIMMED_OPACITY);
            assertThat(undimmedCellOpacities(table, index)).containsOnly(1.0);

            table.getSelectionModel().select(index);
            ViewSnapshots.layout(viewStage.getScene());
            ViewSnapshots.writeIfRequested(viewStage.getScene(), "my-offers-deactivated-row-selected");

            assertThat(dataCellOpacities(table, index)).containsOnly(HOVERED_OR_SELECTED_DIMMED_OPACITY);
            assertThat(undimmedCellOpacities(table, index)).containsOnly(1.0);
            table.getSelectionModel().clearSelection();
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    // Hover needs the pointer, so this test drives a robot and runs with uiTest only
    @Nested
    @DesktopUiTest
    class WithThePointer {
        @Test
        void aHoveredDeactivatedRowIsDimmedLessAndItsSwitchIsNotDimmed(FxRobot robot) {
            MuSigOffer deactivated = offer("offer-hovered-deactivated");
            MuSigOffer active = offer("offer-hovered-active");
            myOffers.add(deactivated);
            myOffers.add(active);
            deactivatedOfferIds.add(deactivated.getId());
            activate();
            List<Stage> viewStage = new ArrayList<>();
            // The table reuses its row nodes for other indexes, so the robot gets a point, not a row
            List<Point2D> target = new ArrayList<>();
            onFx(() -> {
                Stage shown = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                        DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
                shown.toFront();
                viewStage.add(shown);
                TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
                Bounds row = rowOf(table, rowIndex(table, deactivated)).localToScreen(
                        rowOf(table, rowIndex(table, deactivated)).getBoundsInLocal());
                // In the offer id column, which is in view
                target.add(new Point2D(row.getMinX() + 250, row.getCenterY()));
            });

            robot.moveTo(target.get(0));
            WaitForAsyncUtils.waitForFxEvents();

            onFx(() -> {
                TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
                int index = rowIndex(table, deactivated);
                assertThat(rowOf(table, index).isHover()).isTrue();
                ViewSnapshots.layout(viewStage.get(0).getScene());
                ViewSnapshots.writeIfRequested(viewStage.get(0).getScene(), "my-offers-deactivated-row-hovered");
                assertThat(dataCellOpacities(table, index)).containsOnly(HOVERED_OR_SELECTED_DIMMED_OPACITY);
                assertThat(undimmedCellOpacities(table, index)).containsOnly(1.0);
                viewStage.get(0).hide();
                ((StackPane) viewStage.get(0).getScene().getRoot()).getChildren().clear();
            });
        }
    }

    // The reasons of the marker are in a tooltip, which keyboard and screen reader users cannot reach; the switch
    // carries them in its accessible text
    @Test
    void theSwitchAndTheMarkerCarryTheReasonsInTheirAccessibleText() {
        MuSigOffer offer = offer("offer-accessible-text");
        myOffers.add(offer);
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);
        activate();

        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                    DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
            String reason = Res.get("muSig.offer.mine.table.cell.accountNotShareable.tooltip");
            assertThat(activeSwitch().getAccessibleText())
                    .startsWith(Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip"))
                    .endsWith(reason);
            Node marker = controller.getView().getTableView().getTableView()
                    .lookup("." + MuSigMyOffersView.MARKER_STYLE_CLASS);
            assertThat(marker.getAccessibleText()).isEqualTo(reason);
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    // BT-31: the offer domain does not publish it, so My offers tells the maker
    @Test
    void anOfferWithAnAccountWhichCannotGoToThePeerIsMarked() {
        MuSigOffer offer = offer("offer-account-not-shareable");
        MuSigOffer other = offer("offer-account-shareable");
        myOffers.add(offer);
        myOffers.add(other);
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);

        activate();

        assertThat(rowState(offer).getAccountNotShareable().get()).isTrue();
        assertThat(rowState(other).getAccountNotShareable().get()).isFalse();
    }

    // BU-19: the columns after the price were cut at the right and could not be reached
    @Test
    void theTableScrollsToTheLastColumnAtTheSmallestAndAtTheDefaultWindow() {
        MuSigOffer offer = offer("offer-scroll");
        myOffers.add(offer);
        activate();

        for (double windowWidth : List.of(DesktopModel.MIN_WIDTH, DesktopModel.PREF_WIDTH)) {
            onFx(() -> {
                Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                        windowWidth - LeftNavView.EXPANDED_WIDTH, 500);
                TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
                assertThat(ViewSnapshots.isInside(table, viewStage.getScene())).isTrue();
                assertThat(table.getColumns()).allSatisfy(column ->
                        assertThat(column.getWidth()).isGreaterThanOrEqualTo(column.getMinWidth()));
                assertThat(table.getColumnResizePolicy()).as("policy at %s", windowWidth)
                        .isSameAs(TableView.UNCONSTRAINED_RESIZE_POLICY);
                // The same table is shown at both widths, so it starts at the left end again
                ScrollBar scrollBar = TableScrolling.findHorizontalScrollBar(table).orElseThrow();
                scrollBar.setValue(0);
                ViewSnapshots.layout(viewStage.getScene());
                assertThat(scrollBar.isVisible()).as("scroll bar at %s", windowWidth).isTrue();
                assertThat(TableScrolling.isLastColumnHeaderInside(table)).as("cut before the scroll at %s", windowWidth)
                        .isFalse();
                TableScrolling.scrollToTheRightEnd(table);
                assertThat(TableScrolling.isLastColumnHeaderInside(table)).isTrue();
                viewStage.hide();
                ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
            });
        }
    }

    // When the columns fit, the last column takes the free width and the table does not scroll
    @Test
    void theColumnsFillAWideTableWithoutScrolling() {
        MuSigOffer offer = offer("offer-wide");
        myOffers.add(offer);
        activate();

        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 3000, 500);
            TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
            assertThat(table.getColumnResizePolicy()).isSameAs(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            assertThat(TableScrolling.isLastColumnHeaderInside(table)).isTrue();
            assertThat(TableScrolling.findHorizontalScrollBar(table).filter(Node::isVisible)).isEmpty();
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    // The reason why an offer is deactivated shows next to its switch: at the smallest window the trigger price
    // column is only reached by scrolling. A second reason adds no second marker which the column would cut.
    @Test
    void theMarkerOfAMetTriggerPriceShowsWithoutScrollingAtTheSmallestWindow() {
        MuSigOffer offer = offer("offer-met-marker");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(offer)).thenReturn(true);
        when(muSigService.canShareAccountsWithPeer(offer)).thenReturn(false);
        activate();

        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                    DesktopModel.MIN_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
            TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
            TableScrolling.findHorizontalScrollBar(table).ifPresent(scrollBar -> scrollBar.setValue(0));
            ViewSnapshots.layout(viewStage.getScene());
            ViewSnapshots.writeIfRequested(viewStage.getScene(), "my-offers-trigger-price-met-smallest-window");
            List<Node> shownMarkers = table.lookupAll("." + MuSigMyOffersView.MARKER_STYLE_CLASS)
                    .stream()
                    .filter(Node::isVisible)
                    .toList();
            assertThat(shownMarkers).hasSize(1);
            assertThat(ViewSnapshots.isInside(shownMarkers.get(0), viewStage.getScene())).isTrue();
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    // The headers of the two new columns are not cut
    @Test
    void theHeadersOfTheActiveAndTheTriggerPriceColumnsAreShownInFull() {
        MuSigOffer offer = offer("offer-headers");
        myOffers.add(offer);
        activate();

        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                    DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
            TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
            List<String> titles = List.of(Res.get("muSig.offer.mine.table.header.active").toUpperCase(Locale.ROOT),
                    Res.get("muSig.offer.mine.table.header.triggerPrice").toUpperCase(Locale.ROOT));
            List<Labeled> headers = table.lookupAll(".column-header .label").stream()
                    .filter(Labeled.class::isInstance)
                    .map(Labeled.class::cast)
                    .filter(label -> titles.contains(label.getText()))
                    .toList();
            assertThat(headers).hasSize(2);
            assertThat(headers).allSatisfy(header ->
                    assertThat(ViewSnapshots.isShownInFull(header)).as("Header %s", header.getText()).isTrue());
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    // A click asks for the other state; the switch shows the state of the store, so a refusal leaves it off
    @Test
    void aClickOnTheSwitchOfARefusedActivationLeavesItOff() throws Exception {
        MuSigOffer offer = offer("offer-switch-click");
        myOffers.add(offer);
        deactivatedOfferIds.add(offer.getId());
        when(muSigService.findTriggerPrice(offer.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(offer)).thenReturn(true);
        when(muSigService.activateOffer(offer)).thenThrow(new MuSigTriggerPriceMetException(offer.getId()));
        activate();
        List<Stage> viewStage = new ArrayList<>();
        onFx(() -> viewStage.add(ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500)));
        onFx(() -> ViewSnapshots.writeIfRequested(viewStage.get(0).getScene(), "my-offers-trigger-price-met"));

        onFx(() -> activeSwitch().fire());
        WaitForAsyncUtils.waitForFxEvents();

        onFx(() -> assertThat(activeSwitch().isSelected()).isFalse());
        verify(muSigService, times(1)).activateOffer(offer);
        assertThat(popupTexts()).contains(Res.get("muSig.offer.mine.activate.triggerPriceMet.warning",
                PriceFormatter.formatWithCode(PriceQuote.fromFiatPrice(60_000, "USD"))));
        onFx(() -> Window.getWindows().stream()
                .filter(window -> window != stage && window != viewStage.get(0) && window.getScene() != null)
                .findFirst()
                .ifPresent(popup -> ViewSnapshots.writePopupIfRequested(popup.getScene(),
                        "my-offers-trigger-price-met-refusal-popup")));
        onFx(() -> {
            viewStage.get(0).hide();
            ((StackPane) viewStage.get(0).getScene().getRoot()).getChildren().clear();
        });
    }

    // Snapshots of states which the UI harness cannot reach: an offer whose Monero account stores the private view
    // key, a trigger price without a fresh market price and a pending activation
    @Test
    void theMarkersAndThePendingSwitchAreShown() throws Exception {
        MuSigOffer notShareable = offer("offer-snapshot-account");
        MuSigOffer noFreshPrice = offer("offer-snapshot-no-fresh-price");
        MuSigOffer pending = offer("offer-snapshot-pending");
        myOffers.add(notShareable);
        myOffers.add(noFreshPrice);
        myOffers.add(pending);
        deactivatedOfferIds.add(pending.getId());
        when(muSigService.canShareAccountsWithPeer(notShareable)).thenReturn(false);
        when(muSigService.findTriggerPrice(noFreshPrice.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenReturn(false);
        // The pending row has a marker reason too: the busy indicator takes the place of its marker
        when(muSigService.canShareAccountsWithPeer(pending)).thenReturn(false);
        when(muSigService.activateOffer(pending)).thenReturn(new CompletableFuture<>());
        activate();
        onFx(() -> controller.onSetActive(pending, true));

        for (double windowWidth : List.of(DesktopModel.MIN_WIDTH, DesktopModel.PREF_WIDTH)) {
            onFx(() -> {
                Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                        windowWidth - LeftNavView.EXPANDED_WIDTH, 500);
                TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
                TableScrolling.findHorizontalScrollBar(table).ifPresent(scrollBar -> scrollBar.setValue(0));
                ViewSnapshots.layout(viewStage.getScene());
                ViewSnapshots.writeIfRequested(viewStage.getScene(),
                        "my-offers-markers-and-pending-" + (int) windowWidth);
                List<Node> shownMarkers = table.lookupAll("." + MuSigMyOffersView.MARKER_STYLE_CLASS).stream()
                        .filter(Node::isVisible)
                        .toList();
                List<Node> disabledSwitches = table.lookupAll("." + MuSigMyOffersView.ACTIVE_SWITCH_STYLE_CLASS)
                        .stream()
                        .filter(Node::isDisabled)
                        .toList();
                assertThat(shownMarkers).hasSize(2);
                assertThat(shownMarkers).allSatisfy(marker ->
                        assertThat(ViewSnapshots.isInside(marker, viewStage.getScene())).isTrue());
                assertThat(disabledSwitches).hasSize(1);
                // The pending row shows that its call runs, next to its switch
                List<Node> shownBusyIndicators = table.lookupAll("." + MuSigMyOffersView.BUSY_INDICATOR_STYLE_CLASS)
                        .stream()
                        .filter(Node::isVisible)
                        .toList();
                assertThat(shownBusyIndicators).hasSize(1);
                assertThat(ViewSnapshots.isInside(shownBusyIndicators.get(0), viewStage.getScene())).isTrue();

                TableScrolling.scrollToTheRightEnd(table);
                ViewSnapshots.writeIfRequested(viewStage.getScene(),
                        "my-offers-markers-and-pending-scrolled-right-" + (int) windowWidth);
                List<Label> shownHints = table.lookupAll("." + MuSigMyOffersView.NO_FRESH_PRICE_HINT_STYLE_CLASS)
                        .stream()
                        .filter(Node::isVisible)
                        .filter(Label.class::isInstance)
                        .map(Label.class::cast)
                        .toList();
                assertThat(shownHints).hasSize(1);
                assertThat(ViewSnapshots.isShownInFull(shownHints.get(0))).isTrue();
                viewStage.hide();
                ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
            });
        }
    }

    // One marker per row: its tooltip names every reason, the permanent one first
    @Test
    void theMarkerNamesEveryReasonOfTheOffer() {
        MuSigOffer metAndNotShareable = offer("offer-two-reasons");
        MuSigOffer noFreshPrice = offer("offer-no-fresh-price-reason");
        MuSigOffer noReason = offer("offer-no-reason");
        myOffers.add(metAndNotShareable);
        myOffers.add(noFreshPrice);
        myOffers.add(noReason);
        when(muSigService.canShareAccountsWithPeer(metAndNotShareable)).thenReturn(false);
        when(muSigService.findTriggerPrice(metAndNotShareable.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.isTriggerPriceMet(metAndNotShareable)).thenReturn(true);
        when(muSigService.findTriggerPrice(noFreshPrice.getId()))
                .thenReturn(Optional.of(PriceQuote.fromFiatPrice(60_000, "USD")));
        when(muSigService.hasFreshMarketPrice(BTC_USD)).thenReturn(false);

        activate();

        assertThat(rowState(metAndNotShareable).getMarkerTooltip().get()).isEqualTo(
                Res.get("muSig.offer.mine.table.cell.accountNotShareable.tooltip") + "\n\n"
                        + Res.get("muSig.offer.mine.table.cell.triggerPrice.met.tooltip"));
        assertThat(rowState(noFreshPrice).getMarkerTooltip().get())
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.triggerPrice.noFreshPrice.tooltip"));
        assertThat(rowState(noReason).getMarkerTooltip().get()).isEmpty();
    }

    // BT-33#0: copy and edit are not built, so a selected row offers "go to offer" and delete only; a deactivated
    // offer and an active one whose publish the account rule refused are not in the offerbook, so they offer delete
    // only. Reached by scrolling at both windows.
    @Test
    void aSelectedRowOffersNoCopyAndNoEdit() {
        MuSigOffer active = offer("offer-actions-active");
        MuSigOffer deactivated = offer("offer-actions-deactivated");
        MuSigOffer notShareable = offer("offer-actions-not-shareable");
        myOffers.add(active);
        myOffers.add(deactivated);
        myOffers.add(notShareable);
        deactivatedOfferIds.add(deactivated.getId());
        when(muSigService.canShareAccountsWithPeer(notShareable)).thenReturn(false);
        activate();

        for (double windowWidth : List.of(DesktopModel.MIN_WIDTH, DesktopModel.PREF_WIDTH)) {
            onFx(() -> {
                Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                        windowWidth - LeftNavView.EXPANDED_WIDTH, 500);
                TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
                List<Integer> shownActionCounts = new ArrayList<>();
                for (MuSigOffer offer : List.of(active, deactivated, notShareable)) {
                    int index = table.getItems().stream().map(item -> item.getOffer().getId()).toList()
                            .indexOf(offer.getId());
                    table.getSelectionModel().select(index);
                    TableScrolling.scrollToTheRightEnd(table);
                    ViewSnapshots.layout(viewStage.getScene());
                    ViewSnapshots.writeIfRequested(viewStage.getScene(), "my-offers-actions-"
                            + offer.getId().substring("offer-actions-".length()) + "-" + (int) windowWidth);
                    List<Node> shownActions = table.lookupAll(".mu-sig-my-offers-actions-cell").stream()
                            .filter(cell -> cell instanceof TableCell<?, ?> tableCell && tableCell.getTableRow() != null
                                    && tableCell.getTableRow().getIndex() == index)
                            .flatMap(cell -> cell.lookupAll(".button").stream())
                            .filter(BisqMenuItem.class::isInstance)
                            .filter(Node::isVisible)
                            .filter(node -> node.getParent() != null && node.getParent().isVisible())
                            .toList();
                    assertThat(shownActions).allSatisfy(action ->
                            assertThat(ViewSnapshots.isInside(action, viewStage.getScene())).isTrue());
                    shownActionCounts.add(shownActions.size());
                }
                assertThat(shownActionCounts).containsExactly(2, 1, 1);
                table.getSelectionModel().clearSelection();
                viewStage.hide();
                ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
            });
        }
    }

    // The export holds the state at the time of the export, also after a change while My offers is shown
    @Test
    void theCsvExportHoldsTheStateAndTheTriggerPriceAtTheExport() {
        MuSigOffer offer = offer("offer-csv");
        myOffers.add(offer);
        activate();
        List<Stage> viewStage = new ArrayList<>();
        onFx(() -> viewStage.add(ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500)));
        assertThat(csvCell(0, "muSig.offer.mine.table.header.active"))
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.activated"));
        assertThat(csvCell(0, "muSig.offer.mine.table.header.triggerPrice")).isEmpty();

        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(60_000, "USD");
        when(muSigService.findTriggerPrice(offer.getId())).thenReturn(Optional.of(triggerPrice));
        deactivatedOfferIds.add(offer.getId());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(csvCell(0, "muSig.offer.mine.table.header.active"))
                .isEqualTo(Res.get("muSig.offer.mine.table.cell.active.deactivated"));
        assertThat(csvCell(0, "muSig.offer.mine.table.header.triggerPrice"))
                .isEqualTo(PriceFormatter.formatWithCode(triggerPrice));
        onFx(() -> {
            viewStage.get(0).hide();
            ((StackPane) viewStage.get(0).getScene().getRoot()).getChildren().clear();
        });
    }

    @Test
    void everyRefusalOfTheActivationHasItsText() {
        Optional<PriceQuote> noTriggerPrice = Optional.empty();
        assertThat(MuSigMyOffersController.findActivationRefusal(new UserProfileBannedException("p"), noTriggerPrice))
                .isEmpty();
        assertThat(MuSigMyOffersController.findActivationRefusal(new RateLimitExceededException("p"), noTriggerPrice))
                .contains(Res.get("muSig.offer.mine.activate.rateLimitsExceeded.warning"));
        assertThat(MuSigMyOffersController.findActivationRefusal(new MuSigNewTradesNotAllowedException(),
                noTriggerPrice)).contains(Res.get("muSig.offer.mine.activate.newTradesNotAllowed.warning"));
        assertThat(MuSigMyOffersController.findActivationRefusal(TradeRestrictedException.haltTrading(),
                noTriggerPrice)).contains(Res.get("trade.error.tradingHalted"));
        assertThat(MuSigMyOffersController.findActivationRefusal(TradeRestrictedException.minVersionRequired("9.9.9"),
                noTriggerPrice)).contains(Res.get("trade.error.minVersionRequired", "9.9.9"));
        for (MuSigOfferPolicy.Rejection rejection : MuSigOfferPolicy.Rejection.values()) {
            assertThat(MuSigMyOffersController.findActivationRefusal(
                    new MuSigOfferPolicyException(rejection, "policy"), noTriggerPrice))
                    .contains(MuSigOfferPolicyTexts.get(rejection));
        }
        assertThat(MuSigMyOffersController.findActivationRefusal(new NoUsableBurningmanSnapshotException("none"),
                noTriggerPrice)).contains(Res.get("muSig.offer.mine.activate.noBurningmanSnapshot.warning"));
        assertThat(MuSigMyOffersController.findActivationRefusal(new MuSigOfferAccountMissingException("o"),
                noTriggerPrice)).contains(Res.get("muSig.offer.mine.activate.noAccount.warning"));
        assertThat(MuSigMyOffersController.findActivationRefusal(new MuSigOfferAccountNotShareableException("o"),
                noTriggerPrice)).contains(Res.get("muSig.offer.mine.activate.accountNotShareable.warning"));
        assertThat(MuSigMyOffersController.findActivationRefusal(new MuSigTriggerPriceMetException("o"),
                noTriggerPrice)).contains(Res.get("muSig.offer.mine.activate.triggerPriceMet.warning",
                Res.get("data.na")));
        assertThat(MuSigMyOffersController.findActivationRefusal(new IllegalStateException("publish"), noTriggerPrice))
                .contains(Res.get("muSig.offer.mine.activate.failed.warning"));
    }

    private String csvCell(int row, String headerKey) {
        List<String> cell = new ArrayList<>();
        onFx(() -> {
            RichTableView<MuSigOfferListItem> table = controller.getView().getTableView();
            int column = table.getCsvHeaders().orElseThrow().indexOf(Res.get(headerKey).toUpperCase());
            assertThat(column).isNotNegative();
            cell.add(table.getCsvDataSupplier().get().get(row).get(column));
        });
        return cell.get(0);
    }

    // The default window at the left end, then with the row selected at the left end, where its switch and marker
    // are, and at the right end, where its actions are
    private void writeSnapshotsOfTheSelectedRow(MuSigOffer offer, String name) {
        onFx(() -> {
            Stage viewStage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg",
                    DesktopModel.PREF_WIDTH - LeftNavView.EXPANDED_WIDTH, 500);
            TableView<MuSigOfferListItem> table = controller.getView().getTableView().getTableView();
            ViewSnapshots.writeIfRequested(viewStage.getScene(), name);
            table.getSelectionModel().select(table.getItems().stream().map(item -> item.getOffer().getId()).toList()
                    .indexOf(offer.getId()));
            ViewSnapshots.layout(viewStage.getScene());
            ViewSnapshots.writeIfRequested(viewStage.getScene(), name + "-selected");
            TableScrolling.scrollToTheRightEnd(table);
            ViewSnapshots.layout(viewStage.getScene());
            ViewSnapshots.writeIfRequested(viewStage.getScene(), name + "-actions");
            table.getSelectionModel().clearSelection();
            viewStage.hide();
            ((StackPane) viewStage.getScene().getRoot()).getChildren().clear();
        });
    }

    private static int rowIndex(TableView<MuSigOfferListItem> table, MuSigOffer offer) {
        return table.getItems().stream().map(item -> item.getOffer().getId()).toList().indexOf(offer.getId());
    }

    // The table also holds a row for measuring in a hidden parent, which can carry the same index
    private static TableRow<?> rowOf(TableView<MuSigOfferListItem> table, int index) {
        return table.lookupAll(".table-row-cell").stream()
                .filter(node -> node instanceof TableRow<?> row && row.getIndex() == index && isShown(row))
                .map(node -> (TableRow<?>) node)
                .findFirst()
                .orElseThrow();
    }

    private static boolean isShown(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    // The cells of the row whose data is dimmed in a deactivated row
    private static Set<Double> dataCellOpacities(TableView<MuSigOfferListItem> table, int index) {
        return cellOpacities(table, index, false);
    }

    // The switch, the trigger price and the actions
    private static Set<Double> undimmedCellOpacities(TableView<MuSigOfferListItem> table, int index) {
        return cellOpacities(table, index, true);
    }

    private static Set<Double> cellOpacities(TableView<MuSigOfferListItem> table, int index, boolean undimmed) {
        Set<Double> opacities = table.lookupAll(".table-cell").stream()
                .filter(node -> node instanceof TableCell<?, ?> cell && cell.getTableRow() != null
                        && cell.getTableRow().getIndex() == index && isShown(cell))
                .filter(node -> UNDIMMED_CELL_STYLE_CLASSES.stream().anyMatch(node.getStyleClass()::contains) == undimmed)
                .map(Node::getOpacity)
                .collect(Collectors.toSet());
        assertThat(opacities).isNotEmpty();
        return opacities;
    }

    private Switch activeSwitch() {
        return controller.getView().getTableView().getTableView().lookupAll(".mu-sig-my-offers-active-switch").stream()
                .filter(Switch.class::isInstance)
                .map(Switch.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private void useControllerWithFreshnessCheckEvery(long intervalMs) {
        onFx(() -> controller = new MuSigMyOffersController(serviceProvider, intervalMs));
    }

    private static MarketPrice freshPrice(long usd) {
        return new MarketPrice(PriceQuote.fromFiatPrice(usd, "USD"), System.currentTimeMillis(),
                mock(MarketPriceProviderInfo.class));
    }

    private void activate() {
        onFx(() -> controller.onActivate());
        activated = true;
        WaitForAsyncUtils.waitForFxEvents();
    }

    private MuSigMyOffersModel controllerModel() {
        return controller.getModel();
    }

    private MuSigMyOfferRowState rowState(MuSigOffer offer) {
        return controllerModel().findRowState(offer.getId()).orElseThrow();
    }

    private List<String> listedOfferIds() {
        List<String> ids = new ArrayList<>();
        onFx(() -> controllerModel().getMuSigMyOffersListItems().stream()
                .map(MuSigOfferListItem::getOffer)
                .map(MuSigOffer::getId)
                .forEach(ids::add));
        return ids;
    }

    private MuSigOffer offer(String offerId) {
        return new MuSigOffer(offerId,
                makerNetworkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE)),
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
    }

    private static NetworkId networkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9995)));
        return new NetworkId(addresses, new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "key-9995"));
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
