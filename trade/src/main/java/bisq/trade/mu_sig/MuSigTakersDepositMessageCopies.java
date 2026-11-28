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

package bisq.trade.mu_sig;

import java.time.Duration;
import java.util.OptionalLong;

/**
 * The cadence of the taker's copies of its deposit message in one run of the app, for one trade
 * (deposit-confirmation.md rule 8c). Memory only: a restart starts a new run, which waits again for its first copy.
 * Used in the tasks of the trade only.
 */
final class MuSigTakersDepositMessageCopies {
    // Not derived: the maker's account data can still wait in the mailbox when the app starts, and the first snapshot
    // can come before the mailbox is read. In a run shorter than this the trade service sends no new copy, which also
    // bounds a restart loop; the network layer resends a stored copy at most twice
    static final Duration FIRST_COPY_DELAY = Duration.ofMinutes(10);
    // Not derived: the strand after the end of a restriction at the maker lasts at most this long, against a warning
    // lock and a mailbox lifetime of about 10 days
    static final Duration INTERVAL = Duration.ofHours(12);

    private final long firstQualifyingDate;
    private OptionalLong lastCopyDate = OptionalLong.empty();

    MuSigTakersDepositMessageCopies(long firstQualifyingDate) {
        this.firstQualifyingDate = firstQualifyingDate;
    }

    boolean isDue(long now) {
        return hasElapsed(firstQualifyingDate, now, FIRST_COPY_DELAY)
                && (lastCopyDate.isEmpty() || hasElapsed(lastCopyDate.getAsLong(), now, INTERVAL));
    }

    // A try uses its slot whatever its outcome, so that a fault which persists is tried once per interval
    void onCopyTried(long now) {
        lastCopyDate = OptionalLong.of(now);
    }

    // A clock which went back must not stop the copies, so a negative difference is due
    private static boolean hasElapsed(long since, long now, Duration duration) {
        long elapsed = now - since;
        return elapsed < 0 || elapsed >= duration.toMillis();
    }
}
