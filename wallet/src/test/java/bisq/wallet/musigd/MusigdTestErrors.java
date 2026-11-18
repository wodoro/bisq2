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

// The errors a test daemon sends like musigd: a google.rpc.Status (code = 1, message = 2, details = 3 holding an Any
// of musigd.ErrorDetail) in the grpc-status-details-bin trailer
public final class MusigdTestErrors {
    private MusigdTestErrors() {
    }

    public static StatusRuntimeException failure(Status.Code code, String description, Reason reason, Outcome outcome) {
        return failure(code, description, ErrorDetail.newBuilder().setReason(reason).setOutcome(outcome).build());
    }

    public static StatusRuntimeException failure(Status.Code code, String description, ErrorDetail detail) {
        Metadata trailers = new Metadata();
        trailers.put(MusigdChannel.STATUS_DETAILS,
                statusBytes(MusigdErrors.ERROR_DETAIL_TYPE_URL, detail.toByteString(), code, description));
        return Status.fromCode(code).withDescription(description).asRuntimeException(trailers);
    }

    static byte[] statusBytes(String typeUrl, ByteString value, Status.Code code, String message) {
        try {
            ByteString.Output anyOut = ByteString.newOutput();
            CodedOutputStream any = CodedOutputStream.newInstance(anyOut);
            any.writeString(1, typeUrl);
            any.writeBytes(2, value);
            any.flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            CodedOutputStream status = CodedOutputStream.newInstance(out);
            status.writeInt32(1, code.value());
            status.writeString(2, message);
            status.writeBytes(3, anyOut.toByteString());
            status.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
