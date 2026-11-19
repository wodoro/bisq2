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

package bisq.offer;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.concurrent.TimeUnit;

// A copy of the LockWaits of the trade tests, and MuSigOpenTradeChannelServiceTest and WalletServiceGrpcTest have the
// same wait inline: the modules share no test sources, and a shared test fixture is a build change. A fix to one
// copy belongs in the others.
public final class LockWaits {
    private static final long TIMEOUT_SECONDS = 10;

    private LockWaits() {
    }

    /**
     * Returns when the waiter waits for a monitor or lock which the owner holds. Thread.State.BLOCKED alone is not
     * enough: the waiter can block for a moment on another monitor, for example of a logger, before it reaches the
     * lock under test.
     */
    public static void awaitWaitingForLockOf(Thread waiter, Thread owner) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (!waiter.isAlive()) {
                throw new AssertionError(waiter.getName() + " finished without waiting for " + owner.getName());
            }
            ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(waiter.threadId());
            if (info != null && info.getLockOwnerId() == owner.threadId()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError(waiter.getName() + " did not wait for a lock of " + owner.getName());
    }
}
