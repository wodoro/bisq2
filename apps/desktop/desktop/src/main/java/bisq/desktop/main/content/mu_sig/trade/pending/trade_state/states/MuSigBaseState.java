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

import bisq.account.AccountService;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.common.market.Market;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.main.content.mu_sig.trade.components.MuSigWaitingAnimation;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeFormatter;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.user.identity.UserIdentityService;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Optional;


@Slf4j
public abstract class MuSigBaseState {
    /**
     * The confirmation of a payment step which a restriction can refuse after the trade service accepted it
     * (trade-restrictions.md rule 1b).
     *
     * @param stepEvent  The event of the step, which stays in the event queue of a kept step
     * @param refusedKey The hint while the confirmation may not have been sent
     * @param keptKey    The hint while the kept step waits for the end of the restriction
     */
    protected record RestrictedConfirmation(Class<? extends MuSigTradeEvent> stepEvent,
                                            String refusedKey,
                                            String keptKey) {
    }

    protected static abstract class Controller<M extends Model, V extends View<?, ?>> implements bisq.desktop.common.view.Controller {
        private static final long REFUSAL_CHECK_INTERVAL_MS = 1000;

        protected final M model;
        @Getter
        protected final V view;
        protected final MuSigTradeService muSigTradeService;
        protected final MuSigService muSigService;
        protected final ChatService chatService;
        protected final AccountService accountService;
        protected final UserIdentityService userIdentityService;
        protected final MuSigOpenTradeChannelService channelService;
        protected final LeavePrivateChatManager leavePrivateChatManager;
        // The payment or the receipt confirmation of this step, once the trade service accepted it
        private Optional<RestrictedConfirmation> acceptedConfirmation = Optional.empty();
        private boolean confirmationKept;
        @Nullable
        private UIScheduler refusalCheckScheduler;

        protected Controller(ServiceProvider serviceProvider,
                             MuSigTrade trade,
                             MuSigOpenTradeChannel channel) {
            chatService = serviceProvider.getChatService();
            muSigTradeService = serviceProvider.getTradeService().getMuSigTradeService();
            muSigService = serviceProvider.getMuSigService();
            accountService = serviceProvider.getAccountService();
            userIdentityService = serviceProvider.getUserService().getUserIdentityService();
            channelService = serviceProvider.getChatService().getMuSigOpenTradeChannelService();
            leavePrivateChatManager = chatService.getLeavePrivateChatManager();

            model = createModel(trade, channel);
            view = createView();
        }

        protected abstract V createView();

        protected abstract M createModel(MuSigTrade trade, MuSigOpenTradeChannel channel);

        @Override
        public void onActivate() {
            MuSigTrade trade = model.getTrade();

            String baseSideAmount = MuSigTradeFormatter.formatBaseSideAmount(trade);
            String formatBaseSideAmount = MuSigTradeFormatter.formatBaseSideAmountWithCode(trade);
            String quoteSideAmount = MuSigTradeFormatter.formatQuoteSideAmount(trade);
            String formatQuoteSideAmount = MuSigTradeFormatter.formatQuoteSideAmountWithCode(trade);
            if (model.getMarket().isBaseCurrencyBitcoin()) {
                model.setBtcAmount(baseSideAmount);
                model.setFormattedBtcAmount(formatBaseSideAmount);
                model.setNonBtcAmount(quoteSideAmount);
                model.setFormattedNonBtcAmount(formatQuoteSideAmount);
            } else {
                model.setBtcAmount(quoteSideAmount);
                model.setFormattedBtcAmount(formatQuoteSideAmount);
                model.setNonBtcAmount(baseSideAmount);
                model.setFormattedNonBtcAmount(formatBaseSideAmount);
            }
            // A step which is shown again after a deactivation checks again, so that a kept hint and the disabled
            // button do not outlive the restriction
            if (acceptedConfirmation.isPresent()) {
                checkRefusalByRestriction();
                startRefusalCheck();
            }
        }

        @Override
        public void onDeactivate() {
            if (refusalCheckScheduler != null) {
                refusalCheckScheduler.stop();
                refusalCheckScheduler = null;
            }
        }

        /**
         * The trade service accepted the payment or the receipt confirmation of this step and handed its step to the
         * protocol, which reads the trade restriction again right before the step (trade-restrictions.md rule 1b). A
         * restriction which begins in between refuses the step, which keeps the trade in its state and leaves no
         * outcome on the trade; a kept step, whose event stays in the event queue, runs by itself once the restriction
         * has ended. So while this step is shown, a restriction tells that the confirmation may not have been sent, or
         * that it waits. The trade view replaces the step once the state moves on.
         */
        protected void onConfirmationAccepted(RestrictedConfirmation confirmation) {
            acceptedConfirmation = Optional.of(confirmation);
            model.getRestrictedConfirmationHint().set(null);
            setConfirmationKept(false);
            startRefusalCheck();
        }

        private void startRefusalCheck() {
            if (refusalCheckScheduler == null) {
                refusalCheckScheduler = UIScheduler.run(this::checkRefusalByRestriction)
                        .periodically(REFUSAL_CHECK_INTERVAL_MS);
            }
        }

        // After the end of the restriction the refused hint stays, as it tells what to do then. The kept hint goes: the
        // end of the restriction runs the kept step, and the trade alert speaks for it if it fails again
        void checkRefusalByRestriction() {
            acceptedConfirmation.ifPresent(confirmation -> {
                if (muSigTradeService.isTradeRestricted()) {
                    boolean kept = muSigTradeService.isStepKept(model.getTrade(), confirmation.stepEvent());
                    model.getRestrictedConfirmationHint()
                            .set(Res.get(kept ? confirmation.keptKey() : confirmation.refusedKey()));
                    setConfirmationKept(kept);
                    if (!kept) {
                        onConfirmationRefusedByRestriction();
                    }
                } else if (confirmationKept) {
                    model.getRestrictedConfirmationHint().set(null);
                    setConfirmationKept(false);
                }
            });
        }

        /**
         * Whether the accepted confirmation waits as a kept step while a restriction lasts. The step then disables its
         * confirm button, as the kept hint says not to confirm again.
         */
        protected boolean isConfirmationKept() {
            return confirmationKept;
        }

        protected void onConfirmationKeptChanged() {
        }

        /**
         * The confirmation of this step may not have been sent, as a restriction refused its step or began while its
         * daemon call was under way (trade-restrictions.md rule 1b). The refused hint tells the user to confirm again
         * once the restriction has ended. Called on each check while the restriction lasts.
         */
        protected void onConfirmationRefusedByRestriction() {
        }

        private void setConfirmationKept(boolean kept) {
            if (confirmationKept != kept) {
                confirmationKept = kept;
                onConfirmationKeptChanged();
            }
        }

        @VisibleForTesting
        boolean isRefusalCheckRunning() {
            return refusalCheckScheduler != null;
        }

        protected void sendTradeLogMessage(String encoded) {
            chatService.getMuSigOpenTradeChannelService().sendTradeLogMessage(encoded, model.getChannel());
        }
    }

    @Getter
    protected static class Model implements bisq.desktop.common.view.Model {
        protected final MuSigTrade trade;
        protected final MuSigOpenTradeChannel channel;
        protected final String quoteCode;
        protected final Market market;
        protected final String nonBtcCurrencyCode;
        @Setter
        protected String btcAmount;
        @Setter
        protected String formattedBtcAmount;
        @Setter
        protected String nonBtcAmount;
        @Setter
        protected String formattedNonBtcAmount;
        // trade-restrictions.md rule 1b: what a restriction which began after the accepted confirmation means for it
        protected final StringProperty restrictedConfirmationHint = new SimpleStringProperty();

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            this.trade = trade;
            this.channel = channel;

            market = trade.getContract().getOffer().getMarket();
            quoteCode = market.getQuoteCurrencyCode();
            nonBtcCurrencyCode = market.getRelevantCurrencyCode();
        }

        protected MuSigOffer getMuSigOffer() {
            return trade.getOffer();
        }
    }

    public static class View<M extends Model, C extends Controller<?, ?>>
            extends bisq.desktop.common.view.View<VBox, M, C> {

        protected View(M model, C controller) {
            super(new VBox(10), model, controller);
        }

        @Override
        protected void onViewAttached() {
        }

        @Override
        protected void onViewDetached() {
        }

        protected HBox createWaitingInfo(MuSigWaitingAnimation animation,
                                         WrappingText headline,
                                         WrappingText info,
                                         WrappingText... moreInfo) {
            animation.setAlignment(Pos.CENTER);
            VBox text = new VBox(headline, info);
            text.getChildren().addAll(moreInfo);
            text.setAlignment(Pos.CENTER_LEFT);
            text.setSpacing(10);
            return new HBox(20, animation, text);
        }
    }
}
