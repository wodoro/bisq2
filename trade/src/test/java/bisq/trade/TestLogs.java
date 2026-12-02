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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

public final class TestLogs {
    private TestLogs() {
    }

    // A copy under the lock of the appender, as other threads can log at any time, also right after a detach
    public static List<ILoggingEvent> loggedEvents(ListAppender<ILoggingEvent> appender) {
        synchronized (appender) {
            return List.copyOf(appender.list);
        }
    }

    /**
     * What the action logged, and what it threw, so that a test says whether its action may throw.
     */
    public record Logged(List<ILoggingEvent> events, Optional<RuntimeException> thrown) {
    }

    public static Logged logged(Runnable action) {
        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
        Optional<RuntimeException> thrown = Optional.empty();
        try {
            action.run();
        } catch (RuntimeException e) {
            thrown = Optional.of(e);
        } finally {
            rootLogger.detachAppender(appender);
        }
        return new Logged(loggedEvents(appender), thrown);
    }
}
