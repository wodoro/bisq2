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

import bisq.common.fsm.FsmException;
import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigFsmErrorEventHandlerTest {
    @Test
    void aFailedDaemonCallIsDescribedByItsReasonAndOutcome() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReason(Reason.REASON_ILLEGAL_STATE)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_PERMANENT).build();
        FsmException exception = new FsmException(daemonFailure(Status.Code.FAILED_PRECONDITION,
                "operation only available for seller", detail), null);

        assertThat(MuSigFsmErrorEventHandler.toErrorMessage(exception))
                .contains("ILLEGAL_STATE", "NOT_APPLIED_PERMANENT", "operation only available for seller");
    }

    // The daemon's description can name local state, which a peer could provoke and read in the error report
    @Test
    void thePeerGetsReasonAndOutcomeButNotTheDaemonsDescription() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReason(Reason.REASON_INSUFFICIENT_FUNDS)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_PERMANENT).build();
        String description = "insufficient funds: 12345 sat available in /home/alice/.local/share/Bisq2/musigd";
        FsmException exception = new FsmException(daemonFailure(Status.Code.FAILED_PRECONDITION, description, detail),
                null);

        String peerMessage = MuSigFsmErrorEventHandler.toPeerErrorMessage(exception);

        assertThat(peerMessage).contains("INSUFFICIENT_FUNDS", "NOT_APPLIED_PERMANENT", "FAILED_PRECONDITION")
                .doesNotContain("12345", "/home/alice", "insufficient funds:");
        assertThat(MuSigFsmErrorEventHandler.toErrorMessage(exception)).contains(description);
    }

    @Test
    void aFailureOutsideTheDaemonGivesThePeerItsRootCauseMessageAsBefore() {
        FsmException exception = new FsmException(new IllegalStateException("no key share"), null);

        assertThat(MuSigFsmErrorEventHandler.toPeerErrorMessage(exception)).isEqualTo("no key share");
    }

    // A local failure which the peer may provoke must not tell the peer about this host
    @Test
    void anIoFailureGivesThePeerOnlyItsClassName() {
        FsmException ioFailure = new FsmException(new UncheckedIOException(
                new NoSuchFileException("/home/alice/.local/share/Bisq2/db/private/MuSigTradeStore")), null);
        FsmException invalidPath = new FsmException(new InvalidPathException("/home/alice/x", "illegal char"), null);

        assertThat(MuSigFsmErrorEventHandler.toPeerErrorMessage(ioFailure))
                .isEqualTo("Local failure: NoSuchFileException");
        assertThat(MuSigFsmErrorEventHandler.toPeerErrorMessage(invalidPath))
                .isEqualTo("Local failure: InvalidPathException");
        assertThat(MuSigFsmErrorEventHandler.toErrorMessage(ioFailure)).contains("/home/alice");
    }

    @Test
    void aProtocolCheckGivesThePeerItsText() {
        FsmException refused = new FsmException(new IllegalArgumentException("peerOutputPrvKeyShare must not be zero"),
                null);

        assertThat(MuSigFsmErrorEventHandler.toPeerErrorMessage(refused))
                .isEqualTo("peerOutputPrvKeyShare must not be zero");
    }

    @Test
    void aDaemonCallWithoutDetailIsMaybeApplied() {
        FsmException exception = new FsmException(Status.DEADLINE_EXCEEDED.asRuntimeException(), null);

        assertThat(MuSigFsmErrorEventHandler.toErrorMessage(exception)).contains("MAYBE_APPLIED");
    }

    @Test
    void otherFailuresKeepTheirRootCauseMessage() {
        FsmException exception = new FsmException(new IllegalStateException("no key share"), null);

        assertThat(MuSigFsmErrorEventHandler.toErrorMessage(exception)).contains("no key share");
    }

    // What musigd sends: google.rpc.Status{code = 1, message = 2, details = 3: Any{type_url = 1, value = 2}}.
    // A copy of MusigdTestErrors of the wallet tests, which the trade tests cannot use; keep both in step.
    private static StatusRuntimeException daemonFailure(Status.Code code, String description, ErrorDetail detail) {
        try {
            ByteString.Output any = ByteString.newOutput();
            CodedOutputStream anyOut = CodedOutputStream.newInstance(any);
            anyOut.writeString(1, "type.googleapis.com/musigd.ErrorDetail");
            anyOut.writeBytes(2, detail.toByteString());
            anyOut.flush();
            ByteString.Output status = ByteString.newOutput();
            CodedOutputStream statusOut = CodedOutputStream.newInstance(status);
            statusOut.writeInt32(1, code.value());
            statusOut.writeString(2, description);
            statusOut.writeBytes(3, any.toByteString());
            statusOut.flush();
            Metadata trailers = new Metadata();
            trailers.put(Metadata.Key.of("grpc-status-details-bin", Metadata.BINARY_BYTE_MARSHALLER),
                    status.toByteString().toByteArray());
            return Status.fromCode(code).withDescription(description).asRuntimeException(trailers);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // A refused step wraps the typed failure of its check, which the error report still names
    @Test
    void theTypedFailureOfARefusedStepIsKept() {
        TradeProtocolException check = new TradeProtocolException(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        FsmException failure = new FsmException(new MuSigStepRefusedException(check), null);

        assertThat(MuSigFsmErrorEventHandler.toTradeProtocolFailure(failure))
                .isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        assertThat(MuSigFsmErrorEventHandler.toTradeProtocolFailure(new FsmException(new IllegalStateException(), null)))
                .isEqualTo(TradeProtocolFailure.UNKNOWN);
    }

    // bisq-musig ADR-0003 D1: a setup which fails on a stale fee estimate at its expiry could not agree the fee rates,
    // an expected failure. Another daemon refusal stays unexpected
    @Test
    void aStaleFeeEstimateWhichEndsTheSetupIsNoAgreement() {
        ErrorDetail stale = ErrorDetail.newBuilder().setReason(Reason.REASON_FEE_ESTIMATE_STALE)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).build();
        ErrorDetail notOpen = ErrorDetail.newBuilder().setReason(Reason.REASON_WALLET_NOT_OPEN)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).build();
        ErrorDetail unfunded = ErrorDetail.newBuilder().setReason(Reason.REASON_INSUFFICIENT_FUNDS)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).build();

        assertThat(MuSigFsmErrorEventHandler.toTradeProtocolFailure(new FsmException(
                daemonFailure(Status.Code.FAILED_PRECONDITION, "no fresh fee estimate", stale), null)))
                .isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        // step-failures.md rule 5: the wallet could not fund the setup before it expired, also an expected failure
        assertThat(MuSigFsmErrorEventHandler.toTradeProtocolFailure(new FsmException(
                daemonFailure(Status.Code.FAILED_PRECONDITION, "more is needed", unfunded), null)))
                .isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
        assertThat(MuSigFsmErrorEventHandler.toTradeProtocolFailure(new FsmException(
                daemonFailure(Status.Code.FAILED_PRECONDITION, "wallet not open", notOpen), null)))
                .isEqualTo(TradeProtocolFailure.UNKNOWN);
    }
}
