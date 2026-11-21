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
package bisq.trade.mu_sig.events.warning_path;

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigPsbtUnsignedTx;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.PublishWarningTxRequest;
import bisq.trade.protobuf.PublishWarningTxResponse;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.OptionalInt;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;

/**
 * Posts the trader's own Warning Tx through musigd (PublishWarningTx, warning-path.md rules 20 to 25), in a step whose
 * daemon call runs outside of the monitor of the trade (MuSigDaemonStep). musigd commits its own Warning state before
 * the Warning Tx leaves, so a successful answer moves the trade to OWN_WARNING_TX_POSTED.
 * <p>
 * The step is a user's decision, so it never runs again by itself: every refusal of the daemon, every answer which
 * may have applied, and an answer with another tx than the own Warning Tx (which may have applied too) is a refusal of
 * the step (MuSigStepRefusedException), which drops it and keeps the trade in its state. Once musigd decided, the trade
 * follows the daemon's state (MuSigDaemonClosure). In the own Warning state the same step submits the decided Warning
 * Tx again, which musigd answers from its queued entry.
 */
@Slf4j
public final class PublishOwnWarningTxEventHandler
        extends MuSigTradeEventHandler<MuSigTrade, PublishOwnWarningTxEvent>
        implements MuSigDaemonStep<PublishOwnWarningTxEvent> {
    static final String RPC_NAME = "PublishWarningTx";
    static final String TRADE_LOG_MESSAGE = "The trader posted its own Warning Tx. The peer can answer it until the "
            + "Claim Tx can be mined; otherwise musigd claims the escrow.";

    // Read under the monitor in prepare, used by the daemon call without it
    private String tradeId;
    private String ownWarningTxId;
    private boolean resubmission;

    public PublishOwnWarningTxEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verifyIntegrity(PublishOwnWarningTxEvent event) {
        resubmission = trade.getTradeState() == MuSigTradeState.OWN_WARNING_TX_POSTED;
        if (!resubmission) {
            MuSigOwnWarningTxEligibility.Eligibility eligibility =
                    MuSigOwnWarningTxEligibility.check(trade, tradeService.findDaemonNetwork());
            checkState(eligibility.isEligible(), "The own Warning Tx of trade %s cannot be posted now: %s",
                    trade.getId(), eligibility.blocker());
        }
        tradeId = trade.getId();
        ownWarningTxId = trade.findOwnWarningTxId()
                .orElseThrow(() -> new IllegalStateException("Trade " + trade.getId()
                        + " has no txid of its own Warning Tx"));
    }

    @Override
    protected void process(PublishOwnWarningTxEvent event) {
        PublishWarningTxResponse response;
        try {
            response = blockingStub.publishWarningTx(PublishWarningTxRequest.newBuilder()
                    .setTradeId(tradeId)
                    .build());
        } catch (StatusRuntimeException e) {
            MusigdException error = MusigdErrors.toMusigdException(RPC_NAME, e, true);
            throw new MuSigStepRefusedException(error);
        }
        try {
            // musigd posts the Warning Tx which both traders signed at the setup, not another tx
            String txId = MuSigPsbtUnsignedTx.txIdOfTransaction(response.getWarningTx().toByteArray());
            checkArgument(txId.equals(ownWarningTxId), "musigd posted the tx %s, not the own Warning Tx %s of trade %s",
                    txId, ownWarningTxId, tradeId);
        } catch (RuntimeException e) {
            // musigd answered, so it committed its own Warning state. An answer which the client cannot match with the
            // own Warning Tx is one which may have applied, and the trade follows the daemon's state (rule 22)
            log.error("musigd answered the own Warning Tx {} of trade {} with another or an unreadable tx",
                    ownWarningTxId, tradeId, e);
            throw new MuSigStepRefusedException(answerNotOfTheOwnWarningTx(e));
        }
    }

    // A daemon fault, decided by the client without an ErrorDetail of the daemon
    private static MusigdException answerNotOfTheOwnWarningTx(RuntimeException cause) {
        return new MusigdException(RPC_NAME,
                MusigdReason.UNSPECIFIED,
                MusigdOutcome.MAYBE_APPLIED,
                Status.Code.OK.name(),
                false,
                OptionalInt.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.ofNullable(cause.getMessage()),
                cause);
    }

    @Override
    protected void commit() {
        if (resubmission) {
            log.info("musigd submitted the own Warning Tx {} of trade {} again", ownWarningTxId, tradeId);
            return;
        }
        MuSigWarningPathEventHandler.leaveTheCooperativePath(tradeService, trade, false);
        trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.POSTED);
    }

    @Override
    protected void sendLogMessage() {
        if (!resubmission) {
            sendLogMessage(TRADE_LOG_MESSAGE);
        }
    }
}
