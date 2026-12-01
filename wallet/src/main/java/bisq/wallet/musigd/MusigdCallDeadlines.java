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

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.MethodDescriptor;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Gives every call on a musigd channel a deadline, so that no caller waits without bound for the daemon (bisq-musig
 * ADR-0009 D3 "Deadlines", INV-0009-17). A call keeps a deadline which its caller set. A long-lived stream, named by
 * its full method name, gets none: it delivers until its owner cancels it, and its owner bounds the wait for the first
 * message. A server stream which is read only for its first message, such as {@code PublishDepositTx}, gets the
 * deadline, which then bounds the wait for that message.
 */
public final class MusigdCallDeadlines implements ClientInterceptor {
    // As for the wallet calls (WalletGrpcClient)
    public static final Duration DEFAULT_CALL_DEADLINE = Duration.ofSeconds(60);

    private final Duration deadline;
    private final Set<String> longLivedStreams;

    public MusigdCallDeadlines(Duration deadline, Set<String> longLivedStreams) {
        checkArgument(!deadline.isNegative() && !deadline.isZero(), "The deadline must be positive");
        this.deadline = deadline;
        this.longLivedStreams = Set.copyOf(longLivedStreams);
    }

    @Override
    public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions callOptions, Channel next) {
        boolean needsDeadline = callOptions.getDeadline() == null
                && !longLivedStreams.contains(method.getFullMethodName());
        CallOptions options = needsDeadline
                ? callOptions.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                : callOptions;
        return next.newCall(method, options);
    }
}
