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


package bisq.trade.mu_sig.handler;

import bisq.common.fsm.EventHandler;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BI-22 (step-failures.md rules 22 to 25): the protocol runs a handler under the monitor of the trade unless it is a
 * {@link MuSigDaemonStep}, so a handler which calls musigd and implements neither that interface nor
 * {@link MuSigDaemonCallUnderMonitor} would hold the monitor across its calls again, silently. Reflection cannot see a
 * call, so the test reads the sources of the module.
 */
class MuSigDaemonStepCoverageTest {
    private static final Path SOURCES = Path.of("src/main/java");
    private static final Path MU_SIG_SOURCES = SOURCES.resolve("bisq/trade/mu_sig");
    // A call of the gRPC stubs, as the handlers use them
    private static final Pattern DAEMON_CALL = Pattern.compile(
            "\\b(blockingStub|asyncStub)\\s*\\.|getMusig(Blocking|Async)Stub\\s*\\(");
    // The base classes which hold the stubs for their subclasses
    private static final String BASE_CLASS_PACKAGE = "bisq.trade.mu_sig.handler";

    @Test
    void everyMuSigHandlerWhichCallsTheDaemonDeclaresWhereItsCallsRun() throws Exception {
        assertThat(MU_SIG_SOURCES).as("the test runs in the trade module directory").isDirectory();
        List<String> handlersWithDaemonCalls = new ArrayList<>();
        List<String> undeclared = new ArrayList<>();
        List<String> underMonitor = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MU_SIG_SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (!DAEMON_CALL.matcher(read(file)).find()) {
                    continue;
                }
                Class<?> type = Class.forName(className(file));
                if (!EventHandler.class.isAssignableFrom(type) || type.getPackageName().equals(BASE_CLASS_PACKAGE)) {
                    continue;
                }
                handlersWithDaemonCalls.add(type.getSimpleName());
                if (!MuSigDaemonStep.class.isAssignableFrom(type)
                        && !MuSigDaemonCallUnderMonitor.class.isAssignableFrom(type)) {
                    undeclared.add(type.getName());
                }
                if (MuSigDaemonCallUnderMonitor.class.isAssignableFrom(type)) {
                    underMonitor.add(type.getSimpleName());
                }
            }
        }

        // The scan found the handlers of today, so a changed pattern cannot make the test pass by finding nothing
        assertThat(handlersWithDaemonCalls).contains("SetupTradeMessage_A_Handler",
                "BaseSetupTradeMessage_C_Handler",
                "PublishDepositTxEventHandler",
                "MediationResultAcceptedEventHandler");
        assertThat(undeclared).as("handlers which call musigd without MuSigDaemonStep or MuSigDaemonCallUnderMonitor")
                .isEmpty();
        // The recorded BI-22 residual (TODO(WP-14)). A further handler under the monitor is a new residual, not a copy
        assertThat(underMonitor).as("handlers which call musigd under the monitor of the trade")
                .containsExactlyInAnyOrder("MediationResultAcceptedEventHandler", "CustomPayoutFinalizationEventHandler");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + file, e);
        }
    }

    private static String className(Path file) {
        String relative = SOURCES.relativize(file).toString();
        return relative.substring(0, relative.length() - ".java".length()).replace(file.getFileSystem().getSeparator(), ".");
    }
}
