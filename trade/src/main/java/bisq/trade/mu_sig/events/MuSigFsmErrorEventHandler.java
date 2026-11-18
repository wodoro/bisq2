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

package bisq.trade.mu_sig.events;

import bisq.common.fsm.FsmErrorEvent;
import bisq.common.fsm.FsmException;
import bisq.common.mu_sig.MusigdException;
import bisq.common.util.ExceptionUtil;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.wallet.musigd.MusigdErrors;
import com.google.common.base.Throwables;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static bisq.common.util.StringUtils.createUid;
import static bisq.common.util.StringUtils.truncate;
import static bisq.trade.bisq_easy.protocol.messages.BisqEasyReportErrorMessage.MAX_LENGTH_ERROR_MESSAGE;
import static bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage.MAX_LENGTH_STACKTRACE;

@Slf4j
public final class MuSigFsmErrorEventHandler extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, FsmErrorEvent> {
    private String errorMessage;
    private String peerErrorMessage;
    private String errorStackTrace;
    private TradeProtocolFailure tradeProtocolFailure;

    public MuSigFsmErrorEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(FsmErrorEvent event) {
        FsmException fsmException = event.getFsmException();
        if (fsmException.getCause() instanceof TradeProtocolException bisqEasyProtocolException) {
            tradeProtocolFailure = bisqEasyProtocolException.getTradeProtocolFailure();
        } else {
            tradeProtocolFailure = TradeProtocolFailure.UNKNOWN;
        }
        errorMessage = toErrorMessage(fsmException);
        peerErrorMessage = toPeerErrorMessage(fsmException);
        errorStackTrace = ExceptionUtil.getSafeStackTraceAsString(fsmException);
    }

    // The handler does not know which call failed
    private static final String UNKNOWN_RPC = "A musigd call";

    // A failed musigd call is described by its reason and outcome (ADR-0009 D3). The trade fails whatever the outcome:
    // retrying a NOT_APPLIED_RETRYABLE step and reconciling a MAYBE_APPLIED one are the FSM rules of WP-12.
    // Without a detail the outcome is decided as for a call that changes state, the case that assumes more effect.
    static String toErrorMessage(Throwable throwable) {
        return findMusigdException(throwable)
                .map(MusigdException::getMessage)
                .orElseGet(() -> ExceptionUtil.getRootCauseMessage(throwable));
    }

    // What the peer gets: reason and outcome of a daemon error, never the daemon's description, which can name local
    // wallet or host state that a peer could provoke and read
    static String toPeerErrorMessage(Throwable throwable) {
        return findMusigdException(throwable)
                .map(MusigdException::getSummary)
                .orElseGet(() -> toPeerTextOfLocalFailure(throwable));
    }

    // The text of a protocol check (Preconditions, a TradeProtocolException) names the refused data, which helps the
    // peer. Any other failure, such as I/O, persistence or a library's parser, can name paths or host state, so the
    // peer gets its class name only. The classes are compared exactly: subclasses such as InvalidPathException quote
    // local values.
    static String toPeerTextOfLocalFailure(Throwable throwable) {
        Throwable rootCause = Throwables.getRootCause(throwable);
        boolean protocolCheck = rootCause.getClass() == IllegalArgumentException.class
                || rootCause.getClass() == IllegalStateException.class
                || rootCause instanceof TradeProtocolException;
        return protocolCheck
                ? ExceptionUtil.getRootCauseMessage(throwable)
                : "Local failure: " + rootCause.getClass().getSimpleName();
    }

    private static Optional<MusigdException> findMusigdException(Throwable throwable) {
        return Throwables.getCausalChain(throwable).stream()
                .filter(StatusRuntimeException.class::isInstance)
                .findFirst()
                .map(statusException -> MusigdErrors.toMusigdException(UNKNOWN_RPC,
                        (StatusRuntimeException) statusException, true));
    }

    @Override
    protected void commit() {
        trade.setErrorData(tradeProtocolFailure, errorStackTrace, errorMessage);
    }

    @Override
    protected void sendMessage() {
        log.warn("We send the error message and stackTrace to our peer.\n" +
                "errorMessage={}\nstackTrace={}", errorMessage, errorStackTrace);
        send(new MuSigReportErrorMessage(createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyIdentity().getNetworkId(),
                trade.getPeer().getNetworkId(),
                truncate(peerErrorMessage, MAX_LENGTH_ERROR_MESSAGE),
                truncate(errorStackTrace, MAX_LENGTH_STACKTRACE),
                tradeProtocolFailure));
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("An error occurred.\n" +
                "We send the error message and stackTrace to our peer.");
    }
}