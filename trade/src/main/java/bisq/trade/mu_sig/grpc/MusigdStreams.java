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

import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.Iterator;
import java.util.function.Supplier;

public final class MusigdStreams {
    private MusigdStreams() {
    }

    /**
     * Starts a blocking server stream, returns its first message and cancels the stream. A blocking stream reports its
     * status only when it is read, so a caller that does not read it never sees the error (INV-0009-32). The call
     * deadline bounds the wait. A stream which ends without a message fails like a call without an error detail.
     *
     * @throws StatusRuntimeException if the call fails or the stream ends without a message
     */
    public static <T> T firstMessage(Supplier<Iterator<T>> call) {
        Context.CancellableContext context = Context.current().withCancellation();
        Context previous = context.attach();
        try {
            Iterator<T> messages = call.get();
            if (!messages.hasNext()) {
                throw Status.UNKNOWN.withDescription("The stream ended without a message").asRuntimeException();
            }
            return messages.next();
        } finally {
            context.detach(previous);
            context.cancel(null);
        }
    }
}
