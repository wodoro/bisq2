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
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingState;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigTrade;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
public class MuSigState2SellerWaitForPayment extends MuSigBaseState {
    private final Controller controller;

    public MuSigState2SellerWaitForPayment(ServiceProvider serviceProvider,
                                           MuSigTrade trade,
                                           MuSigOpenTradeChannel channel,
                                           ObservableBooleanValue knownCauseShown) {
        controller = new Controller(serviceProvider, trade, channel, knownCauseShown);
    }

    public VBox getRoot() {
        return controller.getView().getRoot();
    }

    private static class Controller extends MuSigBaseState.Controller<Model, View> {
        private Controller(ServiceProvider serviceProvider,
                           MuSigTrade trade,
                           MuSigOpenTradeChannel channel,
                           ObservableBooleanValue knownCauseShown) {
            super(serviceProvider, trade, channel);
            model.setKnownCauseShown(knownCauseShown);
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

            String nonBtcCurrencyCode = model.getNonBtcCurrencyCode();
            String formattedNonBtcAmount = model.getFormattedNonBtcAmount();
            boolean fiat = model.getMarket().isBaseCurrencyBitcoin();
            // A maker which moved on by its own confirmation before the taker's message, and a taker before the maker's
            // message, wait for the peer's account data (deposit-confirmation.md rules 8 and 9). The trade view builds
            // the step again when it arrives
            if (model.getTrade().getPeer().getAccountPayload().isEmpty()) {
                model.setHeadline(Res.get(fiat
                        ? "muSig.trade.state.phase2a.waitForAccountData.headline.fiat"
                        : "muSig.trade.state.phase2a.waitForAccountData.headline.crypto"));
                model.setInfo(Res.get(fiat
                        ? "muSig.trade.state.phase2a.waitForAccountData.info.fiat"
                        : "muSig.trade.state.phase2a.waitForAccountData.info.crypto"));
            } else if (fiat) {
                model.setHeadline(Res.get("muSig.trade.state.phase2a.waitForPayment.headline.fiat", nonBtcCurrencyCode));
                model.setInfo(Res.get("muSig.trade.state.phase2a.waitForPayment.info.fiat", formattedNonBtcAmount));
                model.setPeerRestrictionInfo(Res.get("muSig.trade.state.phase2a.peerRestriction.fiat"));
            } else {
                model.setHeadline(Res.get("muSig.trade.state.phase2a.waitForPayment.headline.crypto", nonBtcCurrencyCode));
                model.setInfo(Res.get("muSig.trade.state.phase2a.waitForPayment.info.crypto", formattedNonBtcAmount));
                model.setPeerRestrictionInfo(Res.get("muSig.trade.state.phase2a.peerRestriction.crypto"));
            }
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
        }
    }

    @Getter
    private static class Model extends MuSigBaseState.Model {
        @Setter
        private String headline;
        @Setter
        private String info;
        // trade-restrictions.md rule 1c: a restriction of the buyer, which this app cannot see, can hold the payment
        // message back, and the seller's own Warning Tx is offered in this state; null while the buyer's data is missing
        @Setter
        @Nullable
        private String peerRestrictionInfo;
        // Set while a line above the steps names the cause (a held message of the peer, or a ban of the own profile),
        // which this line must not contradict
        @Setter
        private ObservableBooleanValue knownCauseShown;

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final WrappingText headline, info, peerRestrictionInfo;
        private final MuSigWaitingAnimation waitingAnimation;

        private View(Model model, Controller controller) {
            super(model, controller);

            waitingAnimation = new MuSigWaitingAnimation(MuSigWaitingState.PAYMENT);
            headline = MuSigFormUtils.getHeadline();
            info = MuSigFormUtils.getInfo();
            peerRestrictionInfo = MuSigFormUtils.getInfo();
            HBox waitingInfo = createWaitingInfo(waitingAnimation, headline, info, peerRestrictionInfo);
            root.getChildren().add(waitingInfo);
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            headline.setText(model.getHeadline());
            info.setText(model.getInfo());
            peerRestrictionInfo.setText(model.getPeerRestrictionInfo());
            boolean hasPeerRestrictionInfo = model.getPeerRestrictionInfo() != null;
            peerRestrictionInfo.visibleProperty().bind(Bindings.createBooleanBinding(
                    () -> hasPeerRestrictionInfo && !model.getKnownCauseShown().get(), model.getKnownCauseShown()));
            peerRestrictionInfo.managedProperty().bind(peerRestrictionInfo.visibleProperty());
            waitingAnimation.play();
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            peerRestrictionInfo.visibleProperty().unbind();
            peerRestrictionInfo.managedProperty().unbind();
            waitingAnimation.stop();
        }
    }
}
