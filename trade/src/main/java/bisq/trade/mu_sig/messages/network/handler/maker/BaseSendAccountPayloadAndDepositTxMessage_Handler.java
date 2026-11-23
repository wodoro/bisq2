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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.account.accounts.AccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.common.data.ByteArray;
import bisq.common.util.StringUtils;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public abstract class BaseSendAccountPayloadAndDepositTxMessage_Handler extends MuSigTradeMessageHandlerAsMessageSender<MuSigTrade, SendAccountPayloadAndDepositTxMessage> {
    private ByteArray depositTx;
    private AccountPayload<?> accountPayload;

    public BaseSendAccountPayloadAndDepositTxMessage_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(SendAccountPayloadAndDepositTxMessage message) {
        checkArgument(MuSigTradeUtils.findPeersContractSaltedAccountPayloadHash(trade).isPresent(),
                "Peer salted account payload hash must be present in contract");
        checkArgument(MuSigTradeUtils.doesPeerAccountPayloadMatchContract(trade, message.getAccountPayload()),
                "Peer account payload does not match the salted account payload hash from the contract");
    }

    @Override
    protected void process(SendAccountPayloadAndDepositTxMessage message) {
        depositTx = message.getDepositTx();
        accountPayload = message.getAccountPayload();

        // Maybe remove makers offer
        if (serviceProvider.getSettingsService().getCloseMyOfferWhenTaken().get()) {
            MuSigOffer offer = trade.getContract().getOffer();
            serviceProvider.getOfferService().getMuSigOfferService().removeOffer(offer)
                    .whenComplete((deleteChatMessageResult, throwable) -> {
                        if (throwable == null) {
                            log.info("Offer with ID {} removed", offer.getId());
                        } else {
                            log.error("We got an error when removing offer with ID {}", offer.getId(), throwable);
                        }
                    });
        }

        // No publish of the DepositTx here: the maker holds the taker's signed deposit PSBT only from this message on,
        // which the taker sends after its own publish, so a publish would be a rebroadcast. The received depositTx is
        // stored without a check, and the maker's account data is sent without one: an open protocol point
        // (deposit-confirmation.md, residual risks)
    }

    @Override
    protected void commit() {
        trade.getPeer().setDepositTx(depositTx);
        trade.getPeer().setAccountPayload(accountPayload);
    }

    @Override
    protected void sendMessage() {
        // Now as the peer published the deposit transaction (and we have received it as well)
        // we send our payment account data.
        // We require that both peers exchange the account data to allow verification
        // that the buyer used the account defined in the contract to avoid fraud.

        AccountPayload<? extends PaymentMethod<?>> myAccountPayload = trade.getMaker().getAccountPayload().orElseThrow();
        send(new SendAccountPayloadMessage(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyIdentity().getNetworkId(),
                trade.getPeer().getNetworkId(),
                myAccountPayload));
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Maker received the published deposit tx and the peers account payload.\n" +
                "Maker sends account payload to taker.");
    }
}
