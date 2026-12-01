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

import bisq.i18n.Res;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

// bisq-musig ADR-0009 D8: managed mode without secrets on the command line, the cookie of the started process, exit
// codes
class MusigdLauncherTest {
    private static final String INSTANCE_ID = "00112233445566778899aabbccddeeff";
    private static final String TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @TempDir
    Path dir;

    @BeforeAll
    static void setUpRes() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void theCommandLineHoldsPathsAndOptionsButNoSecret() throws MusigdLaunchException {
        Path credentials = dir.resolve("bitcoind-rpc.credentials");
        MusigdLauncher.Config config = new MusigdLauncher.Config(dir.resolve("bin/musigd"), dir,
                Optional.of(dir.resolve("wallet")), Optional.of("regtest"), List.of("127.0.0.1:18444"),
                Optional.of("http://127.0.0.1:18443"), Optional.of(credentials), Optional.of(dir.resolve("musigd.log")));

        assertThat(MusigdLauncher.command(config, Optional.of(4242L))).containsExactly(
                dir.resolve("bin/musigd").toString(),
                "--data-dir", MusigdCookie.defaultDataDir(dir).toString(),
                "--port", "0",
                "--owner-pid", "4242",
                "--wallet-dir", dir.resolve("wallet").toString(),
                "--wallet-network", "regtest",
                "--wallet-peer", "127.0.0.1:18444",
                "--bitcoin-rpc-url", "http://127.0.0.1:18443",
                "--bitcoin-rpc-credentials-file", credentials.toString(),
                "--log-file", dir.resolve("musigd.log").toString());
        // Windows has no owner watch yet
        assertThat(MusigdLauncher.command(minimalConfig(), Optional.empty())).doesNotContain("--owner-pid");
    }

    @Test
    void aValueWhichCouldBeReadAsAnOptionOrHoldsCredentialsIsRefused() {
        assertInvalid(new MusigdLauncher.Config(Path.of("musigd"), dir, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.empty()));
        assertInvalid(new MusigdLauncher.Config(dir.resolve("musigd"), Path.of("--port=1"), Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.empty()));
        assertInvalid(new MusigdLauncher.Config(dir.resolve("musigd"), dir, Optional.empty(),
                Optional.of("--dev"), List.of(), Optional.empty(), Optional.empty(), Optional.empty()));
        assertInvalid(new MusigdLauncher.Config(dir.resolve("musigd"), dir, Optional.empty(),
                Optional.empty(), List.of("--wallet-dir=/tmp"), Optional.empty(), Optional.empty(), Optional.empty()));
        assertThatThrownBy(() -> MusigdLauncher.command(new MusigdLauncher.Config(dir.resolve("musigd"),
                dir, Optional.empty(), Optional.empty(), List.of(),
                Optional.of("http://user:secret@127.0.0.1:18443"), Optional.empty(), Optional.empty()), Optional.empty()))
                .isInstanceOf(MusigdLaunchException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
    }

    // musigd exits 78 at its start for a wallet without a wallet peer on any network but regtest, as that wallet never
    // syncs; bisq2 refuses the same options before any start, with a reason of its own
    @Test
    void aWalletWithoutAWalletPeerOffRegtestIsRefusedBeforeTheStart() throws Exception {
        AtomicReference<List<String>> started = new AtomicReference<>();
        MusigdLauncher launcher = new MusigdLauncher((command, environment) -> {
            started.set(command);
            return new FakeProcess(4242);
        }, Duration.ofSeconds(5), Duration.ofMillis(10));
        for (String network : List.of("signet", "testnet", "testnet4", "bitcoin")) {
            MusigdLauncher.Config config = walletConfig(Optional.of(network), List.of());

            assertThatThrownBy(() -> launcher.launch(config))
                    .isInstanceOfSatisfying(MusigdLaunchException.class, e -> {
                        assertThat(e.getReason()).isEqualTo(MusigdLaunchException.Reason.NO_WALLET_PEER);
                        assertThat(e.getMessage()).contains("--wallet-peer").contains(network);
                        assertThat(e.toUserMessage()).doesNotContain("wallet.musigd");
                        assertThat(e.getReason().isRetryable()).isFalse();
                    });
            assertThat(started.get()).as("no start on %s", network).isNull();
        }

        assertThat(MusigdLauncher.command(walletConfig(Optional.of("signet"), List.of("127.0.0.1:38333")),
                Optional.empty())).contains("--wallet-peer", "127.0.0.1:38333");
        assertThat(MusigdLauncher.command(walletConfig(Optional.of("regtest"), List.of()), Optional.empty()))
                .contains("--wallet-network", "regtest").doesNotContain("--wallet-peer");
        // Without --wallet-network musigd runs on regtest
        assertThat(MusigdLauncher.command(walletConfig(Optional.empty(), List.of()), Optional.empty()))
                .contains("--wallet-dir").doesNotContain("--wallet-network");
        // A malformed network is a malformed option first, also for a wallet without a wallet peer
        assertInvalid(walletConfig(Optional.of("--dev"), List.of()));
        // Without a wallet there is nothing to sync
        assertThat(MusigdLauncher.command(new MusigdLauncher.Config(dir.resolve("musigd"), dir, Optional.empty(),
                Optional.of("signet"), List.of(), Optional.empty(), Optional.empty(), Optional.empty()),
                Optional.empty())).contains("--wallet-network", "signet");
    }

    // The daemon writes its cookie into --data-dir; the clients read MusigdCookie.defaultFile of the app data directory
    @Test
    void theDaemonWritesItsCookieWhereTheClientsReadIt() throws MusigdLaunchException {
        List<String> command = MusigdLauncher.command(minimalConfig(), Optional.empty());

        Path dataDir = Path.of(command.get(command.indexOf("--data-dir") + 1));
        assertThat(dataDir.resolve(MusigdCookie.FILE_NAME)).isEqualTo(MusigdCookie.defaultFile(dir));
    }

    @Test
    void onlyAFewVariablesOfTheEnvironmentReachTheDaemon() {
        Map<String, String> environment = MusigdLauncher.environment(Map.of("Path", "/usr/bin", "HOME", "/home/u",
                "RUST_LOG", "trace", "BITCOIN_RPC_PASSWORD", "secret", "JAVA_TOOL_OPTIONS", "-Dx"));

        assertThat(environment).containsOnly(Map.entry("Path", "/usr/bin"), Map.entry("HOME", "/home/u"));
    }

    @Test
    void theCookieOfTheStartedProcessEndsTheWait() throws Exception {
        writeCookie(4242);
        FakeProcess process = new FakeProcess(4242);

        MusigdLauncher.Launched launched = launcher(process, Duration.ofSeconds(5)).launch(minimalConfig());

        assertThat(launched.cookie().getPid()).isEqualTo(4242);
        assertThat(launched.process()).isSameAs(process);
        assertThat(process.destroyed).isFalse();
    }

    @Test
    void aCookieOfAnEarlierRunIsNotTaken() throws Exception {
        writeCookie(1111);
        FakeProcess process = new FakeProcess(4242);

        assertLaunchFails(launcher(process, Duration.ofMillis(200)), MusigdLaunchException.Reason.NO_COOKIE);
        assertThat(process.destroyed).isTrue();
    }

    @Test
    void aCookieOthersCanReadStopsTheLaunch() throws Exception {
        Path cookie = writeCookie(4242);
        Files.setPosixFilePermissions(cookie, PosixFilePermissions.fromString("rw-r--r--"));
        FakeProcess process = new FakeProcess(4242);

        assertLaunchFails(launcher(process, Duration.ofSeconds(5)), MusigdLaunchException.Reason.COOKIE_REJECTED);
        assertThat(process.destroyed).isTrue();
    }

    @Test
    void eachExitCodeHasItsReasonAndAMessageForTheUser() throws Exception {
        Map<Integer, MusigdLaunchException.Reason> expected = Map.of(
                0, MusigdLaunchException.Reason.EXITED_CLEANLY,
                1, MusigdLaunchException.Reason.FAILED,
                65, MusigdLaunchException.Reason.DATA_FORMAT_REFUSED,
                75, MusigdLaunchException.Reason.DATA_DIR_IN_USE,
                78, MusigdLaunchException.Reason.CONFIGURATION_ERROR,
                3, MusigdLaunchException.Reason.UNKNOWN_EXIT_CODE);
        for (Map.Entry<Integer, MusigdLaunchException.Reason> entry : expected.entrySet()) {
            FakeProcess process = new FakeProcess(4242);
            process.exit(entry.getKey());

            MusigdLaunchException e = assertLaunchFails(launcher(process, Duration.ofSeconds(5)), entry.getValue());

            assertThat(e.getExitCode()).contains(entry.getKey());
            assertThat(e.toUserMessage()).contains(String.valueOf(entry.getKey())).doesNotContain("wallet.musigd");
        }
        assertThat(MusigdLaunchException.Reason.FAILED.isRetryable()).isTrue();
        assertThat(MusigdLaunchException.Reason.DATA_DIR_IN_USE.isRetryable()).isFalse();
        assertThat(MusigdLaunchException.Reason.CONFIGURATION_ERROR.isRetryable()).isFalse();
        assertThat(MusigdLaunchException.Reason.DATA_FORMAT_REFUSED.isRetryable()).isFalse();
    }

    @Test
    void aBinaryWhichCannotRunIsReported() {
        MusigdLauncher launcher = new MusigdLauncher((command, environment) -> {
            throw new IOException("no such file");
        }, Duration.ofSeconds(1), Duration.ofMillis(10));

        MusigdLaunchException e = assertLaunchFails(launcher, MusigdLaunchException.Reason.NOT_STARTED);
        assertThat(e.toUserMessage()).isNotBlank().doesNotContain("wallet.musigd");
    }

    @Test
    void theStarterGetsTheCommandAndTheReducedEnvironment() throws Exception {
        writeCookie(4242);
        AtomicReference<List<String>> startedCommand = new AtomicReference<>();
        AtomicReference<Map<String, String>> startedEnvironment = new AtomicReference<>();
        MusigdLauncher launcher = new MusigdLauncher((command, environment) -> {
            startedCommand.set(command);
            startedEnvironment.set(environment);
            return new FakeProcess(4242);
        }, Duration.ofSeconds(5), Duration.ofMillis(10));

        launcher.launch(minimalConfig());

        assertThat(startedCommand.get()).contains("--port", "0");
        assertThat(startedEnvironment.get().keySet()).doesNotContain("RUST_LOG");
        assertThat(startedEnvironment.get().keySet())
                .allMatch(name -> MusigdLauncher.INHERITED_ENVIRONMENT.contains(name.toUpperCase(java.util.Locale.ROOT)));
    }

    // The production starter with a real process: the daemon gets only the reduced environment (environment().clear()
    // in startProcess), and a real exit code ends the cookie wait with its reason
    @Test
    void aRealProcessGetsTheReducedEnvironmentAndItsExitCodeIsMapped() throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix")
                && Files.isExecutable(Path.of("/bin/sh")), "POSIX shell");
        // A shell can set PWD, OLDPWD, SHLVL and _ itself (bash does, dash sets only PWD), so none of them shows
        // whether the launcher dropped a variable
        Set<String> shellSet = Set.of("PWD", "OLDPWD", "SHLVL", "_");
        Optional<String> dropped = System.getenv().keySet().stream()
                .filter(name -> !MusigdLauncher.INHERITED_ENVIRONMENT.contains(name.toUpperCase(Locale.ROOT)))
                .filter(name -> !shellSet.contains(name))
                .findFirst();
        assumeTrue(dropped.isPresent(), "a variable of this process which musigd must not get");
        Path environmentFile = dir.resolve("environment.txt");
        Path binary = dir.resolve("bin/musigd");
        Files.createDirectories(binary.getParent());
        Files.writeString(binary, "#!/bin/sh\nenv > '" + environmentFile + "'\nexit 78\n", StandardCharsets.US_ASCII);
        Files.setPosixFilePermissions(binary, PosixFilePermissions.fromString("rwx------"));
        MusigdLauncher launcher = new MusigdLauncher(MusigdLauncher::startProcess, Duration.ofSeconds(10),
                Duration.ofMillis(20));

        MusigdLaunchException exception = assertLaunchFails(launcher, MusigdLaunchException.Reason.CONFIGURATION_ERROR);

        assertThat(exception.getExitCode()).contains(78);
        List<String> names = Files.readAllLines(environmentFile, StandardCharsets.UTF_8).stream()
                .filter(line -> line.contains("="))
                .map(line -> line.substring(0, line.indexOf('=')))
                .toList();
        assertThat(names).doesNotContain(dropped.get());
        assertThat(names).allMatch(name -> MusigdLauncher.INHERITED_ENVIRONMENT.contains(name.toUpperCase(Locale.ROOT))
                || shellSet.contains(name));
    }

    private MusigdLauncher.Config minimalConfig() {
        return new MusigdLauncher.Config(dir.resolve("bin/musigd"), dir, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private MusigdLauncher.Config walletConfig(Optional<String> network, List<String> peers) {
        return new MusigdLauncher.Config(dir.resolve("musigd"), dir, Optional.of(dir.resolve("wallet")), network, peers,
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private void assertInvalid(MusigdLauncher.Config config) {
        assertThatThrownBy(() -> MusigdLauncher.command(config, Optional.empty()))
                .isInstanceOfSatisfying(MusigdLaunchException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdLaunchException.Reason.INVALID_CONFIG));
    }

    private MusigdLaunchException assertLaunchFails(MusigdLauncher launcher, MusigdLaunchException.Reason reason) {
        try {
            launcher.launch(minimalConfig());
        } catch (MusigdLaunchException e) {
            assertThat(e.getReason()).isEqualTo(reason);
            return e;
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("The launch did not fail");
    }

    private static MusigdLauncher launcher(FakeProcess process, Duration timeout) {
        return new MusigdLauncher((command, environment) -> process, timeout, Duration.ofMillis(10));
    }

    private Path writeCookie(long pid) throws IOException {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"), "POSIX permissions");
        Path dataDir = MusigdCookie.defaultDataDir(dir);
        Files.createDirectories(dataDir);
        Files.setPosixFilePermissions(dataDir, PosixFilePermissions.fromString("rwx------"));
        Path file = dataDir.resolve(MusigdCookie.FILE_NAME);
        Files.writeString(file, "version=1\npid=" + pid + "\nport=50123\ninstance-id=" + INSTANCE_ID + "\ntoken="
                + TOKEN + "\n", StandardCharsets.US_ASCII);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return file;
    }

    private static final class FakeProcess extends Process {
        private final long pid;
        private volatile Integer exitCode;
        private volatile boolean destroyed;

        private FakeProcess(long pid) {
            this.pid = pid;
        }

        private void exit(int code) {
            exitCode = code;
        }

        @Override
        public long pid() {
            return pid;
        }

        @Override
        public boolean isAlive() {
            return exitCode == null && !destroyed;
        }

        @Override
        public OutputStream getOutputStream() {
            return OutputStream.nullOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public int waitFor() {
            return exitValue();
        }

        @Override
        public int exitValue() {
            if (exitCode == null) {
                throw new IllegalThreadStateException("running");
            }
            return exitCode;
        }

        @Override
        public void destroy() {
            destroyed = true;
        }
    }
}
