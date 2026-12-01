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
import com.google.common.annotations.VisibleForTesting;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;
import io.grpc.Metadata;
import io.grpc.Status;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Decodes a failed musigd call into a {@link MusigdException} (bisq-musig ADR-0009 D3). musigd puts a {@code
 * google.rpc.Status} with one {@code musigd.ErrorDetail} into the {@code grpc-status-details-bin} trailer of every
 * error. The client decodes the two wrapper messages by hand, so it needs no protobuf classes of the google common
 * protos.
 * <p>
 * Rules: a detail decides over the status code; an unknown reason is decided by its outcome; an unknown outcome is
 * MAYBE_APPLIED. Without a detail, UNAUTHENTICATED is NOT_APPLIED_RETRYABLE (the next call reads the cookie again),
 * UNIMPLEMENTED is NOT_APPLIED_PERMANENT, a call this client never sent is NOT_APPLIED_RETRYABLE, and every other
 * code is MAYBE_APPLIED for a call that changes state and NOT_APPLIED_RETRYABLE for a call that only reads.
 */
@Slf4j
public final class MusigdErrors {
    static final String ERROR_DETAIL_TYPE_URL = "type.googleapis.com/musigd.ErrorDetail";
    // google.rpc.Status: int32 code = 1; string message = 2; repeated google.protobuf.Any details = 3
    private static final int STATUS_DETAILS_FIELD = 3;
    // google.protobuf.Any: string type_url = 1; bytes value = 2
    private static final int ANY_TYPE_URL_FIELD = 1;
    private static final int ANY_VALUE_FIELD = 2;

    private MusigdErrors() {
    }

    public static MusigdException toMusigdException(String rpcName, Throwable throwable, boolean changesState) {
        Status status = Status.fromThrowable(throwable);
        Metadata trailers = Status.trailersFromThrowable(throwable);
        Optional<String> description = Optional.ofNullable(status.getDescription());
        Optional<ErrorDetail> detail = trailers == null ? Optional.empty() : findErrorDetail(trailers);
        if (detail.isPresent()) {
            ErrorDetail errorDetail = detail.get();
            return new MusigdException(rpcName,
                    MusigdReason.fromNumber(errorDetail.getReasonValue()),
                    toOutcome(errorDetail.getOutcomeValue()),
                    status.getCode().name(),
                    true,
                    errorDetail.hasRetryAtTip() ? OptionalInt.of(errorDetail.getRetryAtTip()) : OptionalInt.empty(),
                    errorDetail.hasTxid() ? Optional.of(errorDetail.getTxid()) : Optional.empty(),
                    errorDetail.hasField() ? Optional.of(errorDetail.getField()) : Optional.empty(),
                    errorDetail.hasCause() ? Optional.of(errorDetail.getCause()) : Optional.empty(),
                    errorDetail.hasReserveShortfall()
                            ? Optional.of(MusigdReserveShortfall.fromUnsigned(
                            errorDetail.getReserveShortfall().getReserve(),
                            errorDetail.getReserveShortfall().getMissing()))
                            : Optional.empty(),
                    description,
                    throwable);
        }
        boolean notSent = status.getCause() instanceof MusigdCookieException;
        MusigdOutcome outcome = notSent ? MusigdOutcome.NOT_APPLIED_RETRYABLE : switch (status.getCode()) {
            case UNAUTHENTICATED -> MusigdOutcome.NOT_APPLIED_RETRYABLE;
            case UNIMPLEMENTED -> MusigdOutcome.NOT_APPLIED_PERMANENT;
            default -> changesState ? MusigdOutcome.MAYBE_APPLIED : MusigdOutcome.NOT_APPLIED_RETRYABLE;
        };
        return new MusigdException(rpcName,
                notSent ? MusigdReason.NOT_SENT : MusigdReason.UNSPECIFIED,
                outcome,
                status.getCode().name(),
                false,
                OptionalInt.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                description,
                throwable);
    }

    @VisibleForTesting
    static MusigdOutcome toOutcome(int number) {
        return switch (number) {
            case Outcome.OUTCOME_NOT_APPLIED_PERMANENT_VALUE -> MusigdOutcome.NOT_APPLIED_PERMANENT;
            case Outcome.OUTCOME_NOT_APPLIED_RETRYABLE_VALUE -> MusigdOutcome.NOT_APPLIED_RETRYABLE;
            default -> MusigdOutcome.MAYBE_APPLIED;
        };
    }

    // A malformed trailer is treated as absent: the code-based rule then decides, which never assumes less effect
    static Optional<ErrorDetail> findErrorDetail(Metadata trailers) {
        byte[] statusBytes = trailers.get(MusigdChannel.STATUS_DETAILS);
        if (statusBytes == null) {
            return Optional.empty();
        }
        try {
            return decodeStatusDetails(statusBytes);
        } catch (IOException e) {
            log.warn("musigd sent a status detail which cannot be decoded: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @VisibleForTesting
    static Optional<ErrorDetail> decodeStatusDetails(byte[] statusBytes) throws IOException {
        CodedInputStream status = CodedInputStream.newInstance(statusBytes);
        while (true) {
            int tag = status.readTag();
            if (tag == 0) {
                return Optional.empty();
            }
            if (WireFormat.getTagFieldNumber(tag) == STATUS_DETAILS_FIELD
                    && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                Optional<ErrorDetail> detail = decodeAny(status.readBytes());
                if (detail.isPresent()) {
                    return detail;
                }
            } else if (!status.skipField(tag)) {
                return Optional.empty();
            }
        }
    }

    private static Optional<ErrorDetail> decodeAny(ByteString anyBytes) throws IOException {
        CodedInputStream any = anyBytes.newCodedInput();
        String typeUrl = "";
        ByteString value = ByteString.EMPTY;
        while (true) {
            int tag = any.readTag();
            if (tag == 0) {
                break;
            }
            int fieldNumber = WireFormat.getTagFieldNumber(tag);
            boolean lengthDelimited = WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED;
            if (fieldNumber == ANY_TYPE_URL_FIELD && lengthDelimited) {
                typeUrl = any.readStringRequireUtf8();
            } else if (fieldNumber == ANY_VALUE_FIELD && lengthDelimited) {
                value = any.readBytes();
            } else if (!any.skipField(tag)) {
                break;
            }
        }
        if (!ERROR_DETAIL_TYPE_URL.equals(typeUrl)) {
            return Optional.empty();
        }
        try {
            return Optional.of(ErrorDetail.parseFrom(value));
        } catch (InvalidProtocolBufferException e) {
            throw new IOException("Invalid musigd.ErrorDetail", e);
        }
    }
}
