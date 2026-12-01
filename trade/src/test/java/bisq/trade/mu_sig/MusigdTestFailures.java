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

package bisq.trade.mu_sig;

import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Errors as musigd sends them: a status with a {@code musigd.ErrorDetail} in the {@code grpc-status-details-bin}
 * trailer (bisq-musig ADR-0009 D3).
 */
public final class MusigdTestFailures {
    private static final Metadata.Key<byte[]> STATUS_DETAILS =
            Metadata.Key.of("grpc-status-details-bin", Metadata.BINARY_BYTE_MARSHALLER);

    private MusigdTestFailures() {
    }

    public static StatusRuntimeException failure(Status.Code code, Reason reason, Outcome outcome) {
        return failure(code, ErrorDetail.newBuilder().setReason(reason).setOutcome(outcome).build());
    }

    public static StatusRuntimeException failure(Status.Code code, ErrorDetail detail) {
        Metadata trailers = new Metadata();
        trailers.put(STATUS_DETAILS, statusBytes(detail.toByteString(), code));
        return Status.fromCode(code).withDescription("test failure").asRuntimeException(trailers);
    }

    public static StatusRuntimeException retryable() {
        return failure(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
    }

    public static StatusRuntimeException maybeApplied() {
        return failure(Status.Code.INTERNAL, Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED);
    }

    public static StatusRuntimeException permanent() {
        return failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    public static StatusRuntimeException setupAborted() {
        return failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_SETUP_ABORTED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private static byte[] statusBytes(ByteString detail, Status.Code code) {
        try {
            ByteString.Output anyOut = ByteString.newOutput();
            CodedOutputStream any = CodedOutputStream.newInstance(anyOut);
            any.writeString(1, "type.googleapis.com/musigd.ErrorDetail");
            any.writeBytes(2, detail);
            any.flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            CodedOutputStream status = CodedOutputStream.newInstance(out);
            status.writeInt32(1, code.value());
            status.writeString(2, "test failure");
            status.writeBytes(3, anyOut.toByteString());
            status.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
