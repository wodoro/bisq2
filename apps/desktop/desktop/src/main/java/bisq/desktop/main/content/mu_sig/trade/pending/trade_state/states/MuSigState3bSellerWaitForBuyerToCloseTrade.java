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
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Optional;

@Slf4j
public class MuSigState3bSellerWaitForBuyerToCloseTrade extends MuSigBaseState {
    private final Controller controller;

    public MuSigState3bSellerWaitForBuyerToCloseTrade(ServiceProvider serviceProvider,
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
     * From swapDueTip on the daemon publishes the seller's SwapTx and closes the trade by itself (bisq-musig ADR-0002
     * D4, close-timeouts.md rule 7). 0 means no such obligation, for example on a daemon without a chain engine; the
     * seller's own close timeout then closes the trade. The info above already says what happens when the key is late,
     * so this line gives only when. The block numbers are given without grouping.
     */
    @VisibleForTesting
    static Optional<String> swapDueText(@Nullable MuSigDaemonTradeStatus daemonStatus,
                                        @Nullable MuSigDepositTxStatus snapshot) {
        if (daemonStatus == null || daemonStatus.swapDueTip() == 0 || daemonStatus.isClosed()) {
            return Optional.empty();
        }
        long swapDueTip = daemonStatus.swapDueTip();
        String block = String.valueOf(swapDueTip);
        if (snapshot == null || snapshot.tipHeight() <= 0) {
            return Optional.of(Res.get("muSig.trade.state.phase3b.swapDue", block));
        }
        long blocksLeft = swapDueTip - snapshot.tipHeight();
        return blocksLeft > 0
                ? Optional.of(Res.get("muSig.trade.state.phase3b.swapDue.remaining", block, String.valueOf(blocksLeft),
                MuSigFormUtils.approximateTimeForBlocks(blocksLeft)))
                : Optional.of(Res.get("muSig.trade.state.phase3b.swapDue.reached"));
    }

    private static class Controller extends MuSigBaseState.Controller<Model, View> {
        @Nullable
        private Pin daemonTradeStatusPin, depositTxStatusPin;

        private Controller(ServiceProvider serviceProvider, MuSigTrade trade, MuSigOpenTradeChannel channel) {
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

            boolean isBaseCurrencyBitcoin = model.getTrade().getMarket().isBaseCurrencyBitcoin();

            model.setHeadline(isBaseCurrencyBitcoin
                    ? Res.get("muSig.trade.state.phase3b.waitForTradeClose.headline.fiat")
                    : Res.get("muSig.trade.state.phase3b.waitForTradeClose.headline.crypto"));
            model.setInfo(isBaseCurrencyBitcoin
                    ? Res.get("muSig.trade.state.phase3b.waitForTradeClose.info.fiat")
                    : Res.get("muSig.trade.state.phase3b.waitForTradeClose.info.crypto"));

            MuSigTrade trade = model.getTrade();
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateSwapDue));
            depositTxStatusPin = trade.depositTxStatusObservable().addObserver(status ->
                    UIThread.run(this::updateSwapDue));
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
            Optional.ofNullable(daemonTradeStatusPin).ifPresent(Pin::unbind);
            Optional.ofNullable(depositTxStatusPin).ifPresent(Pin::unbind);
            daemonTradeStatusPin = null;
            depositTxStatusPin = null;
        }

        private void updateSwapDue() {
            MuSigTrade trade = model.getTrade();
            model.getSwapDueInfo().set(swapDueText(trade.daemonTradeStatusObservable().get(),
                    trade.depositTxStatusObservable().get()).orElse(null));
        }
    }

    @Getter
    private static class Model extends MuSigBaseState.Model {
        @Setter
        private String headline;
        @Setter
        private String info;
        private final StringProperty swapDueInfo = new SimpleStringProperty();

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final WrappingText headline, info, swapDue;
        private final MuSigWaitingAnimation waitingAnimation;

        private View(Model model, Controller controller) {
            super(model, controller);

            waitingAnimation = new MuSigWaitingAnimation(MuSigWaitingState.PAYMENT);
            headline = MuSigFormUtils.getHeadline();
            info = MuSigFormUtils.getInfo();
            swapDue = MuSigFormUtils.getInfo();
            // In the text column, below the info whose "in time" it gives
            HBox waitingInfo = createWaitingInfo(waitingAnimation, headline, info, swapDue);
            root.getChildren().add(waitingInfo);
        }

        WrappingText swapDue() {
            return swapDue;
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            headline.setText(model.getHeadline());
            info.setText(model.getInfo());
            swapDue.textProperty().bind(model.getSwapDueInfo());
            swapDue.visibleProperty().bind(model.getSwapDueInfo().isNotNull());
            swapDue.managedProperty().bind(swapDue.visibleProperty());
            waitingAnimation.play();
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            swapDue.textProperty().unbind();
            swapDue.visibleProperty().unbind();
            swapDue.managedProperty().unbind();
            waitingAnimation.stop();
        }
    }
}
