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

import bisq.account.accounts.fiat.BankAccountType;
import bisq.account.protocol_type.TradeProtocolType;
import bisq.common.proto.ProtoEnum;
import bisq.offer.Direction;
import bisq.offer.options.FeeOption;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.trade.MuSigDisputeState;
import bisq.trade.TradeLifecycleState;
import bisq.trade.TradeRole;
import bisq.trade.exceptions.TradeProtocolFailure;
import com.google.protobuf.Descriptors.EnumDescriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads the stored values of the protobuf enums with the Java enums which are mapped to them. The store holds the number
 * of a value, but the code maps the value to the Java constant of the same name, so a renamed constant or a renamed Java
 * enum reads a stored value as another constant, the fallback.
 */
final class MuSigStoredProtobufEnums {
    private static final List<Class<? extends ProtoEnum>> JAVA_ENUMS = List.of(
            BankAccountType.class, TradeProtocolType.class, bisq.contract.Role.class, Direction.class,
            FeeOption.FeeType.class, ArbitrationPayoutDistributionType.class, ArbitrationResultReason.class,
            MediationPayoutDistributionType.class, MediationResultReason.class, MuSigDisputeState.class,
            TradeLifecycleState.class, TradeProtocolFailure.class, TradeRole.class);

    private MuSigStoredProtobufEnums() {
    }

    // The Java enums by the full name of the protobuf enum which they are written as
    static Map<String, Class<? extends ProtoEnum>> javaEnumsByProtobufEnum() throws ReflectiveOperationException {
        Map<String, Class<? extends ProtoEnum>> javaEnums = new TreeMap<>();
        for (Class<? extends ProtoEnum> javaEnum : JAVA_ENUMS) {
            javaEnums.put(descriptor(protobufEnum(javaEnum)).getFullName(), javaEnum);
        }
        return javaEnums;
    }

    /**
     * By the name of each value except the unspecified one, which no Java constant is written as: the name of the value
     * whose constant the Java enum reads for it. The prefix of the names comes from the protobuf enum, so it does not
     * change with the Java enum.
     */
    static Map<String, String> readNames(Class<? extends ProtoEnum> javaEnum) throws ReflectiveOperationException {
        Class<?> protobufEnum = protobufEnum(javaEnum);
        EnumDescriptor descriptor = descriptor(protobufEnum);
        String prefix = descriptor.getName().toUpperCase(Locale.ROOT) + "_";
        Map<String, String> names = new TreeMap<>();
        for (EnumValueDescriptor value : descriptor.getValues()) {
            if (value.getName().equals(prefix + "UNSPECIFIED")) {
                continue;
            }
            Object stored = protobufEnum.getMethod("valueOf", EnumValueDescriptor.class).invoke(null, value);
            Enum<?> constant = (Enum<?>) javaEnum.getMethod("fromProto", protobufEnum).invoke(null, stored);
            names.put(value.getName(), prefix + constant.name());
        }
        return names;
    }

    private static Class<?> protobufEnum(Class<? extends ProtoEnum> javaEnum) throws ReflectiveOperationException {
        return javaEnum.getMethod("toProtoEnum").getReturnType();
    }

    private static EnumDescriptor descriptor(Class<?> protobufEnum) throws ReflectiveOperationException {
        return (EnumDescriptor) protobufEnum.getMethod("getDescriptor").invoke(null);
    }
}
