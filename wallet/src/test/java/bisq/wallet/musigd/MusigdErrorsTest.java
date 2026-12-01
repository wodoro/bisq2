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

package bisq.wallet.musigd;

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.musigd.protobuf.ReserveShortfall;
import com.google.protobuf.ByteString;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

// bisq-musig ADR-0009 D3: a detail decides over the code, an unknown reason by its outcome, an unknown outcome is
// MAYBE_APPLIED
class MusigdErrorsTest {
    @Test
    void everyOutcomeOfTheDetailIsDecoded() {
        assertThat(decode(Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT).getOutcome())
                .isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
        assertThat(decode(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).getOutcome())
                .isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
        assertThat(decode(Status.Code.INTERNAL, Reason.REASON_BROADCAST_FAILED, Outcome.OUTCOME_MAYBE_APPLIED).getOutcome())
                .isEqualTo(MusigdOutcome.MAYBE_APPLIED);
        assertThat(decode(Status.Code.INTERNAL, Reason.REASON_INTERNAL_ERROR, Outcome.OUTCOME_UNSPECIFIED).getOutcome())
                .isEqualTo(MusigdOutcome.MAYBE_APPLIED);
    }

    @Test
    void anOutcomeNumberThisClientDoesNotKnowIsMaybeApplied() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReasonValue(Reason.REASON_ILLEGAL_STATE_VALUE).setOutcomeValue(9).build();

        assertThat(MusigdErrors.toMusigdException("Rpc", failure(Status.Code.FAILED_PRECONDITION, detail), false).getOutcome())
                .isEqualTo(MusigdOutcome.MAYBE_APPLIED);
    }

    @Test
    void anUnknownReasonIsDecidedByItsOutcome() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReasonValue(500)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).build();

        MusigdException exception = MusigdErrors.toMusigdException("Rpc", failure(Status.Code.UNAVAILABLE, detail), true);

        assertThat(exception.getReason()).isEqualTo(MusigdReason.UNKNOWN);
        assertThat(exception.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
        assertThat(exception.isHasDaemonDetail()).isTrue();
    }

    @Test
    void everyReasonOfTheProtoHasItsJavaReasonWithTheSameNumberAndName() {
        for (Reason reason : Reason.values()) {
            if (reason == Reason.UNRECOGNIZED) {
                continue;
            }
            MusigdReason javaReason = MusigdReason.fromNumber(reason.getNumber());
            assertThat("REASON_" + javaReason.name()).isEqualTo(reason.name());
        }
        assertThat(Arrays.stream(MusigdReason.values()).filter(r -> r.getNumber() >= 0).count())
                .isEqualTo(Reason.values().length - 1);
    }

    @Test
    void theOptionalFieldsOfTheDetailAreKept() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReason(Reason.REASON_TX_NOT_YET_VALID)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE).setRetryAtTip(812)
                .setTxid("ab".repeat(32)).setField("swapTx").setCause("lock poisoned").build();

        MusigdException exception = MusigdErrors.toMusigdException("Rpc", failure(Status.Code.FAILED_PRECONDITION, detail), true);

        assertThat(exception.getRetryAtTip()).hasValue(812);
        assertThat(exception.getTxId()).hasValue("ab".repeat(32));
        assertThat(exception.getField()).hasValue("swapTx");
        assertThat(exception.getFaultCause()).hasValue("lock poisoned");
        assertThat(exception.getReason()).isEqualTo(MusigdReason.TX_NOT_YET_VALID);
    }

    // INSUFFICIENT_FUNDS of GetNonceShares names the reserve and what is missing, for the user's banner
    @Test
    void theReserveShortfallOfTheDetailIsKept() {
        ErrorDetail detail = ErrorDetail.newBuilder().setReason(Reason.REASON_INSUFFICIENT_FUNDS)
                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE)
                .setReserveShortfall(ReserveShortfall.newBuilder().setReserve(12_345).setMissing(67_890)).build();

        MusigdException exception = MusigdErrors.toMusigdException("GetNonceShares",
                failure(Status.Code.FAILED_PRECONDITION, detail), true);

        assertThat(exception.getReserveShortfall()).contains(new MusigdReserveShortfall(12_345, 67_890));

        ErrorDetail overflow = detail.toBuilder()
                .setReserveShortfall(ReserveShortfall.newBuilder().setReserve(-1).setMissing(1)).build();
        assertThat(MusigdErrors.toMusigdException("GetNonceShares",
                failure(Status.Code.FAILED_PRECONDITION, overflow), true).getReserveShortfall())
                .contains(new MusigdReserveShortfall(Long.MAX_VALUE, 1));
        ErrorDetail without = detail.toBuilder().clearReserveShortfall().build();
        assertThat(MusigdErrors.toMusigdException("GetNonceShares",
                failure(Status.Code.FAILED_PRECONDITION, without), true).getReserveShortfall()).isEmpty();
    }

    // The status code table without a detail (statuses which grpc-java produces itself)
    @Test
    void withoutADetailTheCodeAndTheKindOfCallDecide() {
        assertThat(codeOnly(Status.Code.UNAUTHENTICATED, true)).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
        assertThat(codeOnly(Status.Code.UNIMPLEMENTED, true)).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
        for (Status.Code code : new Status.Code[]{Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED,
                Status.Code.INTERNAL, Status.Code.UNKNOWN, Status.Code.CANCELLED, Status.Code.FAILED_PRECONDITION}) {
            assertThat(codeOnly(code, true)).as(code.name()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
            assertThat(codeOnly(code, false)).as(code.name()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
        }
    }

    @Test
    void aCallThisClientNeverSentHadNoEffect() {
        Status status = Status.UNAVAILABLE.withCause(
                new MusigdCookieException(MusigdCookieException.Reason.MISSING, "no cookie"));

        MusigdException exception = MusigdErrors.toMusigdException("Rpc", status.asRuntimeException(), true);

        assertThat(exception.getReason()).isEqualTo(MusigdReason.NOT_SENT);
        assertThat(exception.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
    }

    @Test
    void aDetailOfAnotherTypeIsIgnored() {
        Metadata trailers = new Metadata();
        trailers.put(MusigdChannel.STATUS_DETAILS, statusBytes("type.googleapis.com/google.rpc.DebugInfo",
                ByteString.copyFromUtf8("x")));

        assertThat(MusigdErrors.findErrorDetail(trailers)).isEmpty();
    }

    @Test
    void aMalformedTrailerIsTreatedAsAbsent() {
        Metadata trailers = new Metadata();
        trailers.put(MusigdChannel.STATUS_DETAILS, new byte[]{0x1a, 0x7f, 0x01});

        assertThat(MusigdErrors.findErrorDetail(trailers)).isEmpty();
    }

    static StatusRuntimeException failure(Status.Code code, ErrorDetail detail) {
        return MusigdTestErrors.failure(code, "refused", detail);
    }

    private static MusigdException decode(Status.Code code, Reason reason, Outcome outcome) {
        ErrorDetail detail = ErrorDetail.newBuilder().setReason(reason).setOutcome(outcome).build();
        // The kind of call does not matter once the daemon sent a detail
        return MusigdErrors.toMusigdException("Rpc", failure(code, detail), false);
    }

    private static MusigdOutcome codeOnly(Status.Code code, boolean changesState) {
        return MusigdErrors.toMusigdException("Rpc", Status.fromCode(code).asRuntimeException(), changesState).getOutcome();
    }

    private static byte[] statusBytes(String typeUrl, ByteString value) {
        return MusigdTestErrors.statusBytes(typeUrl, value, Status.Code.INTERNAL, "m");
    }
}
