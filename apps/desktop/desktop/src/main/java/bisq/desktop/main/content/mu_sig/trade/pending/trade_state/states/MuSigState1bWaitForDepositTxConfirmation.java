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
import bisq.bonded_roles.explorer.dto.Tx;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Pin;
import bisq.common.util.ExceptionUtil;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Browser;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.controls.validator.BitcoinTransactionValidator;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingState;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigTrade;
import com.google.common.annotations.VisibleForTesting;
import de.jensd.fx.fontawesome.AwesomeIcon;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The trade waits for the first confirmation of the DepositTx. The own daemon's chain watch decides it (ADR-0005), and
 * the trade moves on by itself. The block explorer lookup only informs the user, so its failure is retried and never
 * blocks the trade. The lookup tells the explorer which transaction the user is interested in, so it starts only when
 * the user asks for it.
 */
@Slf4j
public class MuSigState1bWaitForDepositTxConfirmation extends MuSigBaseState {
    // Not derived: the explorer lookup only informs the user, so its retries stay rare (BU-41). The mempool poll is
    // the one of the Bisq Easy lookup (StateMainChain3b)
    private static final long MIN_EXPLORER_RETRY_SECONDS = 10;
    private static final long MAX_EXPLORER_RETRY_SECONDS = 120;
    private static final long MEMPOOL_POLL_SECONDS = 20;

    private final Controller controller;

    public MuSigState1bWaitForDepositTxConfirmation(ServiceProvider serviceProvider,
                                                    MuSigTrade trade,
                                                    MuSigOpenTradeChannel channel) {
        controller = new Controller(serviceProvider, trade, channel);
    }

    public VBox getRoot() {
        return controller.getView().getRoot();
    }

    @VisibleForTesting
    Controller getController() {
        return controller;
    }

    /**
     * BU-41: 10 s after the first failed explorer lookup, doubling to 120 s.
     */
    @VisibleForTesting
    static long explorerRetryDelaySeconds(int failedLookups) {
        int exponent = Math.max(0, Math.min(failedLookups - 1, 4));
        return Math.min(MAX_EXPLORER_RETRY_SECONDS, MIN_EXPLORER_RETRY_SECONDS << exponent);
    }

    /**
     * The deposit timeout of the daemon (ADR-0005 D7, deposit-confirmation.md rule 13): from the depositDeadline tip on
     * it takes the trader's deposit funds back if the DepositTx is in no block at that tip (musigd timeouts.rs: a tip
     * at or above the deadline with 0 confirmations), so block depositDeadline is the last one which still counts.
     * While a reclaim is reported the line only names the deadline block: the headline and the info say what the
     * reclaim means (see isReclaimReported); an unknown value is pending, so the deadline stays. The block numbers are
     * given without grouping.
     */
    @VisibleForTesting
    static Optional<String> depositDeadlineText(@Nullable MuSigDaemonTradeStatus daemonStatus,
                                                @Nullable MuSigDepositTxStatus snapshot) {
        if (daemonStatus == null || daemonStatus.depositDeadline() == 0
                || (snapshot != null && snapshot.confirmations() > 0)) {
            return Optional.empty();
        }
        String deadline = String.valueOf(daemonStatus.depositDeadline());
        if (isReclaimReported(daemonStatus, snapshot)) {
            return Optional.of(Res.get("muSig.trade.state.phase1b.depositDeadline.reclaim", deadline));
        }
        if (snapshot != null && snapshot.tipHeight() > 0 && snapshot.tipHeight() < daemonStatus.depositDeadline()) {
            long blocksLeft = daemonStatus.depositDeadline() - snapshot.tipHeight();
            return Optional.of(Res.get("muSig.trade.state.phase1b.depositDeadline.remaining", deadline,
                    String.valueOf(blocksLeft), MuSigFormUtils.approximateTimeForBlocks(blocksLeft)));
        }
        return Optional.of(Res.get("muSig.trade.state.phase1b.depositDeadline", deadline));
    }

    /**
     * Whether the daemon reports a spend of the deposit funds other than the DepositTx (RECLAIMING or RECLAIMED) while
     * the DepositTx is in no block. The screen then says that the deposit may never be confirmed and that no payment
     * is due, instead of the wait for the first confirmation, so that it does not contradict the alert
     * (MuSigTradeAlert.DEPOSIT_TIMED_OUT). The block explorer lookup stays: it can show that the DepositTx got into a
     * block first, which ends the timeout.
     */
    @VisibleForTesting
    static boolean isReclaimReported(@Nullable MuSigDaemonTradeStatus daemonStatus,
                                     @Nullable MuSigDepositTxStatus snapshot) {
        return daemonStatus != null && daemonStatus.isDepositReclaimStarted()
                && (snapshot == null || snapshot.confirmations() == 0);
    }

    @VisibleForTesting
    static class Controller extends MuSigBaseState.Controller<Model, View> {
        private final static Map<String, Tx> CONFIRMED_TX_CACHE = new ConcurrentHashMap<>();
        // The transactions for which the user started the lookup in this session, so it continues after the screen
        // was left
        private final static Set<String> LOOKUP_STARTED_TX_IDS = ConcurrentHashMap.newKeySet();

        @VisibleForTesting
        static void clearSessionState() {
            CONFIRMED_TX_CACHE.clear();
            LOOKUP_STARTED_TX_IDS.clear();
        }

        private final ExplorerService explorerService;
        @Nullable
        private UIScheduler scheduler;
        @Nullable
        private CompletableFuture<Tx> requestFuture;
        @Nullable
        private Pin depositTxIdPin, depositTxStatusPin, observationAvailablePin, daemonTradeStatusPin;
        private int failedLookups;
        private String waitingInfo = "";

        private Controller(ServiceProvider serviceProvider,
                           MuSigTrade trade,
                           MuSigOpenTradeChannel channel) {
            super(serviceProvider, trade, channel);

            explorerService = serviceProvider.getBondedRolesService().getExplorerService();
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

            MuSigTrade trade = model.getTrade();
            if (trade.isBuyer()) {
                waitingInfo = Res.get("muSig.trade.state.phase1b.info.buyer", model.getNonBtcCurrencyCode());
            } else {
                waitingInfo = trade.getOffer().getMarket().isBaseCurrencyBitcoin()
                        ? Res.get("muSig.trade.state.phase1b.info.fiat", model.getNonBtcCurrencyCode())
                        : Res.get("muSig.trade.state.phase1b.info.crypto", model.getNonBtcCurrencyCode());
            }
            updateHeadlineAndInfo();

            failedLookups = 0;
            depositTxIdPin = trade.depositTxId().addObserver(txId -> UIThread.run(() -> onDepositTxId(txId)));
            depositTxStatusPin = trade.depositTxStatusObservable().addObserver(status ->
                    UIThread.run(this::updateChainStatus));
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateChainStatus));
            observationAvailablePin = trade.depositTxObservationAvailableObservable().addObserver(available ->
                    UIThread.run(this::updateChainStatus));
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
            Optional.ofNullable(depositTxIdPin).ifPresent(Pin::unbind);
            Optional.ofNullable(depositTxStatusPin).ifPresent(Pin::unbind);
            Optional.ofNullable(observationAvailablePin).ifPresent(Pin::unbind);
            Optional.ofNullable(daemonTradeStatusPin).ifPresent(Pin::unbind);
            depositTxIdPin = null;
            depositTxStatusPin = null;
            observationAvailablePin = null;
            daemonTradeStatusPin = null;
            stopLookup();
            // A new activation sees the txid again and starts the lookup again (onDepositTxId skips a known txid)
            model.getTxId().set(null);
        }

        public void openExplorer() {
            String txId = model.getTxId().get();
            if (!MuSigDepositTxStatus.isTxId(txId)) {
                return;
            }
            explorerService.getExplorerServiceProvider()
                    .ifPresent(provider -> Browser.open(provider.getBaseUrl() + "/" + provider.getTxPath() + "/" + txId));
        }

        private void onDepositTxId(@Nullable String txId) {
            if (!MuSigDepositTxStatus.isTxId(txId) || txId.equals(model.getTxId().get())) {
                return;
            }
            model.getTxId().set(txId);
            stopLookup();
            model.getConfirmationState().set(null);
            if (LOOKUP_STARTED_TX_IDS.contains(txId) || CONFIRMED_TX_CACHE.containsKey(txId)) {
                model.getExplorerLookupStarted().set(true);
                requestTx();
            } else {
                model.getExplorerLookupStarted().set(false);
                model.getConfirmationInfo().set(Res.get("muSig.trade.state.phase1b.explorer.optIn",
                        explorerService.getSelectedProviderBaseUrl()));
            }
        }

        void onStartExplorerLookup() {
            String txId = model.getTxId().get();
            if (!MuSigDepositTxStatus.isTxId(txId) || model.getExplorerLookupStarted().get()) {
                return;
            }
            LOOKUP_STARTED_TX_IDS.add(txId);
            model.getExplorerLookupStarted().set(true);
            failedLookups = 0;
            requestTx();
        }

        private void updateHeadlineAndInfo() {
            MuSigTrade trade = model.getTrade();
            boolean reclaim = isReclaimReported(trade.daemonTradeStatusObservable().get(),
                    trade.depositTxStatusObservable().get());
            // A setup state can show a confirmed DepositTx while the trade's own step of the setup has not completed
            // (deposit-confirmation.md rule 8), so the wait no longer names the confirmation. A confirmed snapshot with
            // a conflicted deposit input moves nothing on (same rule), so it keeps the waiting texts
            MuSigDepositTxStatus status = trade.depositTxStatusObservable().get();
            boolean confirmed = !reclaim && status != null && status.isConfirmed() && !status.depositConflicted();
            if (reclaim) {
                model.getHeadline().set(Res.get("muSig.trade.state.phase1b.headline.reclaim"));
                model.getInfo().set(Res.get("muSig.trade.state.phase1b.info.reclaim"));
            } else if (confirmed) {
                model.getHeadline().set(Res.get("muSig.trade.state.phase1b.headline.confirmed"));
                model.getInfo().set(Res.get("muSig.trade.state.phase1b.info.confirmed"));
            } else {
                model.getHeadline().set(Res.get("muSig.trade.state.phase1b.headline"));
                model.getInfo().set(waitingInfo);
            }
        }

        private void updateChainStatus() {
            updateHeadlineAndInfo();
            MuSigTrade trade = model.getTrade();
            model.getDepositDeadlineInfo().set(depositDeadlineText(trade.daemonTradeStatusObservable().get(),
                    trade.depositTxStatusObservable().get()).orElse(null));
            if (!Boolean.TRUE.equals(trade.depositTxObservationAvailableObservable().get())) {
                model.getChainStatusInfo().set(Res.get("muSig.trade.state.phase1b.chainStatus.unavailable"));
                return;
            }
            model.getChainStatusInfo().set(Optional.ofNullable(trade.depositTxStatusObservable().get())
                    .map(status -> status.confirmations() == 0
                            ? Res.get("muSig.trade.state.phase1b.chainStatus.unconfirmed")
                            : Res.get("muSig.trade.state.phase1b.chainStatus.confirmed", status.confirmations()))
                    .orElseGet(() -> Res.get("muSig.trade.state.phase1b.chainStatus.waiting")));
        }

        private void stopLookup() {
            if (scheduler != null) {
                scheduler.stop();
                scheduler = null;
            }
            if (requestFuture != null) {
                requestFuture.cancel(true);
                requestFuture = null;
            }
        }

        private void requestTx() {
            String txId = model.getTxId().get();
            Tx cachedTx = CONFIRMED_TX_CACHE.get(txId);
            if (cachedTx != null) {
                onConfirmedByExplorer();
                return;
            }

            model.getConfirmationInfo().set(Res.get("muSig.trade.state.phase3b.balance.help.explorerLookup",
                    explorerService.getSelectedProviderBaseUrl()));
            requestFuture = explorerService.requestTx(txId)
                    .whenComplete((tx, throwable) -> UIThread.run(() -> {
                        if (!txId.equals(model.getTxId().get()) || requestFuture == null) {
                            return;
                        }
                        requestFuture = null;
                        if (throwable == null) {
                            failedLookups = 0;
                            if (tx.getStatus().isConfirmed()) {
                                CONFIRMED_TX_CACHE.put(txId, tx);
                                onConfirmedByExplorer();
                            } else {
                                model.getConfirmationState().set(Model.ConfirmationState.IN_MEMPOOL);
                                model.getConfirmationInfo().set(Res.get("muSig.trade.state.phase1b.explorer.notConfirmed"));
                                scheduler = UIScheduler.run(this::requestTx).after(MEMPOOL_POLL_SECONDS, TimeUnit.SECONDS);
                            }
                        } else {
                            // A tx which the explorer does not know yet also ends here, so the lookup is retried
                            failedLookups++;
                            long retrySeconds = explorerRetryDelaySeconds(failedLookups);
                            model.getConfirmationState().set(Model.ConfirmationState.FAILED);
                            Throwable rootCause = ExceptionUtil.getRootCause(throwable);
                            model.getConfirmationInfo().set(Res.get("muSig.trade.state.phase1b.txId.failedWithRetry",
                                    explorerService.getSelectedProviderBaseUrl(),
                                    rootCause.getClass().getSimpleName(),
                                    ExceptionUtil.getRootCauseMessage(rootCause),
                                    retrySeconds));
                            scheduler = UIScheduler.run(this::requestTx).after(retrySeconds, TimeUnit.SECONDS);
                        }
                    }));
        }

        private void onConfirmedByExplorer() {
            model.getConfirmationState().set(Model.ConfirmationState.CONFIRMED);
            model.getConfirmationInfo().set(Res.get("muSig.trade.state.phase1b.explorer.confirmed"));
        }
    }

    @Getter
    static class Model extends MuSigBaseState.Model {
        enum ConfirmationState {
            IN_MEMPOOL,
            CONFIRMED,
            FAILED,
        }

        private final StringProperty headline = new SimpleStringProperty();
        private final StringProperty info = new SimpleStringProperty();
        private final StringProperty txId = new SimpleStringProperty();
        private final StringProperty confirmationInfo = new SimpleStringProperty();
        private final StringProperty chainStatusInfo = new SimpleStringProperty();
        private final StringProperty depositDeadlineInfo = new SimpleStringProperty();
        private final ObjectProperty<ConfirmationState> confirmationState = new SimpleObjectProperty<>();
        private final BooleanProperty explorerLookupStarted = new SimpleBooleanProperty();

        private Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final MaterialTextField txId;
        private final Button explorerLookupButton;
        private final MuSigWaitingAnimation waitingAnimation;
        private final WrappingText headline, info, chainStatus, depositDeadline;
        private Subscription confirmationStatePin, txIdPin;

        private View(Model model, Controller controller) {
            super(model, controller);

            headline = MuSigFormUtils.getHeadline(Res.get("muSig.trade.state.phase1b.headline"));
            info = MuSigFormUtils.getInfo();
            waitingAnimation = new MuSigWaitingAnimation(MuSigWaitingState.BITCOIN_CONFIRMATION);
            HBox waitingInfo = createWaitingInfo(waitingAnimation, headline, info);

            chainStatus = MuSigFormUtils.getInfo();
            depositDeadline = MuSigFormUtils.getInfo();

            txId = MuSigFormUtils.getTextField(Res.get("muSig.trade.state.phase1b.txId"), "", false);
            txId.setPromptText(Res.get("muSig.trade.state.phase1b.txId.prompt"));
            txId.setIcon(AwesomeIcon.EXTERNAL_LINK);
            txId.setIconTooltip(Res.get("muSig.trade.state.phase1b.txId.tooltip"));
            txId.setValidator(new BitcoinTransactionValidator());
            txId.filterMouseEventOnNonEditableText();

            explorerLookupButton = new Button(Res.get("muSig.trade.state.phase1b.explorer.optIn.button"));
            explorerLookupButton.getStyleClass().add("outlined-button");

            VBox.setMargin(txId, new Insets(10, 0, 5, 0));
            root.getChildren().addAll(waitingInfo, chainStatus, depositDeadline, txId, explorerLookupButton);
        }

        WrappingText depositDeadline() {
            return depositDeadline;
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            headline.textProperty().bind(model.getHeadline());
            info.textProperty().bind(model.getInfo());
            chainStatus.textProperty().bind(model.getChainStatusInfo());
            depositDeadline.textProperty().bind(model.getDepositDeadlineInfo());
            depositDeadline.visibleProperty().bind(model.getDepositDeadlineInfo().isNotNull());
            depositDeadline.managedProperty().bind(depositDeadline.visibleProperty());
            txId.helpProperty().bind(model.getConfirmationInfo());
            txIdPin = EasyBind.subscribe(model.getTxId(), value -> {
                txId.setText(value);
                if (value != null) {
                    txId.validate();
                }
            });

            confirmationStatePin = EasyBind.subscribe(model.getConfirmationState(), confirmationState -> {
                txId.getHelpLabel().getStyleClass().remove("tx-lookup-in-mempool");
                txId.getHelpLabel().getStyleClass().remove("tx-lookup-confirmed");
                txId.getHelpLabel().getStyleClass().remove("tx-lookup-failed");
                if (confirmationState != null) {
                    switch (confirmationState) {
                        case IN_MEMPOOL -> txId.getHelpLabel().getStyleClass().add("tx-lookup-in-mempool");
                        case CONFIRMED -> txId.getHelpLabel().getStyleClass().add("tx-lookup-confirmed");
                        case FAILED -> txId.getHelpLabel().getStyleClass().add("tx-lookup-failed");
                    }
                }
            });

            txId.getIconButton().setOnAction(e -> controller.openExplorer());
            // Shown once the transaction is known and until the user started the lookup
            explorerLookupButton.visibleProperty().bind(model.getTxId().isNotNull()
                    .and(model.getExplorerLookupStarted().not()));
            explorerLookupButton.managedProperty().bind(explorerLookupButton.visibleProperty());
            explorerLookupButton.setOnAction(e -> controller.onStartExplorerLookup());

            waitingAnimation.play();
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            headline.textProperty().unbind();
            info.textProperty().unbind();
            chainStatus.textProperty().unbind();
            depositDeadline.textProperty().unbind();
            depositDeadline.visibleProperty().unbind();
            depositDeadline.managedProperty().unbind();
            txId.helpProperty().unbind();
            txIdPin.unsubscribe();
            confirmationStatePin.unsubscribe();

            txId.getIconButton().setOnAction(null);
            explorerLookupButton.visibleProperty().unbind();
            explorerLookupButton.managedProperty().unbind();
            explorerLookupButton.setOnAction(null);

            txId.resetValidation();

            waitingAnimation.stop();
        }
    }
}
