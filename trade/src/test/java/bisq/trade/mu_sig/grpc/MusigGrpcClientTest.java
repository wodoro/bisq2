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

package bisq.trade.mu_sig.grpc;

import bisq.trade.protobuf.MusigGrpc;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.MethodDescriptor;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MusigGrpcClientTest {
    // INV-0009-17: every unary call and every stream read for its first message has a deadline; the two streams
    // which deliver until they are cancelled have none
    @Test
    void everyTradeCallHasADeadlineExceptTheLongLivedStreams() {
        Map<String, CallOptions> optionsByMethod = new HashMap<>();
        Channel recording = new Channel() {
            @Override
            @SuppressWarnings("unchecked")
            public <Q, R> ClientCall<Q, R> newCall(MethodDescriptor<Q, R> method, CallOptions callOptions) {
                optionsByMethod.put(method.getFullMethodName(), callOptions);
                return mock(ClientCall.class);
            }

            @Override
            public String authority() {
                return "test";
            }
        };
        Channel channel = MusigGrpcClient.withCallDeadlines(recording);

        MusigGrpc.getServiceDescriptor().getMethods()
                .forEach(method -> channel.newCall(method, CallOptions.DEFAULT));

        assertThat(optionsByMethod).hasSize(MusigGrpc.getServiceDescriptor().getMethods().size());
        optionsByMethod.forEach((method, options) -> {
            if (MusigGrpcClient.LONG_LIVED_STREAMS.contains(method)) {
                assertThat(options.getDeadline()).as(method).isNull();
            } else {
                assertThat(options.getDeadline()).as(method).isNotNull();
                assertThat(options.getDeadline().timeRemaining(TimeUnit.SECONDS)).as(method).isBetween(50L, 60L);
            }
        });
        assertThat(MusigGrpcClient.LONG_LIVED_STREAMS).containsExactlyInAnyOrder(
                MusigGrpc.getSubscribeTradeChainStatusMethod().getFullMethodName(),
                MusigGrpc.getSubscribeTxConfirmationStatusMethod().getFullMethodName());
    }
}
