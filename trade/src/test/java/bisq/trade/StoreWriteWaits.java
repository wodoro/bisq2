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

package bisq.trade;

import bisq.persistence.WriteWithoutDropPersistenceClient;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

public final class StoreWriteWaits {
    private static final long TIMEOUT_SECONDS = 10;

    private StoreWriteWaits() {
    }

    /**
     * A write which follows another within the interval of the client starts later than a check of the writes. So a
     * test of a step which asks for no write waits until the client is idle before the step, and checks after it that
     * no write of the client runs or waits.
     */
    public static void awaitNoWritePending(WriteWithoutDropPersistenceClient<?> client) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (client.isWritePending() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(client.isWritePending()).isFalse();
    }
}
