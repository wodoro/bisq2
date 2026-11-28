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

package bisq.trade.mu_sig.events.taker;

import bisq.account.accounts.AccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.protocol.handler.TradeMessageSender;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;

/**
 * The taker's message to the maker with the own deposit PSBT and the own payment account data. The taker sends it
 * after its publish ({@link PublishDepositTxEventHandler}) and sends copies while the maker's account data is missing
 * (MuSigProtocol.resendTakersDepositMessage, deposit-confirmation.md rule 8c). A copy carries the same data as the
 * first message under a new id, and adds no line to the trade log.
 */
@Slf4j
public final class TakersDepositMessageSender implements TradeMessageSender<MuSigTrade> {
    private final ServiceProvider serviceProvider;
    private final MuSigTrade trade;

    public TakersDepositMessageSender(ServiceProvider serviceProvider, MuSigTrade trade) {
        this.serviceProvider = serviceProvider;
        this.trade = trade;
    }

    /**
     * Each message gets a new id: the maker's network layer drops a message equal to one which it processed in its run.
     * A trade message is equal by all its fields, and a copy differs from the first message only in its id.
     */
    public static SendAccountPayloadAndDepositTxMessage createMessage(MuSigTrade trade,
                                                                      DepositPsbt myDepositPsbt,
                                                                      AccountPayload<?> accountPayload) {
        // The maker could find the DepositTx on the chain; it gets it anyway
        return new SendAccountPayloadAndDepositTxMessage(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyself().getNetworkId(),
                trade.getPeer().getNetworkId(),
                new ByteArray(myDepositPsbt.getDepositPsbt()),
                accountPayload);
    }

    /**
     * Sends a copy. A send which fails is logged: a banned profile on either side fails it at once, and the network
     * layer resends a copy which it could not deliver. A taker without its own deposit PSBT or account data, which
     * only a damaged store can cause, sends nothing. It checks no condition of rule 8c, a trading restriction
     * included: the only caller, MuSigProtocol.resendTakersDepositMessage, checks them under the protocol monitor.
     */
    public void send() {
        checkState(trade.isTaker(), "Only the taker sends its deposit message");
        Optional<DepositPsbt> myDepositPsbt = trade.getMyself().getMyDepositPsbt();
        Optional<AccountPayload<?>> myAccountPayload = trade.getTaker().getAccountPayload();
        if (myDepositPsbt.isEmpty() || myAccountPayload.isEmpty()) {
            log.error("The own deposit PSBT or account data of trade {} is missing, so the maker gets no copy of the "
                    + "taker's deposit message.", trade.getId());
            return;
        }
        sendMessage(createMessage(trade, myDepositPsbt.get(), myAccountPayload.get()), serviceProvider, trade)
                .whenComplete((result, throwable) -> {
                    if (throwable != null) {
                        log.warn("The send of the copy of the deposit message of trade {} to the maker failed: {}",
                                trade.getShortId(), throwable.toString());
                    }
                });
    }
}
