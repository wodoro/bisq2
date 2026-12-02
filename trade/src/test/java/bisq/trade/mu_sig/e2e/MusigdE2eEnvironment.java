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

package bisq.trade.mu_sig.e2e;

import bisq.wallet.musigd.MusigdCookie;
import bisq.wallet.musigd.MusigdCookieException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The regtest node and the two running musigd of an e2e run, as started by the toolchain script
 * {@code e2e-java-musigd.sh}. {@link #DIR_VARIABLE} names the run directory:
 * <ul>
 *     <li>{@code btc-cli}: bitcoin-cli of the regtest node, with a loaded wallet {@code miner}</li>
 *     <li>{@code <role>/data/musigd.cookie}: the cookie of the maker's and the taker's musigd</li>
 *     <li>{@code <role>/musigd.log}: their logs</li>
 * </ul>
 */
final class MusigdE2eEnvironment {
    static final String DIR_VARIABLE = "BISQ_MUSIGD_E2E_DIR";
    private static final Duration CLI_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(250);
    private static final Pattern FILTER_INDEX_HEIGHT = Pattern.compile("\"best_block_height\"\\s*:\\s*(\\d+)");

    private final Path dir;

    private MusigdE2eEnvironment(Path dir) {
        this.dir = dir;
    }

    static MusigdE2eEnvironment fromEnvironment() {
        String value = System.getenv(DIR_VARIABLE);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(DIR_VARIABLE + " is not set");
        }
        Path dir = Path.of(value);
        if (!Files.isExecutable(dir.resolve("btc-cli"))) {
            throw new IllegalStateException(dir + " has no btc-cli; start the daemons with e2e-java-musigd.sh");
        }
        return new MusigdE2eEnvironment(dir);
    }

    Path cookieFile(String role) {
        return dir.resolve(role).resolve("data").resolve("musigd.cookie");
    }

    Path logFile(String role) {
        return dir.resolve(role).resolve("musigd.log");
    }

    /**
     * Pauses the musigd of a role (SIGSTOP), as a node which is offline: it answers no call and sees no block until
     * {@link #resumeDaemon}. e2e-java-musigd.sh starts each daemon with --data-dir of its role, which finds it.
     *
     * @return the process id, for {@link #resumeDaemon}
     */
    long pauseDaemon(String role) {
        long pid = daemonPid(role);
        signal(pid, "STOP");
        return pid;
    }

    void resumeDaemon(long pid) {
        signal(pid, "CONT");
    }

    /**
     * Kills the musigd of a role (SIGKILL), as a crash of the process, and starts it again with the same arguments, so
     * on the same data and wallet directories. Returns once the new process wrote its cookie. The toolchain script stops
     * the new process at the end of the run.
     */
    void killAndRestartDaemon(String role) {
        long pid = daemonPid(role);
        try {
            List<String> command = List.of(readCommandLine(Path.of("/proc", String.valueOf(pid), "cmdline")).split("\0"));
            signal(pid, "KILL");
            // A killed process loses its command line before its lock of the data directory, and its
            // entry only after both
            await("the end of the killed musigd of the " + role, CLI_TIMEOUT,
                    () -> Files.notExists(Path.of("/proc", String.valueOf(pid))) ? Optional.of(pid) : Optional.empty());
            ProcessBuilder builder = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(
                            dir.resolve(role).resolve("musigd.stdout").toFile()));
            builder.environment().put("RUST_LOG", "info");
            Process started = builder.start();
            // A killed daemon leaves its cookie, so only the pid tells the new one. A daemon which exits at once, for
            // example on a held lock of its data directory, writes no cookie, so the wait fails at once with its code.
            // await retries on a RuntimeException, so the failure is an AssertionError
            await("the cookie of the new musigd of the " + role, CLI_TIMEOUT, () -> {
                if (!started.isAlive()) {
                    throw new AssertionError("The new musigd of the " + role + " exited with code "
                            + started.exitValue() + " before it wrote its cookie; see musigd.stdout");
                }
                try {
                    return Optional.of(MusigdCookie.read(cookieFile(role))).filter(c -> c.getPid() == started.pid());
                } catch (MusigdCookieException e) {
                    return Optional.empty();
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String readCommandLine(Path cmdline) throws IOException {
        return new String(Files.readAllBytes(cmdline), StandardCharsets.UTF_8);
    }

    private long daemonPid(String role) {
        List<Long> pids = findDaemonPids(role);
        if (pids.size() != 1) {
            throw new IllegalStateException("Expected one musigd of the " + role + " but found " + pids);
        }
        return pids.get(0);
    }

    private List<Long> findDaemonPids(String role) {
        String dataDir = dir.resolve(role).resolve("data").toString();
        try (Stream<Path> processes = Files.list(Path.of("/proc"))) {
            return processes
                    .filter(path -> path.getFileName().toString().chars().allMatch(Character::isDigit))
                    .filter(path -> isDaemonOf(path.resolve("cmdline"), dataDir))
                    .map(path -> Long.parseLong(path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isDaemonOf(Path cmdline, String dataDir) {
        try {
            List<String> args = List.of(readCommandLine(cmdline).split("\0"));
            int index = args.indexOf("--data-dir");
            return !args.isEmpty() && args.get(0).endsWith("musigd") && index >= 0 && index + 1 < args.size()
                    && args.get(index + 1).equals(dataDir);
        } catch (IOException e) {
            // A process which ended in between
            return false;
        }
    }

    private static void signal(long pid, String signal) {
        try {
            // The kill builtin of sh, as the image need not have a kill binary
            Process process = new ProcessBuilder("sh", "-c", "kill -" + signal + " " + pid)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(CLI_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS) || process.exitValue() != 0) {
                throw new IllegalStateException("kill -" + signal + " " + pid + " failed");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during kill -" + signal, e);
        }
    }

    void sendToAddress(String address, long sats) {
        bitcoinCli("-rpcwallet=miner", "sendtoaddress", address, BigDecimal.valueOf(sats, 8).toPlainString());
    }

    /**
     * Mines the blocks one at a time, each after the block filter index of bitcoind reached the tip. Bitcoin Core
     * leaves a getcfheaders request for a range above its filter index unanswered, and the filter node of a musigd,
     * with this node as its only peer, stops after one unanswered request. In a burst the index lags the tip long
     * enough for the request of a daemon to fall into that gap.
     */
    void mine(int blocks) {
        String address = bitcoinCli("-rpcwallet=miner", "getnewaddress");
        for (int i = 0; i < blocks; i++) {
            bitcoinCli("generatetoaddress", "1", address);
            awaitTheFilterIndexAtTheTip();
        }
    }

    private void awaitTheFilterIndexAtTheTip() {
        int tip = blockCount();
        await("the block filter index of bitcoind at height " + tip, CLI_TIMEOUT, () -> {
            Matcher height = FILTER_INDEX_HEIGHT.matcher(bitcoinCli("getindexinfo", "basic block filter index"));
            return height.find() && Integer.parseInt(height.group(1)) >= tip ? Optional.of(true) : Optional.empty();
        });
    }

    int blockCount() {
        return Integer.parseInt(bitcoinCli("getblockcount"));
    }

    boolean isInMempool(String txId) {
        Objects.requireNonNull(txId, "isInMempool needs a txid; the transaction is not known yet");
        return run(List.of("getmempoolentry", txId)).exitCode() == 0;
    }

    String rawTransaction(String txId) {
        return bitcoinCli("getrawtransaction", txId, "true");
    }

    String bitcoinCli(String... args) {
        CliResult result = run(List.of(args));
        if (result.exitCode() != 0) {
            throw new IllegalStateException("bitcoin-cli " + String.join(" ", args) + " failed with exit code "
                    + result.exitCode() + ": " + result.output());
        }
        return result.output();
    }

    /**
     * The last lines of a daemon's log, for the report of a failed stage.
     */
    String logTail(String role, int lines) {
        try {
            List<String> all = Files.readAllLines(logFile(role), StandardCharsets.UTF_8);
            return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        } catch (IOException e) {
            return "(no log: " + e.getMessage() + ")";
        }
    }

    List<String> logLines(String role) {
        try {
            return Files.readAllLines(logFile(role), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static <T> T await(String what, Duration timeout, Supplier<Optional<T>> check) {
        long deadline = System.nanoTime() + timeout.toNanos();
        RuntimeException lastError = null;
        while (true) {
            try {
                Optional<T> result = check.get();
                if (result.isPresent()) {
                    return result.get();
                }
            } catch (RuntimeException e) {
                lastError = e;
            }
            if (System.nanoTime() - deadline >= 0) {
                AssertionError error = new AssertionError("Timed out after " + timeout.toSeconds() + " s waiting for "
                        + what);
                if (lastError != null) {
                    error.initCause(lastError);
                }
                throw error;
            }
            try {
                Thread.sleep(POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for " + what, e);
            }
        }
    }

    private record CliResult(int exitCode, String output) {
    }

    private CliResult run(List<String> args) {
        List<String> command = new ArrayList<>();
        command.add(dir.resolve("btc-cli").toString());
        command.addAll(args);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            // Read while the process runs, so that an output above the pipe buffer cannot block it
            CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> readAll(process));
            if (!process.waitFor(CLI_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("bitcoin-cli " + String.join(" ", args) + " timed out");
            }
            return new CliResult(process.exitValue(), output.get(CLI_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).trim());
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("The output of bitcoin-cli " + String.join(" ", args) + " was not read", e);
        } catch (IOException e) {
            throw new IllegalStateException("bitcoin-cli could not run", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during bitcoin-cli", e);
        }
    }

    private static String readAll(Process process) {
        try {
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
