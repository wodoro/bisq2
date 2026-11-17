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

package bisq.trade.mu_sig.messages.grpc;

import bisq.common.proto.UnresolvableProtobufException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RoleTest {
    // The daemon's Role enum in rpc.proto has no type prefix
    @Test
    void everyRoleSurvivesTheProtoRoundTripWithTheDaemonsNames() throws UnresolvableProtobufException {
        for (Role role : Role.values()) {
            bisq.trade.protobuf.Role proto = role.toProtoEnum();

            assertEquals(role.name(), proto.name());
            assertEquals(role, Role.fromProto(proto));
        }
    }

    // A fallback would let an unknown value become BUYER_AS_TAKER, a role with other keys and other funds to sign
    @Test
    void anUnknownRoleIsRejectedInsteadOfReadAsAnotherRole() {
        assertThrows(UnresolvableProtobufException.class, () -> Role.fromProto(bisq.trade.protobuf.Role.UNRECOGNIZED));
    }
}
