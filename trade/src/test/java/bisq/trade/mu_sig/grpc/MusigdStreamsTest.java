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
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MusigdStreamsTest {
    @Test
    void theFirstMessageIsReturnedAndTheStreamIsCancelled() {
        AtomicReference<Context> callContext = new AtomicReference<>();

        String first = MusigdStreams.firstMessage(() -> {
            callContext.set(Context.current());
            return List.of("first", "second").iterator();
        });

        assertThat(first).isEqualTo("first");
        assertThat(callContext.get().isCancelled()).isTrue();
        assertThat(Context.current()).isNotSameAs(callContext.get());
    }

    @Test
    void theErrorOfTheStreamReachesTheCaller() {
        AtomicReference<Context> callContext = new AtomicReference<>();
        Iterator<String> failing = new Iterator<>() {
            @Override
            public boolean hasNext() {
                throw Status.UNAVAILABLE.asRuntimeException();
            }

            @Override
            public String next() {
                throw new AssertionError("not reached");
            }
        };

        assertThatThrownBy(() -> MusigdStreams.firstMessage(() -> {
            callContext.set(Context.current());
            return failing;
        })).isInstanceOfSatisfying(StatusRuntimeException.class,
                e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(callContext.get().isCancelled()).isTrue();
    }

    @Test
    void aStreamWithoutMessageFailsAsAnUnknownStatus() {
        assertThatThrownBy(() -> MusigdStreams.firstMessage(Collections::emptyIterator))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNKNOWN));
    }
}
