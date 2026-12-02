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
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingState;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigTimelocks;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * The trade is in a Warning state (warning-path.md): the peer's Warning Tx is confirmed, or musigd decided to post
 * the own one, which may not be confirmed yet. musigd answers or claims by itself, so the screen says what happens
 * next and from or until which block, and asks for nothing.
 */
public class MuSigStateWarningPath extends MuSigBaseState {
    private final Controller controller;

    public MuSigStateWarningPath(ServiceProvider serviceProvider, MuSigTrade trade, MuSigOpenTradeChannel channel) {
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
     * The block of the next step of the Warning path (warning-path.md rule 16): for the own Warning Tx the first tip of
     * the Claim Tx, for the peer's the response deadline of musigd and the first tip of the peer's Claim Tx. Empty
     * while the height of the Warning Tx or the network of musigd is unknown. The block numbers are given without
     * grouping.
     */
    @VisibleForTesting
    static Optional<String> timingText(MuSigTradeState state,
                                       Optional<MuSigDepositTxStatus> snapshot,
                                       Optional<BitcoinNetwork> network) {
        if (snapshot.isEmpty() || network.isEmpty()) {
            return Optional.empty();
        }
        Optional<Integer> warningTxHeight = snapshot.get().findWarningTxHeight();
        if (warningTxHeight.isEmpty()) {
            return Optional.empty();
        }
        MuSigTimelocks timelocks = MuSigTimelocks.of(network.get());
        int tip = snapshot.get().tipHeight();
        int claimTip = timelocks.firstClaimTip(warningTxHeight.get());
        if (state == MuSigTradeState.OWN_WARNING_TX_POSTED) {
            long blocksLeft = (long) claimTip - tip;
            return Optional.of(blocksLeft > 0
                    ? Res.get("muSig.trade.state.warningPath.own.timing", String.valueOf(claimTip),
                    String.valueOf(blocksLeft), MuSigFormUtils.approximateTimeForBlocks(blocksLeft))
                    : Res.get("muSig.trade.state.warningPath.own.timing.reached"));
        }
        if (state == MuSigTradeState.PEERS_WARNING_TX_SEEN) {
            if (tip >= claimTip) {
                return Optional.of(Res.get("muSig.trade.state.warningPath.peers.timing.claimable",
                        String.valueOf(claimTip)));
            }
            int deadline = timelocks.responseDeadline(warningTxHeight.get());
            long blocksLeft = (long) deadline - tip;
            return Optional.of(blocksLeft > 0
                    ? Res.get("muSig.trade.state.warningPath.peers.timing", String.valueOf(deadline),
                    String.valueOf(blocksLeft), MuSigFormUtils.approximateTimeForBlocks(blocksLeft),
                    String.valueOf(claimTip))
                    : Res.get("muSig.trade.state.warningPath.peers.timing.reached", String.valueOf(deadline),
                    String.valueOf(claimTip)));
        }
        return Optional.empty();
    }

    // musigd commits its own Warning state before the own Warning Tx leaves (warning-path.md rule 17), so the own step
    // says that the tx is confirmed only once the chain snapshot holds its height
    @VisibleForTesting
    static String headline(MuSigTradeState state, Optional<MuSigDepositTxStatus> snapshot) {
        if (state != MuSigTradeState.OWN_WARNING_TX_POSTED) {
            return Res.get("muSig.trade.state.warningPath.peers.headline");
        }
        return isWarningTxConfirmed(snapshot)
                ? Res.get("muSig.trade.state.warningPath.own.headline")
                : Res.get("muSig.trade.state.warningPath.own.headline.unconfirmed");
    }

    @VisibleForTesting
    static String info(MuSigTradeState state, Optional<MuSigDepositTxStatus> snapshot) {
        if (state != MuSigTradeState.OWN_WARNING_TX_POSTED) {
            return Res.get("muSig.trade.state.warningPath.peers.info");
        }
        return isWarningTxConfirmed(snapshot)
                ? Res.get("muSig.trade.state.warningPath.own.info")
                : Res.get("muSig.trade.state.warningPath.own.info.unconfirmed");
    }

    private static boolean isWarningTxConfirmed(Optional<MuSigDepositTxStatus> snapshot) {
        return snapshot.flatMap(MuSigDepositTxStatus::findWarningTxHeight).isPresent();
    }

    private static class Controller extends MuSigBaseState.Controller<Model, View> {
        @Nullable
        private Pin depositTxStatusPin;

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

            depositTxStatusPin = model.getTrade().depositTxStatusObservable().addObserver(status ->
                    UIThread.run(this::update));
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
            Optional.ofNullable(depositTxStatusPin).ifPresent(Pin::unbind);
            depositTxStatusPin = null;
        }

        private void update() {
            MuSigTrade trade = model.getTrade();
            MuSigTradeState state = trade.getTradeState();
            Optional<MuSigDepositTxStatus> snapshot = Optional.ofNullable(trade.depositTxStatusObservable().get());
            Optional<BitcoinNetwork> network = muSigTradeService.getMuSigDaemonInfoProvider().findDaemonInfo()
                    .map(MuSigDaemonInfo::getNetwork);
            model.getHeadline().set(headline(state, snapshot));
            model.getInfo().set(info(state, snapshot));
            model.getTiming().set(timingText(state, snapshot, network).orElse(null));
        }
    }

    @Getter
    private static class Model extends MuSigBaseState.Model {
        private final StringProperty headline = new SimpleStringProperty();
        private final StringProperty info = new SimpleStringProperty();
        private final StringProperty timing = new SimpleStringProperty();

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final WrappingText headline, info, timing;
        private final MuSigWaitingAnimation waitingAnimation;

        private View(Model model, Controller controller) {
            super(model, controller);

            waitingAnimation = new MuSigWaitingAnimation(MuSigWaitingState.BITCOIN_CONFIRMATION);
            headline = MuSigFormUtils.getHeadline();
            info = MuSigFormUtils.getInfo();
            timing = MuSigFormUtils.getInfo();
            HBox waitingInfo = createWaitingInfo(waitingAnimation, headline, info, timing);
            root.getChildren().add(waitingInfo);
        }

        WrappingText headline() {
            return headline;
        }

        WrappingText timing() {
            return timing;
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            headline.textProperty().bind(model.getHeadline());
            info.textProperty().bind(model.getInfo());
            timing.textProperty().bind(model.getTiming());
            timing.visibleProperty().bind(model.getTiming().isNotNull());
            timing.managedProperty().bind(timing.visibleProperty());
            waitingAnimation.play();
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            headline.textProperty().unbind();
            info.textProperty().unbind();
            timing.textProperty().unbind();
            timing.visibleProperty().unbind();
            timing.managedProperty().unbind();
            waitingAnimation.stop();
        }
    }
}
