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

import bisq.common.logging.LogSetup;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static bisq.wallet.musigd.GrpcFrameLoggingTest.HANDLERS;
import static bisq.wallet.musigd.GrpcFrameLoggingTest.isFrameLoggerEnabled;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The frame logger check of {@link GrpcFrameLoggingTest} through LogSetup's own entry points. LogSetup.setup returns
 * at once once LogSetup was set up in the JVM, and Gradle runs all test classes of a module in one JVM, so a setup by
 * an earlier test would turn the setup case red for no defect. The case checks that first and says so. Every case
 * which calls LogSetup is in this class, the setup case first, as a later case leaves LogSetup set up.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LogSetupFrameLoggingTest {
    // The levels which logback.xml and LogSetup pin
    private static final List<String> PINNED = List.of("io.grpc.netty", "io.netty");

    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private Level rootLevel;
    private List<Appender<ILoggingEvent>> rootAppenders;

    @BeforeEach
    void saveRoot() {
        rootLevel = root.getLevel();
        rootAppenders = appenders(root);
    }

    @AfterEach
    void restoreRoot() {
        root.setLevel(rootLevel);
        for (Appender<ILoggingEvent> appender : appenders(root)) {
            if (!rootAppenders.contains(appender)) {
                root.detachAppender(appender);
                appender.stop();
            }
        }
        // setupStderrAppenderOnly detaches the console appender of logback.xml
        rootAppenders.stream()
                .filter(appender -> !appenders(root).contains(appender))
                .forEach(root::addAppender);
        PINNED.forEach(name -> ((Logger) LoggerFactory.getLogger(name)).setLevel(Level.INFO));
    }

    @Test
    @Order(1)
    void setupKeepsTheFrameLoggerOffAtDebugLevel(@TempDir Path dataDir) throws Exception {
        if (isLogSetUp()) {
            fail("LogSetup was already set up in this test JVM, so LogSetup.setup would return without doing anything." +
                    " A test which calls LogSetup must run in this class, after this case.");
        }

        // Without the pins, the check sees the frame logger on; so it cannot pass because netty logs elsewhere
        unpin();
        root.setLevel(Level.DEBUG);
        for (String handler : HANDLERS) {
            assertTrue(isFrameLoggerEnabled(handler), "control: " + handler + " frame logger without the pins");
        }

        unpin();
        LogSetup.setup(dataDir.resolve("bisq").toString(), 1, "1MB", Level.DEBUG);
        for (String handler : HANDLERS) {
            assertFalse(isFrameLoggerEnabled(handler), handler + " frame logger after LogSetup.setup at DEBUG");
        }

        unpin();
        LogSetup.setLevel(Level.TRACE);
        for (String handler : HANDLERS) {
            assertFalse(isFrameLoggerEnabled(handler), handler + " frame logger after LogSetup.setLevel(TRACE)");
        }
    }

    @Test
    @Order(2)
    void setupStderrAppenderOnlyKeepsTheFrameLoggerOffAtDebugLevel() throws Exception {
        unpin();
        LogSetup.setupStderrAppenderOnly();
        // setupStderrAppenderOnly sets the root to INFO, so the root goes to debug afterwards, as a user or a test can
        root.setLevel(Level.DEBUG);
        for (String handler : HANDLERS) {
            assertFalse(isFrameLoggerEnabled(handler),
                    handler + " frame logger after LogSetup.setupStderrAppenderOnly and the root at DEBUG");
        }
    }

    private static void unpin() {
        PINNED.forEach(name -> ((Logger) LoggerFactory.getLogger(name)).setLevel(null));
    }

    private static List<Appender<ILoggingEvent>> appenders(Logger logger) {
        List<Appender<ILoggingEvent>> appenders = new ArrayList<>();
        logger.iteratorForAppenders().forEachRemaining(appenders::add);
        return appenders;
    }

    // LogSetup.setup returns early while this field is set
    private static boolean isLogSetUp() throws ReflectiveOperationException {
        Field field = LogSetup.class.getDeclaredField("logbackLogger");
        field.setAccessible(true);
        return field.get(null) != null;
    }
}
