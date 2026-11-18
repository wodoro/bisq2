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

package bisq.trade.mu_sig.protocol;

import bisq.common.fsm.Event;
import bisq.common.fsm.EventHandler;
import bisq.common.fsm.FsmException;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.MuSigReportErrorMessageHandler;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.protocol.TradeProtocol;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.InvocationTargetException;

@Slf4j
public abstract class MuSigProtocol extends TradeProtocol<MuSigTrade> {
    // Peers must use the same version (exact match), so bump it only when a fee, deposit or receiver
    // rule changes, not for a change that keeps peers compatible.
    public static final String VERSION = "2.0.0";

    /**
     * The fee, deposit and receiver rules are frozen per version, so every setup message of the peer
     * must carry ours (INV-0007-09). Checked before the message is read further or musigd is called.
     *
     * @throws IllegalArgumentException if the peer uses another version
     */
    public static void verifyPeersVersion(String peersVersion) {
        if (!VERSION.equals(peersVersion)) {
            throw new IllegalArgumentException("The peer uses another MuSig protocol version: "
                    + StringUtils.sanitizeForLog(peersVersion));
        }
    }

    public MuSigProtocol(ServiceProvider serviceProvider, MuSigTrade model) {
        super(VERSION, serviceProvider, model);
    }

    /**
     * A peer's error report ends the trade in FAILED_AT_PEER only before the commit point. After it the peer can
     * publish the DepositTx, so the report is recorded and the trade goes on (ADR-0009 D3 R4, INV-0009-29).
     */
    protected void configPeerErrorReport() {
        fromStates(MuSigTradeState.nonFinalStates(false))
                .on(MuSigReportErrorMessage.class)
                .run(MuSigReportErrorMessageHandler.class)
                .to(MuSigTradeState.FAILED_AT_PEER);

        fromStates(MuSigTradeState.nonFinalStates(true))
                .on(MuSigReportErrorMessage.class)
                .run(MuSigReportErrorMessageHandler.class)
                .stay();
    }

    @Override
    protected <E extends Event> EventHandler<E> newEventHandlerFromClass(Class<? extends EventHandler<E>> handlerClass) {
        try {
            return handlerClass.getDeclaredConstructor(ServiceProvider.class, MuSigTrade.class).newInstance(serviceProvider, model);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException |
                 NoSuchMethodException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    public void handle(Event event) {
        try {
            super.handle(event);
        } catch (FsmException fsmException) {
            // We ignore the exception as we handle FsmExceptions in the base class as an error state.
            // The client need to listen for that state for error handling.
        }
    }

    @Override
    protected void persist() {
        getServiceProvider().getMuSigTradeService().persist();
    }

    public MuSigTrade getTrade() {
        return getModel();
    }
}
