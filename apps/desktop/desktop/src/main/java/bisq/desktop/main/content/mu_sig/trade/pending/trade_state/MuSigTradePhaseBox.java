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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.account.payment_method.TradeDuration;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.data.Triple;
import bisq.common.market.Market;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Layout;
import bisq.desktop.common.threading.UIClock;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.containers.Spacer;
import bisq.desktop.components.controls.Badge;
import bisq.desktop.components.controls.BisqMenuItem;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.presentation.formatters.TimeFormatter;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

@Slf4j
class MuSigTradePhaseBox {
    private final Controller controller;

    MuSigTradePhaseBox(ServiceProvider serviceProvider) {
        controller = new Controller(serviceProvider);
    }

    VBox getRoot() {
        return controller.getView().getRoot();
    }

    void setSelectedChannel(@Nullable MuSigOpenTradeChannel channel) {
        controller.setSelectedChannel(channel);
    }

    void setMuSigTrade(MuSigTrade trade) {
        controller.setMuSigTrade(trade);
    }

    void reset() {
        controller.model.reset();
    }

    // The node refuses a mediation request of a banned profile (trade-restrictions.md rule 1c, own ban)
    void setMyProfileBanned(boolean myProfileBanned) {
        controller.model.getMyProfileBanned().set(myProfileBanned);
    }

    // In a setup state the ban line of the trade peer says that mediation is not available
    void setPeerBanned(boolean peerBanned) {
        controller.model.getPeerBanned().set(peerBanned);
    }

    @VisibleForTesting
    boolean isRequestMediationDisabled() {
        return controller.model.getRequestMediationDisabled().get();
    }

    @VisibleForTesting
    boolean isRequestMediationReasonVisible() {
        return controller.model.getRequestMediationReasonVisible().get();
    }

    @VisibleForTesting
    boolean isPeerBanned() {
        return controller.model.getPeerBanned().get();
    }

    @VisibleForTesting
    Button getRequestMediationButton() {
        return controller.view.requestMediationButton;
    }

    @VisibleForTesting
    Label getRequestMediationReasonLabel() {
        return controller.view.requestMediationReasonLabel;
    }

    int getPhaseIndex() {
        return controller.model.getPhaseIndex().get();
    }

    // Empty for a state which shows no phase of its own: the box keeps the phase it shows. A failed trade or a signed
    // custom payout ends the trade outside the regular phases.
    static Optional<Integer> findPhaseIndex(MuSigTradeState state) {
        return switch (state) {
            case INIT,
                 TAKER_INITIALIZED_TRADE,
                 MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                 TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
                 MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                 TAKER_SIGNED_DEPOSIT_TX,
                 TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                 MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                 TAKER_RECEIVED_ACCOUNT_PAYLOAD -> Optional.of(0);
            case DEPOSIT_TX_CONFIRMED -> Optional.of(1);
            case BUYER_INITIATED_PAYMENT,
                 SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                 SELLER_CONFIRMED_PAYMENT_RECEIPT -> Optional.of(2);
            case BUYER_CLOSED_TRADE,
                 SELLER_CLOSED_TRADE,
                 BUYER_FORCE_CLOSED_TRADE,
                 SELLER_FORCE_CLOSED_TRADE,
                 CUSTOM_PAYOUT_CLOSED_TRADE,
                 OWN_REDIRECT_CLOSED_TRADE,
                 PEERS_REDIRECT_CLOSED_TRADE,
                 OWN_CLAIM_CLOSED_TRADE,
                 PEERS_CLAIM_CLOSED_TRADE,
                 PENALTY_CLOSED_TRADE -> Optional.of(3);
            case UNSPECIFIED,
                 CUSTOM_PAYOUT_SIGNED,
                 OWN_WARNING_TX_POSTED,
                 PEERS_WARNING_TX_SEEN,
                 FAILED,
                 FAILED_AT_PEER -> Optional.empty();
        };
    }

    // On the Warning path the trade ends on the chain, outside the regular phases. Keeping the last phase would tell a
    // buyer to start the payment (warning-path.md, step-failures.md rule 13b), so the phases are hidden
    static boolean showsPhases(MuSigTradeState state) {
        return !state.isWarningState();
    }

    // The remaining time of a trade which ended means nothing, so the clock stops at its last value. On the Warning
    // path the trade ends on the chain, and its deadlines are blocks (warning-path.md rule 17), so the clock stops
    // and is hidden there
    static boolean isTradePeriodRunning(MuSigTradeState state) {
        return !state.isFinalState() && !state.isWarningState();
    }

    static boolean showsTradePeriod(MuSigTradeState state) {
        return !state.isWarningState();
    }

    public static class Controller implements bisq.desktop.common.view.Controller {
        private final Model model;
        @Getter
        private final View view;
        private final MuSigTradeService tradeService;
        private Pin muSigTradeStatePin, disputeAgentTypePin, secondTickPin;

        private Controller(ServiceProvider serviceProvider) {
            tradeService = serviceProvider.getTradeService().getMuSigTradeService();

            model = new Model();
            view = new View(model, this);
        }

        private void setSelectedChannel(@Nullable MuSigOpenTradeChannel channel) {
            model.setSelectedChannel(channel);
            if (disputeAgentTypePin != null) {
                disputeAgentTypePin.unbind();
                disputeAgentTypePin = null;
            }
            if (channel != null) {
                disputeAgentTypePin = channel.disputeAgentTypeObservable().addObserver(disputeAgentType -> {
                    if (disputeAgentType != null) {
                        model.getIsInMediation().set(disputeAgentType == MuSigDisputeAgentType.MEDIATOR);
                    }
                });
            }
        }

        private void setMuSigTrade(MuSigTrade trade) {
            model.setTrade(trade);
            if (muSigTradeStatePin != null) {
                muSigTradeStatePin.unbind();
                muSigTradeStatePin = null;
            }
            unbindSecondTickPin();
            if (trade == null) {
                return;
            }

            TradeDuration tradeDuration = trade.getContract()
                    .getNonBtcSidePaymentMethodSpec()
                    .getPaymentMethod()
                    .getPaymentRail()
                    .getTradeDuration();
            model.getMaxPeriod().set(Res.get("muSig.trade.period.maxPeriod", tradeDuration.getDisplayString()));

            long maxTradeDurationTime = tradeDuration.getTime();
            applyRemainingTime(trade.getTakeOfferDate(), maxTradeDurationTime);
            if (isTradePeriodRunning(trade.getTradeState())) {
                secondTickPin = UIClock.observeSecondTick(() ->
                        applyRemainingTime(trade.getTakeOfferDate(), maxTradeDurationTime));
            }

            Market market = trade.getMarket();
            boolean isBaseCurrencyBitcoin = market.isBaseCurrencyBitcoin();
            String phase2, phase3;
            if (isBaseCurrencyBitcoin) {
                phase2 = Res.get("muSig.trade.state.progress.phase2.fiat").toUpperCase();
                phase3 = Res.get("muSig.trade.state.progress.phase3.fiat").toUpperCase();
            } else {
                String code = market.getBaseCurrencyCode();
                phase2 = Res.get("muSig.trade.state.progress.phase2.crypto", code).toUpperCase();
                phase3 = Res.get("muSig.trade.state.progress.phase3.crypto", code).toUpperCase();
            }

            model.getPhase1Info().set(Res.get("muSig.trade.state.progress.phase1").toUpperCase());
            model.getPhase2Info().set(phase2);
            model.getPhase3Info().set(phase3);
            model.getPhase4Info().set(Res.get("muSig.trade.state.progress.phase4").toUpperCase());

            muSigTradeStatePin = trade.tradeStateObservable().addObserver(state -> UIThread.run(() -> {
                // A state change of a trade which is no longer selected arrives after the next trade was set
                if (model.getTrade() != trade) {
                    return;
                }
                model.getRequestMediationButtonVisible().set(!state.isFinalState());
                model.getPeersContractSignatureMissing().set(!state.hasPeersContractSignature());
                findPhaseIndex(state).ifPresent(model.getPhaseIndex()::set);
                model.getPhasesVisible().set(showsPhases(state));
                model.getTradePeriodVisible().set(showsTradePeriod(state));
                if (!isTradePeriodRunning(state)) {
                    unbindSecondTickPin();
                }
            }));
        }

        private void applyRemainingTime(long takeOfferDate, long maxTradeDurationTime) {
            long passed = System.currentTimeMillis() - takeOfferDate;
            long remaining = Math.max(0, maxTradeDurationTime - passed);
            double progress = 1 - remaining / (double) maxTradeDurationTime;
            model.getRemainingTime().set(progress);
            if (progress < 1) {
                String formatted = TimeFormatter.formatAge(remaining);
                model.getFormattedRemainingTime().set(Res.get("muSig.trade.period.remainingTime", formatted));
            } else {
                model.getFormattedRemainingTime().set(Res.get("muSig.trade.period.remainingTime.exceeded"));
            }
        }

        @Override
        public void onActivate() {
        }

        @Override
        public void onDeactivate() {
            if (disputeAgentTypePin != null) {
                disputeAgentTypePin.unbind();
                disputeAgentTypePin = null;
            }

            if (muSigTradeStatePin != null) {
                muSigTradeStatePin.unbind();
                muSigTradeStatePin = null;
            }
            unbindSecondTickPin();
        }

        void onOpenTradeGuide() {
            Navigation.navigateTo(NavigationTarget.MU_SIG_GUIDE);
        }

        void onRequestMediation() {
            if (model.getRequestMediationDisabled().get()) {
                return;
            }
            MuSigPendingTTradesUtils.requestMediation(model.getTrade(), tradeService);
        }

        private void unbindSecondTickPin() {
            if (secondTickPin != null) {
                secondTickPin.unbind();
                secondTickPin = null;
            }
        }
    }

    @Getter
    public static class Model implements bisq.desktop.common.view.Model {
        @Setter
        private MuSigOpenTradeChannel selectedChannel;
        @Setter
        private MuSigTrade trade;
        private final BooleanProperty requestMediationButtonVisible = new SimpleBooleanProperty();
        private final BooleanProperty isInMediation = new SimpleBooleanProperty();
        private final BooleanProperty myProfileBanned = new SimpleBooleanProperty();
        private final BooleanProperty peerBanned = new SimpleBooleanProperty();
        // MuSigTradeDisputeService sends no mediation request without both contract signatures
        private final BooleanProperty peersContractSignatureMissing = new SimpleBooleanProperty();
        private final BooleanBinding requestMediationDisabled = isInMediation.or(myProfileBanned)
                .or(peersContractSignatureMissing);
        // The ban line of the screen explains a disabled button under a ban: the own one in every state, the one of the
        // peer in a setup state, where it says that mediation is not available for the trade
        private final BooleanBinding requestMediationReasonVisible = requestMediationButtonVisible
                .and(peersContractSignatureMissing)
                .and(myProfileBanned.not())
                .and(peerBanned.not());
        private final IntegerProperty phaseIndex = new SimpleIntegerProperty();
        private final BooleanProperty phasesVisible = new SimpleBooleanProperty(true);
        private final BooleanProperty tradePeriodVisible = new SimpleBooleanProperty(true);
        private final StringProperty phase1Info = new SimpleStringProperty();
        private final StringProperty phase2Info = new SimpleStringProperty();
        private final StringProperty phase3Info = new SimpleStringProperty();
        private final StringProperty phase4Info = new SimpleStringProperty();
        private final StringProperty maxPeriod = new SimpleStringProperty();
        private final StringProperty formattedRemainingTime = new SimpleStringProperty();
        private final DoubleProperty remainingTime = new SimpleDoubleProperty();

        void reset() {
            selectedChannel = null;
            trade = null;
            requestMediationButtonVisible.set(false);
            isInMediation.set(false);
            myProfileBanned.set(false);
            peerBanned.set(false);
            peersContractSignatureMissing.set(false);
            phaseIndex.set(0);
            phasesVisible.set(true);
            tradePeriodVisible.set(true);
            phase1Info.set(null);
            phase2Info.set(null);
            phase3Info.set(null);
            phase4Info.set(null);
            maxPeriod.set(null);
            formattedRemainingTime.set(null);
            remainingTime.set(0L);
        }
    }

    public static class View extends bisq.desktop.common.view.View<VBox, Model, Controller> {
        private final static double WIDTH = 250;

        private final Label phase1Label, phase2Label, phase3Label, phase4Label,
                maxPeriod, remainingTimeLabel;
        private final Button requestMediationButton;
        private final Label requestMediationReasonLabel = new Label();
        private final BisqMenuItem openTradeGuide;
        private final List<Triple<HBox, Label, Badge>> phaseItems;
        private final VBox phasesVBox;
        private final ProgressBar remainingTimeProgressBar;
        private Subscription phaseIndexPin, remainingTimePin;

        public View(Model model, Controller controller) {
            super(new VBox(), model, controller);

            root.setMinWidth(WIDTH);
            root.setMaxWidth(WIDTH);

            Triple<HBox, Label, Badge> phaseItem1 = getPhaseItem(1);
            Triple<HBox, Label, Badge> phaseItem2 = getPhaseItem(2);
            Triple<HBox, Label, Badge> phaseItem3 = getPhaseItem(3);
            Triple<HBox, Label, Badge> phaseItem4 = getPhaseItem(4);

            HBox phase1HBox = phaseItem1.getFirst();
            HBox phase2HBox = phaseItem2.getFirst();
            HBox phase3HBox = phaseItem3.getFirst();
            HBox phase4HBox = phaseItem4.getFirst();

            phase1Label = phaseItem1.getSecond();
            phase2Label = phaseItem2.getSecond();
            phase3Label = phaseItem3.getSecond();
            phase4Label = phaseItem4.getSecond();

            phaseItems = List.of(phaseItem1, phaseItem2, phaseItem3, phaseItem4);

            maxPeriod = new Label();
            maxPeriod.getStyleClass().addAll("dimmed-text");

            remainingTimeProgressBar = new ProgressBar();
            remainingTimeProgressBar.setMinHeight(3);
            remainingTimeProgressBar.setMaxHeight(3);
            remainingTimeProgressBar.setMaxWidth(Double.MAX_VALUE);

            remainingTimeLabel = new Label();
            remainingTimeLabel.getStyleClass().addAll("bisq-text-4");

            openTradeGuide = new BisqMenuItem("trade-guide-grey", "trade-guide-white", Res.get("muSig.trade.guide.open"));

            VBox.setMargin(maxPeriod, new Insets(0, 0, 10, 0));
            VBox.setMargin(remainingTimeLabel, new Insets(5, 0, 30, 0));
            VBox tradeOptionsVBox = new VBox(
                    maxPeriod,
                    remainingTimeProgressBar,
                    remainingTimeLabel,
                    openTradeGuide);
            tradeOptionsVBox.setPadding(new Insets(0, 30, 0, 0));

            requestMediationButton = new Button(Res.get("muSig.trade.requestMediation"));
            requestMediationButton.getStyleClass().addAll("outlined-button", "request-mediation-button");
            requestMediationReasonLabel.setText(Res.get("muSig.trade.requestMediation.peersContractSignatureMissing"));
            requestMediationReasonLabel.getStyleClass().add("bisq-text-4");
            requestMediationReasonLabel.setWrapText(true);
            requestMediationReasonLabel.setMinHeight(Region.USE_PREF_SIZE);

            VBox.setMargin(phase1HBox, new Insets(25, 0, 0, 0));
            VBox.setMargin(tradeOptionsVBox, new Insets(40, 0, 0, 0));
            VBox.setMargin(requestMediationButton, new Insets(20, 0, 0, 0));
            VBox.setMargin(requestMediationReasonLabel, new Insets(8, 30, 0, 0));
            phasesVBox = new VBox(
                    phase1HBox,
                    getVLine(),
                    phase2HBox,
                    getVLine(),
                    phase3HBox,
                    getVLine(),
                    phase4HBox);
            root.getChildren().addAll(
                    phasesVBox,
                    Spacer.fillVBox(),
                    tradeOptionsVBox,
                    requestMediationButton,
                    requestMediationReasonLabel);
        }

        @Override
        protected void onViewAttached() {
            phase1Label.textProperty().bind(model.getPhase1Info());
            phase2Label.textProperty().bind(model.getPhase2Info());
            phase3Label.textProperty().bind(model.getPhase3Info());
            phase4Label.textProperty().bind(model.getPhase4Info());
            phasesVBox.visibleProperty().bind(model.getPhasesVisible());
            phasesVBox.managedProperty().bind(model.getPhasesVisible());
            requestMediationButton.visibleProperty().bind(model.getRequestMediationButtonVisible());
            requestMediationButton.managedProperty().bind(model.getRequestMediationButtonVisible());
            requestMediationButton.disableProperty().bind(model.getRequestMediationDisabled());
            // A disabled button shows no tooltip, so a screen reader names the reason
            requestMediationButton.accessibleHelpProperty().bind(Bindings.when(model.getMyProfileBanned())
                    .then(Res.get("muSig.trade.requestMediation.myProfileBanned"))
                    .otherwise(Bindings.when(model.getPeersContractSignatureMissing())
                            .then(Bindings.when(model.getPeerBanned())
                                    .then(Res.get("muSig.trade.requestMediation.peerBannedSetup"))
                                    .otherwise(Res.get("muSig.trade.requestMediation.peersContractSignatureMissing")))
                            .otherwise((String) null)));
            requestMediationReasonLabel.visibleProperty().bind(model.getRequestMediationReasonVisible());
            requestMediationReasonLabel.managedProperty().bind(model.getRequestMediationReasonVisible());

            maxPeriod.textProperty().bind(model.getMaxPeriod());
            for (Node node : List.of(maxPeriod, remainingTimeProgressBar, remainingTimeLabel)) {
                node.visibleProperty().bind(model.getTradePeriodVisible());
                node.managedProperty().bind(model.getTradePeriodVisible());
            }
            remainingTimeLabel.textProperty().bind(model.getFormattedRemainingTime());
            remainingTimePin = EasyBind.subscribe(model.getRemainingTime(), remainingTime -> {
                if (remainingTime != null) {
                    double progress = remainingTime.doubleValue();
                    remainingTimeProgressBar.setProgress(progress);

                    remainingTimeProgressBar.getStyleClass().remove("time-progress-bar");
                    remainingTimeLabel.getStyleClass().remove("bisq-text-yellow");
                    if (progress >= 1) {
                        remainingTimeProgressBar.getStyleClass().add("time-progress-bar");
                        remainingTimeLabel.getStyleClass().add("bisq-text-yellow");
                    }
                }

            });

            requestMediationButton.setOnAction(e -> controller.onRequestMediation());
            openTradeGuide.setOnAction(e -> controller.onOpenTradeGuide());
            phaseIndexPin = EasyBind.subscribe(model.getPhaseIndex(), this::phaseIndexChanged);
        }

        @Override
        protected void onViewDetached() {
            phase1Label.textProperty().unbind();
            phase2Label.textProperty().unbind();
            phase3Label.textProperty().unbind();
            phase4Label.textProperty().unbind();
            phasesVBox.visibleProperty().unbind();
            phasesVBox.managedProperty().unbind();
            requestMediationButton.visibleProperty().unbind();
            requestMediationButton.managedProperty().unbind();
            requestMediationButton.disableProperty().unbind();
            requestMediationButton.accessibleHelpProperty().unbind();
            requestMediationReasonLabel.visibleProperty().unbind();
            requestMediationReasonLabel.managedProperty().unbind();

            maxPeriod.textProperty().unbind();
            remainingTimeLabel.textProperty().unbind();
            for (Node node : List.of(maxPeriod, remainingTimeProgressBar, remainingTimeLabel)) {
                node.visibleProperty().unbind();
                node.managedProperty().unbind();
            }

            requestMediationButton.setOnAction(null);
            openTradeGuide.setOnAction(null);

            phaseIndexPin.unsubscribe();
            remainingTimePin.unsubscribe();
        }

        private void phaseIndexChanged(Number phaseIndex) {
            for (int index = 0; index < phaseItems.size(); index++) {
                Badge badge = phaseItems.get(index).getThird();
                badge.getStyleClass().clear();
                badge.getStyleClass().add("bisq-easy-trade-state-phase-badge");

                Label label = phaseItems.get(index).getSecond();
                label.getStyleClass().clear();

                if (index < phaseIndex.intValue()) {
                    // completed
                    ImageView checkMark = ImageUtil.getImageViewById("check-white");
                    checkMark.setOpacity(0.75);
                    badge.getLabel().setGraphic(checkMark);
                    badge.setText("");
                    badge.setLabelStyle(null);
                    badge.getStyleClass().add("bisq-easy-trade-state-phase-badge-completed");
                    label.getStyleClass().add("bisq-easy-trade-state-phase-completed");
                } else {
                    badge.setText(String.valueOf(index + 1));
                    badge.getLabel().setGraphic(null);
                    if (index == phaseIndex.intValue()) {
                        // current
                        badge.setLabelStyle("-fx-text-fill: white; -fx-font-family: \"IBM Plex Sans Bold\"");
                        badge.getStyleClass().add("bisq-easy-trade-state-phase-badge-current");
                        label.getStyleClass().add("bisq-easy-trade-state-phase-current");
                    } else {
                        // open
                        badge.setLabelStyle("-fx-text-fill: -fx-mid-text-color; -fx-font-family: \"IBM Plex Sans\"");
                        badge.getStyleClass().add("bisq-easy-trade-state-phase-badge-open");
                        label.getStyleClass().add("bisq-easy-trade-state-phase-open");
                    }
                }
            }
        }

        private static Region getVLine() {
            Region separator = Layout.vLine();
            separator.setMinHeight(10);
            separator.setMaxHeight(separator.getMinHeight());
            VBox.setMargin(separator, new Insets(5, 0, 5, 12));
            return separator;
        }

        private static Triple<HBox, Label, Badge> getPhaseItem(int index) {
            Label label = new Label();
            label.getStyleClass().add("bisq-easy-trade-state-phase");
            Badge badge = new Badge();
            HBox hBox = new HBox(7.5, badge, label);
            hBox.setAlignment(Pos.CENTER_LEFT);
            return new Triple<>(hBox, label, badge);
        }
    }
}
