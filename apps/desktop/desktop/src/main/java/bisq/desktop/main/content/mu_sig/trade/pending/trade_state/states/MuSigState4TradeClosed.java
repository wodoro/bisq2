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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.bonded_roles.explorer.ExplorerService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.data.Pair;
import bisq.common.observable.Pin;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Browser;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.main.content.mu_sig.MuSigTradeFeeDisplay;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_details.MuSigTradeDetailsController;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.MuSigPendingTTradesUtils;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.presentation.formatters.DateFormatter;
import bisq.presentation.formatters.PriceFormatter;
import bisq.presentation.formatters.TimeFormatter;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import bisq.user.reputation.ReputationScore;
import bisq.user.reputation.ReputationService;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.ObservableSet;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;

import java.util.Optional;

@Slf4j
public class MuSigState4TradeClosed extends MuSigBaseState {
    protected final Controller controller;

    // tradeIdsOfClosureReads belongs to the trade screen, which outlives this step (MuSigTradeStateModel)
    public MuSigState4TradeClosed(ServiceProvider serviceProvider,
                                  MuSigTrade trade,
                                  MuSigOpenTradeChannel channel,
                                  ObservableSet<String> tradeIdsOfClosureReads) {
        controller = new Controller(serviceProvider, trade, channel, tradeIdsOfClosureReads);
    }

    public VBox getRoot() {
        return controller.getView().getRoot();
    }

    @VisibleForTesting
    View getView() {
        return controller.getView();
    }

    protected static class Controller extends MuSigBaseState.Controller<Model, View> {
        private final ReputationService reputationService;
        protected final ExplorerService explorerService;
        @Nullable
        private Pin warningPathClosurePin;
        private BooleanBinding closureReadPending;

        private final ObservableSet<String> tradeIdsOfClosureReads;

        protected Controller(ServiceProvider serviceProvider,
                             MuSigTrade trade,
                             MuSigOpenTradeChannel channel,
                             ObservableSet<String> tradeIdsOfClosureReads) {
            super(serviceProvider, trade, channel);
            this.tradeIdsOfClosureReads = tradeIdsOfClosureReads;

            explorerService = serviceProvider.getBondedRolesService().getExplorerService();
            reputationService = serviceProvider.getUserService().getReputationService();
        }

        @Override
        protected Model createModel(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            return new Model(trade, channel);
        }

        @Override
        protected View createView() {
            return new View(model, this);
        }

        @Override
        public void onActivate() {
            super.onActivate();
            String tradeId = model.getTrade().getId();
            closureReadPending = Bindings.createBooleanBinding(() -> tradeIdsOfClosureReads.contains(tradeId),
                    tradeIdsOfClosureReads);
            model.getClosureReadPending().bind(closureReadPending);

            // The trade domain sets the completed date when the trade completes
            MuSigTrade trade = model.getTrade();

            MuSigContract contract = trade.getContract();
            model.setPaymentProofDescription(Res.get("muSig.trade.state.phase4.txId"));
            model.setBlockExplorerLinkVisible(true);
            String paymentProof = trade.getDepositTxId();
            model.setPaymentProof(paymentProof);
            model.setPaymentProofVisible(paymentProof != null);
            UserProfile tradePeer = model.getChannel().getPeer();
            model.setTradePeer(tradePeer);
            model.setBuyer(trade.isBuyerInDisplayContext());
            model.setQuoteCurrency(trade.getOffer().getMarket().getQuoteCurrencyCode());
            model.setPaymentMethod(contract.getNonBtcSidePaymentMethodSpec().getShortDisplayString());
            model.setTradeId(trade.getShortId());
            // My own trade fee, from the rule the DepositTx pays, as in the trade details
            model.setTradeFee(MuSigTradeFeeDisplay.formatFee(contract.getOffer(), contract.getBtcSideAmount(),
                    trade.isMaker()));
            long takeOfferDate = contract.getTakeOfferDate();
            model.setTradeDate(DateFormatter.formatDateTime(takeOfferDate));

            String tradeDuration = trade.getTradeCompletedDate()
                    .map(tradeCompletedDate -> tradeCompletedDate - takeOfferDate)
                    .map(TimeFormatter::formatAge)
                    .orElse("");
            model.setTradeDuration(tradeDuration);

            model.setPrice(PriceFormatter.format(MuSigTradeUtils.getPriceQuote(trade)));
            model.setPriceSymbol(model.getMuSigOffer().getMarket().getMarketCodes());
            model.setTradePeerReputationScore(reputationService.findReputationScore(tradePeer).orElse(ReputationScore.NONE));
            // The resume and the read below can replace the closure while the screen shows the trade (warning-path.md
            // rule 11)
            warningPathClosurePin = trade.warningPathClosureObservable().addObserver(closure ->
                    UIThread.run(() -> {
                        model.getWarningPathHeadline().set(warningPathHeadline(trade).orElse(null));
                        model.getWarningPathOutcome().set(warningPathOutcome(trade).orElse(null));
                    }));
            muSigTradeService.rereadClosureOfClosedTrade(trade);
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
            model.getClosureReadPending().unbind();
            // The set of closure reads outlives this screen, so its listener goes with the screen, not with a GC
            Optional.ofNullable(closureReadPending).ifPresent(BooleanBinding::dispose);
            closureReadPending = null;
            Optional.ofNullable(warningPathClosurePin).ifPresent(Pin::unbind);
            warningPathClosurePin = null;
        }

        protected void onCloseCompletedTrade() {
            MuSigPendingTTradesUtils.readClosureAndConfirmClose(model.getTrade(), muSigTradeService,
                    tradeIdsOfClosureReads, this::doCloseCompletedTrade);
        }

        private void doCloseCompletedTrade() {
            muSigService.closeTrade(model.getTrade(), model.getChannel());
            goToTradeHistory();
        }

        private void goToTradeHistory() {
            Navigation.navigateTo(NavigationTarget.MU_SIG_HISTORY);
        }

        protected void onShowDetails() {
            Navigation.navigateTo(NavigationTarget.MU_SIG_TRADE_DETAILS,
                    new MuSigTradeDetailsController.InitData(model.getTrade(), model.getChannel()));
        }

        protected void onExportTrade() {
            MuSigPendingTTradesUtils.exportTrade(model.getTrade(), getView().getRoot().getScene());
        }

        public void openExplorer() {
            explorerService.getExplorerServiceProvider()
                    .ifPresent(provider -> {
                        String txPath = provider.getTxPath();
                        String txId = model.getPaymentProof();
                        String url = provider.getBaseUrl() + "/" + txPath + "/" + txId;
                        Browser.open(url);
                    });
        }

        protected void onCopyExplorerLink() {
            ClipboardUtil.copyToClipboard(getBlockExplorerUrl());
        }

        protected String getBlockExplorerUrl() {
            return explorerService.getExplorerServiceProvider()
                    .map(provider ->
                            provider.getBaseUrl() + "/" + provider.getTxPath() + "/" + model.getPaymentProof())
                    .orElse(Res.get("data.na"));
        }
    }

    /**
     * How the funds left a trade which closed on the Warning path, also when the closure replaced the trade's own one.
     */
    @VisibleForTesting
    static Optional<String> warningPathOutcome(MuSigTrade trade) {
        MuSigTradeState closure = trade.getClosureState();
        return closure.isWarningPathClosure()
                ? Optional.of(Res.get("muSig.trade.state.phase4.warningPath." + closure.name()))
                : Optional.empty();
    }

    @VisibleForTesting
    static Optional<String> warningPathHeadline(MuSigTrade trade) {
        MuSigTradeState closure = trade.getClosureState();
        return closure.isWarningPathClosure()
                ? Optional.of(Res.get("muSig.trade.state.phase4.warningPath.headline." + closure.name()))
                : Optional.empty();
    }

    @Setter
    @Getter
    protected static class Model extends MuSigBaseState.Model {
        private final StringProperty warningPathHeadline = new SimpleStringProperty();
        private final StringProperty warningPathOutcome = new SimpleStringProperty();
        private final BooleanProperty closureReadPending = new SimpleBooleanProperty();
        protected String paymentProof;
        protected String paymentProofDescription;
        protected boolean blockExplorerLinkVisible;
        protected boolean paymentProofVisible;
        protected UserProfile tradePeer;
        protected boolean isBuyer;
        protected String quoteCurrency;
        protected String paymentMethod;
        protected String tradeId;
        protected String tradeFee;
        protected String tradeDate;
        protected String tradeDuration;
        protected String price;
        protected String priceSymbol;
        protected Optional<String> txId = Optional.empty();
        protected ReputationScore tradePeerReputationScore;

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final UserProfileDisplay peerProfileDisplay;
        protected final Button closeTradeButton, exportButton, detailsButton;
        protected final MuSigTradeCompletedTable muSigTradeCompletedTable;
        private final WrappingText warningPathHeadline, warningPathOutcome;
        private Subscription warningPathOutcomePin;

        protected View(Model model, Controller controller) {
            super(model, controller);

            warningPathHeadline = MuSigFormUtils.getHeadline();
            warningPathOutcome = MuSigFormUtils.getInfo();
            muSigTradeCompletedTable = new MuSigTradeCompletedTable();
            peerProfileDisplay = new UserProfileDisplay();

            detailsButton = new Button(Res.get("muSig.trade.state.phase4.showDetails"));
            exportButton = new Button(Res.get("muSig.trade.state.phase4.exportTrade"));
            closeTradeButton = new Button(Res.get("muSig.trade.state.phase4.leaveChannel"));
            closeTradeButton.setDefaultButton(true);
            HBox buttons = new HBox(20, detailsButton, exportButton, closeTradeButton);
            buttons.setAlignment(Pos.BOTTOM_RIGHT);
            VBox.setMargin(buttons, new Insets(0, 0, 20, 0));

            VBox content = new VBox(10, warningPathHeadline, warningPathOutcome, muSigTradeCompletedTable, buttons);
            content.setMaxWidth(1160);
            root.getChildren().addAll(content);
            root.setAlignment(Pos.CENTER);
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            Optional<Pair<String, String>> txIdDescriptionAndValue = Optional.empty();
            if (model.isPaymentProofVisible()) {
                txIdDescriptionAndValue = Optional.of(new Pair<>(model.getPaymentProofDescription(), model.getPaymentProof()));
            }
            peerProfileDisplay.setUserProfile(model.getTradePeer());
            peerProfileDisplay.setReputationScore(model.getTradePeerReputationScore());
            muSigTradeCompletedTable.initialize(model.getMarket(),
                    peerProfileDisplay,
                    model.isBuyer(),
                    model.getBtcAmount(),
                    model.getNonBtcAmount(),
                    model.getPaymentMethod(),
                    model.getTradeId(),
                    model.getTradeFee(),
                    model.getTradeDate(),
                    model.getTradeDuration(),
                    model.getPrice(),
                    model.getPriceSymbol(),
                    txIdDescriptionAndValue);
            if (model.isBlockExplorerLinkVisible()) {
                muSigTradeCompletedTable.showBlockExplorerLink();
                muSigTradeCompletedTable.getOpenTxExplorerButton().setOnAction(e -> controller.openExplorer());
                muSigTradeCompletedTable.getCopyTxExplorerLinkButton().setOnAction(e -> controller.onCopyExplorerLink());
            }
            detailsButton.setOnAction(e -> controller.onShowDetails());
            exportButton.setOnAction(e -> controller.onExportTrade());
            closeTradeButton.setOnAction(e -> controller.onCloseCompletedTrade());
            closeTradeButton.disableProperty().bind(model.getClosureReadPending());
            warningPathHeadline.textProperty().bind(model.getWarningPathHeadline());
            warningPathHeadline.visibleProperty().bind(model.getWarningPathHeadline().isNotNull());
            warningPathHeadline.managedProperty().bind(warningPathHeadline.visibleProperty());
            warningPathOutcome.textProperty().bind(model.getWarningPathOutcome());
            warningPathOutcome.visibleProperty().bind(model.getWarningPathOutcome().isNotNull());
            warningPathOutcome.managedProperty().bind(warningPathOutcome.visibleProperty());
            warningPathOutcomePin = EasyBind.subscribe(model.getWarningPathOutcome(), outcome ->
                    muSigTradeCompletedTable.setCompletedAsAgreed(outcome == null));
        }

        WrappingText warningPathHeadline() {
            return warningPathHeadline;
        }

        WrappingText warningPathOutcome() {
            return warningPathOutcome;
        }

        Button closeTradeButton() {
            return closeTradeButton;
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            muSigTradeCompletedTable.dispose();
            peerProfileDisplay.dispose();

            detailsButton.setOnAction(null);
            exportButton.setOnAction(null);
            closeTradeButton.setOnAction(null);
            closeTradeButton.disableProperty().unbind();
            warningPathHeadline.textProperty().unbind();
            warningPathHeadline.visibleProperty().unbind();
            warningPathHeadline.managedProperty().unbind();
            warningPathOutcome.textProperty().unbind();
            warningPathOutcome.visibleProperty().unbind();
            warningPathOutcome.managedProperty().unbind();
            warningPathOutcomePin.unsubscribe();
        }
    }
}
