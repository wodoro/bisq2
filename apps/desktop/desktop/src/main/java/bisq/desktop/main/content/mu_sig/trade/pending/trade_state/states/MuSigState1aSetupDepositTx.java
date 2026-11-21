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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingState;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Optional;

@Slf4j
public class MuSigState1aSetupDepositTx extends MuSigBaseState {
    private final Controller controller;

    public MuSigState1aSetupDepositTx(ServiceProvider serviceProvider,
                                      MuSigTrade trade,
                                      MuSigOpenTradeChannel channel) {
        controller = new Controller(serviceProvider, trade, channel);
    }

    public VBox getRoot() {
        return controller.getView().getRoot();
    }

    @VisibleForTesting
    View getView() {
        return controller.getView();
    }

    /**
     * The taker published the DepositTx and waits for the peer's account data, so the deposit deadline of musigd
     * counts already (deposit-confirmation.md rule 13). The line is the one of the deposit wait.
     */
    @VisibleForTesting
    static Optional<String> depositDeadlineText(MuSigTradeState state,
                                                @Nullable MuSigDaemonTradeStatus daemonStatus,
                                                @Nullable MuSigDepositTxStatus snapshot) {
        return state == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX
                ? MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(daemonStatus, snapshot)
                : Optional.empty();
    }

    private static class Controller extends MuSigBaseState.Controller<Model, View> {
        @Nullable
        private Pin daemonTradeStatusPin, depositTxStatusPin;

        private Controller(ServiceProvider serviceProvider,
                           MuSigTrade trade,
                           MuSigOpenTradeChannel channel) {
            super(serviceProvider, trade, channel);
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
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateDepositDeadline));
            depositTxStatusPin = trade.depositTxStatusObservable().addObserver(status ->
                    UIThread.run(this::updateDepositDeadline));
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();

            Optional.ofNullable(daemonTradeStatusPin).ifPresent(Pin::unbind);
            Optional.ofNullable(depositTxStatusPin).ifPresent(Pin::unbind);
            daemonTradeStatusPin = null;
            depositTxStatusPin = null;
        }

        private void updateDepositDeadline() {
            MuSigTrade trade = model.getTrade();
            model.getDepositDeadlineInfo().set(depositDeadlineText(trade.getTradeState(),
                    trade.daemonTradeStatusObservable().get(), trade.depositTxStatusObservable().get()).orElse(null));
        }
    }

    @Getter
    private static class Model extends MuSigBaseState.Model {
        private final StringProperty depositDeadlineInfo = new SimpleStringProperty();

        private Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final MuSigWaitingAnimation waitingAnimation;
        private final WrappingText depositDeadline;

        private View(Model model, Controller controller) {
            super(model, controller);

            WrappingText headline = MuSigFormUtils.getHeadline(Res.get("muSig.trade.state.phase1a.headline"));
            WrappingText info = MuSigFormUtils.getInfo(Res.get("muSig.trade.state.phase1a.info"));
            waitingAnimation = new MuSigWaitingAnimation(MuSigWaitingState.BITCOIN_CONFIRMATION);
            HBox waitingInfo = createWaitingInfo(waitingAnimation, headline, info);
            depositDeadline = MuSigFormUtils.getInfo();

            root.getChildren().addAll(waitingInfo, depositDeadline);
        }

        WrappingText depositDeadline() {
            return depositDeadline;
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            depositDeadline.textProperty().bind(model.getDepositDeadlineInfo());
            depositDeadline.visibleProperty().bind(model.getDepositDeadlineInfo().isNotNull());
            depositDeadline.managedProperty().bind(depositDeadline.visibleProperty());
            waitingAnimation.play();
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            depositDeadline.textProperty().unbind();
            depositDeadline.visibleProperty().unbind();
            depositDeadline.managedProperty().unbind();
            waitingAnimation.stop();
        }
    }
}
