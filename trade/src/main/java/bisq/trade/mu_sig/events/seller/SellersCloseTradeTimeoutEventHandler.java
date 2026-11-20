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

package bisq.trade.mu_sig.events.seller;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigDaemonForcedClose;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.CloseTradeRequest;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * The seller's forced close with its Swap Tx (close-timeouts.md rule 7): a CloseTrade without a key share, which
 * queues the stored Swap Tx. After the daemon's own forced close it answers with the stored Swap Tx, or, with the share
 * of a late message G stored, with ILLEGAL_STATE; the closure is then done and stores no close response.
 */
@Slf4j
public final class SellersCloseTradeTimeoutEventHandler extends MuSigTradeEventHandler<MuSigTrade, SellersCloseTradeTimeoutEvent>
        implements MuSigDaemonStep<SellersCloseTradeTimeoutEvent> {
    private Optional<CloseTradeResponse> myCloseTradeResponse = Optional.empty();

    public SellersCloseTradeTimeoutEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(SellersCloseTradeTimeoutEvent event) {
        try {
            // ClosureType.UNCOOPERATIVE
            // *** SELLER FORCE-CLOSES TRADE ***
            CloseTradeRequest closeTradeRequest = CloseTradeRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .build();
            myCloseTradeResponse = Optional.of(CloseTradeResponse.fromProto(blockingStub.closeTrade(closeTradeRequest)));
        } catch (StatusRuntimeException e) {
            if (!MuSigDaemonForcedClose.isRefusalAfterTheDaemonsForcedClose(blockingStub, trade.getId(), e)) {
                throw e;
            }
            log.info("musigd closed trade {} Forced already and holds the buyer's key share of a late message G.",
                    trade.getId());
            myCloseTradeResponse = Optional.empty();
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        myCloseTradeResponse.ifPresent(trade.getMyself()::setMyCloseTradeResponse);
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Seller did not received peersOutputPrvKeyShare and the timeout got triggered.\n" +
                "Seller force-closed the trade.");
    }
}
