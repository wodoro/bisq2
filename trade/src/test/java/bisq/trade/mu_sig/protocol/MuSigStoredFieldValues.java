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

import bisq.common.observable.Observable;
import bisq.common.proto.Proto;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Compares the fields which a stored message sets with the members of the object which the current code reads from it,
 * by their names. A change which exchanges two fields in both toProto and fromProto writes a stored trade again
 * unchanged, but reads each value into the member of the other.
 */
final class MuSigStoredFieldValues {
    // The fields whose member has another name or is in another object, as the path of the members from the object which
    // holds the message. An empty path is that object itself
    private static final Map<String, String> MEMBER_PATHS = Map.ofEntries(
            Map.entry("trade.Trade.muSigTrade", ""),
            Map.entry("trade.Trade.queuedTradeMessages", "eventQueue"),
            Map.entry("trade.TradeParty.muSigTradeParty", ""),
            Map.entry("trade.MuSigTrade.agreedDepositTxFeeRate", "agreedFeeRates.depositTxFeeRate"),
            Map.entry("trade.MuSigTrade.agreedPreparedTxFeeRate", "agreedFeeRates.preparedTxFeeRate"),
            Map.entry("trade.MuSigTradeParty.mediationResultRejected", "mediationResultRejectedObservable"),
            Map.entry("trade.MuSigClosedTrade.trade", "disputeEvidence"),
            Map.entry("trade.MuSigClosedTrade.reducedTrade", ""),
            Map.entry("trade.MuSigReducedTrade.id", "tradeId"),
            Map.entry("trade.MuSigReducedTrade.state", "tradeState"),
            Map.entry("musigrpc.FeeRateBounds.minSatPerKwu", "min"),
            Map.entry("musigrpc.FeeRateBounds.maxSatPerKwu", "max"));

    private final Set<String> compared;
    private final Set<String> differences;

    /**
     * @param compared    Takes the full names of the compared fields
     * @param differences Takes the full names of the fields whose member has another value
     */
    MuSigStoredFieldValues(Set<String> compared, Set<String> differences) {
        this.compared = compared;
        this.differences = differences;
    }

    /**
     * A message of a proto of another module is compared as a whole, by the form which the current code writes for its
     * member, and queued trade messages by their number. So an exchange inside of those is not seen.
     */
    void compare(Message stored, Object holder) throws ReflectiveOperationException {
        for (Map.Entry<FieldDescriptor, Object> entry : stored.getAllFields().entrySet()) {
            FieldDescriptor field = entry.getKey();
            String name = field.getFullName();
            Object value = member(holder, MEMBER_PATHS.getOrDefault(name, field.getName()));
            compared.add(name);
            if (value != null && !field.isRepeated() && field.getJavaType() == FieldDescriptor.JavaType.MESSAGE
                    && MuSigPersistedForms.isMuSigMessage(field.getMessageType())) {
                compare((Message) entry.getValue(), value);
            } else if (value == null || !isSame(field, entry.getValue(), value)) {
                differences.add(name);
            }
        }
    }

    private static boolean isSame(FieldDescriptor field, Object stored, Object value) {
        if (field.isRepeated()) {
            return field.getJavaType() == FieldDescriptor.JavaType.MESSAGE
                    ? ((List<?>) stored).size() == ((Collection<?>) value).size()
                    : Set.copyOf((List<?>) stored).equals(Set.copyOf((Collection<?>) value));
        }
        return switch (field.getJavaType()) {
            case BYTE_STRING -> Arrays.equals(((ByteString) stored).toByteArray(), (byte[]) value);
            case ENUM -> ((EnumValueDescriptor) stored).getName().endsWith("_" + ((Enum<?>) value).name());
            case STRING -> stored.equals(value instanceof Enum<?> constant ? constant.name() : value);
            case INT, LONG -> ((Number) stored).longValue() == ((Number) value).longValue();
            case MESSAGE -> stored.equals(((Proto) value).toProto(false));
            default -> stored.equals(value);
        };
    }

    private static Object member(Object holder, String path) throws ReflectiveOperationException {
        Object value = holder;
        for (String name : path.isEmpty() ? new String[0] : path.split("\\.")) {
            Field field = declaredField(value.getClass(), name);
            field.setAccessible(true);
            value = unwrap(field.get(value));
            if (value == null) {
                return null;
            }
        }
        return value;
    }

    private static Field declaredField(Class<?> holder, String name) throws NoSuchFieldException {
        for (Class<?> type = holder; type != null; type = type.getSuperclass()) {
            Optional<Field> field = Arrays.stream(type.getDeclaredFields())
                    .filter(declared -> declared.getName().equals(name))
                    .findFirst();
            if (field.isPresent()) {
                return field.get();
            }
        }
        throw new NoSuchFieldException(holder.getName() + " has no member " + name + " for a stored field. If the "
                + "member was renamed, add its name to MEMBER_PATHS");
    }

    private static Object unwrap(Object value) {
        if (value instanceof Optional<?> optional) {
            return optional.orElse(null);
        }
        return value instanceof Observable<?> observable ? observable.get() : value;
    }
}
