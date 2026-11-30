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

package bisq.wallet;

import bisq.wallet.musigd.MusigdCookie;
import bisq.wallet.musigd.MusigdCookieException;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * A musigd which the wallet e2e test owns, started with the arguments of the toolchain's maker and taker
 * daemons: regtest, the local node as wallet peer and broadcaster, and a wallet poll of 1 s. A daemon without a
 * wallet peer, which musigd allows on regtest only, has no chain data source, so its wallet never syncs. Its data
 * directory is the musigd data directory of an app data directory, so that the cookie path of the public WalletService
 * constructor finds it. Both logs are appended to, so the leak scan of the harness sees every process of a run.
 */
@Slf4j
final class WalletE2eDaemon implements AutoCloseable {
    private static final Duration COOKIE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(10);

    private final Path binary;
    private final Path appDataDir;
    private final Path walletDir;
    private final Path logFile;
    private final Path stdoutFile;
    private final Path bitcoinRpcCookie;
    private final boolean withWalletPeer;
    private Optional<Process> process = Optional.empty();

    WalletE2eDaemon(Path binary, Path appDataDir, Path walletDir, Path logFile, Path stdoutFile,
                    Path bitcoinRpcCookie) {
        this(binary, appDataDir, walletDir, logFile, stdoutFile, bitcoinRpcCookie, true);
    }

    WalletE2eDaemon(Path binary, Path appDataDir, Path walletDir, Path logFile, Path stdoutFile,
                    Path bitcoinRpcCookie, boolean withWalletPeer) {
        this.binary = binary;
        this.appDataDir = appDataDir;
        this.walletDir = walletDir;
        this.logFile = logFile;
        this.stdoutFile = stdoutFile;
        this.bitcoinRpcCookie = bitcoinRpcCookie;
        this.withWalletPeer = withWalletPeer;
    }

    Path cookieFile() {
        return MusigdCookie.defaultFile(appDataDir);
    }

    // Returns once the cookie of the new process is there: a cookie of an earlier run can still be in the directory,
    // so only the pid tells them apart (as MusigdLauncher.awaitCookie does)
    void start() throws IOException, InterruptedException {
        if (process.isPresent()) {
            throw new IllegalStateException("The test musigd runs already");
        }
        // The node of the toolchain's inner e2e-java-musigd.sh listens on the regtest default ports: P2P 18444 and
        // RPC 18443
        List<String> command = new ArrayList<>(List.of(binary.toString(),
                "--data-dir", MusigdCookie.defaultDataDir(appDataDir).toString(),
                "--port", "0",
                "--wallet-dir", walletDir.toString(),
                "--wallet-network", "regtest"));
        if (withWalletPeer) {
            command.addAll(List.of("--wallet-peer", "127.0.0.1:18444"));
        }
        command.addAll(List.of("--bitcoin-rpc-url", "http://127.0.0.1:18443",
                "--bitcoin-rpc-credentials-file", bitcoinRpcCookie.toString(),
                "--wallet-poll-secs", "1",
                "--log-file", logFile.toString()));
        Process started = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(stdoutFile.toFile()))
                .start();
        process = Optional.of(started);
        awaitCookie(started);
        log.info("TC02 wallet test musigd started, pid {}", started.pid());
    }

    void stop() throws InterruptedException {
        if (process.isEmpty()) {
            return;
        }
        Process running = process.get();
        process = Optional.empty();
        running.destroy();
        if (!running.waitFor(STOP_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
            log.warn("TC02 wallet test musigd pid {} did not stop on TERM, killing it", running.pid());
            running.destroyForcibly();
            running.waitFor(STOP_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        log.info("TC02 wallet test musigd pid {} stopped, exit {}", running.pid(), running.exitValue());
    }

    void restart() throws IOException, InterruptedException {
        stop();
        start();
    }

    @Override
    public void close() throws InterruptedException {
        stop();
    }

    private void awaitCookie(Process started) throws InterruptedException {
        long deadline = System.nanoTime() + COOKIE_TIMEOUT.toNanos();
        while (true) {
            if (!started.isAlive()) {
                throw new IllegalStateException("The test musigd exited with " + started.exitValue()
                        + " before it wrote its cookie");
            }
            try {
                if (MusigdCookie.read(cookieFile()).getPid() == started.pid()) {
                    return;
                }
            } catch (MusigdCookieException e) {
                switch (e.getReason()) {
                    case MISSING, MALFORMED, UNREADABLE -> {
                    }
                    default -> throw new IllegalStateException("The cookie of the test musigd is refused: "
                            + e.getReason(), e);
                }
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new IllegalStateException("The test musigd wrote no cookie within "
                        + COOKIE_TIMEOUT.toSeconds() + " s");
            }
            Thread.sleep(100);
        }
    }
}
