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

import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Starts musigd in managed mode (bisq-musig ADR-0009 D8) and waits for the cookie of the started process. The command
 * line holds no secret: musigd reads the token it creates from its own cookie, and the Bitcoin Core RPC credentials
 * from a file ({@code --bitcoin-rpc-credentials-file}). The environment is reduced to a few variables, so that neither
 * a {@code RUST_LOG} of the user nor any other secret of the bisq2 process reaches musigd.
 */
@Slf4j
public final class MusigdLauncher {
    /**
     * Starts the process; tests replace it.
     */
    public interface ProcessStarter {
        Process start(List<String> command, Map<String, String> environment) throws IOException;
    }

    /**
     * What bisq2 starts musigd with. The paths must be absolute, so that no value can be read as an option. The musigd
     * data directory is derived from the app data directory, so the daemon writes its cookie where the clients read
     * it ({@link MusigdCookie#defaultFile}).
     */
    public record Config(Path binary,
                         Path appDataDir,
                         Optional<Path> walletDir,
                         Optional<String> walletNetwork,
                         List<String> walletPeers,
                         Optional<String> bitcoinRpcUrl,
                         Optional<Path> bitcoinRpcCredentialsFile,
                         Optional<Path> logFile) {
        public Config {
            walletPeers = List.copyOf(walletPeers);
        }

        public Path dataDir() {
            return MusigdCookie.defaultDataDir(appDataDir);
        }
    }

    public record Launched(Process process, MusigdCookie cookie) {
    }

    // Variables musigd may need from the parent (executable search, home and temp directories, Windows system root)
    static final Set<String> INHERITED_ENVIRONMENT = Set.of("PATH", "HOME", "USERPROFILE", "SYSTEMROOT", "TMPDIR",
            "TEMP", "TMP");
    private static final Duration DEFAULT_COOKIE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(100);
    private static final String REGTEST = "regtest";
    private static final Pattern NETWORK = Pattern.compile("[a-z0-9]{1,16}");
    private static final Pattern PEER = Pattern.compile("[A-Za-z0-9.\\-]{1,253}:[0-9]{1,5}|\\[[0-9A-Fa-f:]{2,39}]:[0-9]{1,5}");

    private final ProcessStarter processStarter;
    private final Duration cookieTimeout;
    private final Duration pollInterval;

    public MusigdLauncher() {
        this(MusigdLauncher::startProcess, DEFAULT_COOKIE_TIMEOUT, DEFAULT_POLL_INTERVAL);
    }

    @VisibleForTesting
    MusigdLauncher(ProcessStarter processStarter, Duration cookieTimeout, Duration pollInterval) {
        this.processStarter = processStarter;
        this.cookieTimeout = cookieTimeout;
        this.pollInterval = pollInterval;
    }

    /**
     * Starts musigd and returns once it wrote the cookie of this process. On a failure the process is stopped.
     *
     * @throws MusigdLaunchException with a reason which {@link MusigdLaunchException#toUserMessage()} explains
     */
    public Launched launch(Config config) throws MusigdLaunchException, InterruptedException {
        List<String> command = command(config, ownerPid());
        try {
            Path parent = config.dataDir().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.NOT_STARTED, Optional.empty(),
                    "Cannot create the parent of the musigd data directory", e);
        }
        Process process;
        try {
            process = processStarter.start(command, environment(System.getenv()));
        } catch (IOException e) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.NOT_STARTED, Optional.empty(),
                    "Cannot start musigd", e);
        }
        try {
            return new Launched(process, awaitCookie(process, config.dataDir().resolve(MusigdCookie.FILE_NAME)));
        } catch (MusigdLaunchException | InterruptedException | RuntimeException e) {
            process.destroy();
            throw e;
        }
    }

    /**
     * The command line of managed mode: the daemon binds a free loopback port itself ({@code --port 0}) and exits once
     * bisq2 has ended ({@code --owner-pid}, not supported on Windows yet).
     *
     * @throws MusigdLaunchException INVALID_CONFIG for a relative path, a malformed value, or a URL with credentials
     *                               NO_WALLET_PEER for a wallet directory without a wallet peer off regtest
     */
    @VisibleForTesting
    static List<String> command(Config config, Optional<Long> ownerPid) throws MusigdLaunchException {
        List<String> command = new ArrayList<>();
        command.add(absolute(config.binary(), "binary"));
        command.add("--data-dir");
        command.add(absolute(config.dataDir(), "data directory"));
        command.add("--port");
        command.add("0");
        ownerPid.ifPresent(pid -> {
            command.add("--owner-pid");
            command.add(String.valueOf(pid));
        });
        if (config.walletDir().isPresent()) {
            command.add("--wallet-dir");
            command.add(absolute(config.walletDir().get(), "wallet directory"));
        }
        if (config.walletNetwork().isPresent()) {
            command.add("--wallet-network");
            command.add(checked(config.walletNetwork().get(), NETWORK, "wallet network"));
        }
        checkWalletSource(config);
        for (String peer : config.walletPeers()) {
            command.add("--wallet-peer");
            command.add(checked(peer, PEER, "wallet peer"));
        }
        if (config.bitcoinRpcUrl().isPresent()) {
            command.add("--bitcoin-rpc-url");
            command.add(checkedRpcUrl(config.bitcoinRpcUrl().get()));
        }
        if (config.bitcoinRpcCredentialsFile().isPresent()) {
            command.add("--bitcoin-rpc-credentials-file");
            command.add(absolute(config.bitcoinRpcCredentialsFile().get(), "credentials file"));
        }
        if (config.logFile().isPresent()) {
            command.add("--log-file");
            command.add(absolute(config.logFile().get(), "log file"));
        }
        return command;
    }

    @VisibleForTesting
    static Map<String, String> environment(Map<String, String> parent) {
        Map<String, String> environment = new TreeMap<>();
        parent.forEach((name, value) -> {
            if (INHERITED_ENVIRONMENT.contains(name.toUpperCase(Locale.ROOT))) {
                environment.put(name, value);
            }
        });
        return environment;
    }

    // A cookie of an earlier run can still be there until the new process holds the lock, so only the pid tells them
    // apart. A cookie that is not owner-only stops the launch: bisq2 would never use it.
    private MusigdCookie awaitCookie(Process process, Path cookieFile) throws MusigdLaunchException,
            InterruptedException {
        long deadline = System.nanoTime() + cookieTimeout.toNanos();
        while (true) {
            if (!process.isAlive()) {
                throw MusigdLaunchException.ofExitCode(process.exitValue());
            }
            try {
                MusigdCookie cookie = MusigdCookie.read(cookieFile);
                if (cookie.getPid() == process.pid()) {
                    return cookie;
                }
            } catch (MusigdCookieException e) {
                switch (e.getReason()) {
                    case MISSING, MALFORMED, UNREADABLE -> {
                    }
                    default -> throw new MusigdLaunchException(MusigdLaunchException.Reason.COOKIE_REJECTED,
                            Optional.empty(), "The musigd cookie is refused: " + e.getReason(), e);
                }
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new MusigdLaunchException(MusigdLaunchException.Reason.NO_COOKIE,
                        "musigd wrote no cookie within " + cookieTimeout.toSeconds() + " s");
            }
            Thread.sleep(pollInterval.toMillis());
        }
    }

    private static Optional<Long> ownerPid() {
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        return windows ? Optional.empty() : Optional.of(ProcessHandle.current().pid());
    }

    @VisibleForTesting
    static Process startProcess(List<String> command, Map<String, String> environment) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().clear();
        builder.environment().putAll(environment);
        boolean hasLogFile = command.contains("--log-file");
        builder.redirectOutput(hasLogFile ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.INHERIT);
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process process = builder.start();
        process.getOutputStream().close();
        return process;
    }

    // musigd refuses a wallet without a wallet peer on any network but regtest (exit 78), as no peer means no sync: the
    // wallet shows no funds, and a restored or reloaded wallet hands out no address and makes no payment. Without
    // --wallet-network musigd runs on regtest.
    private static void checkWalletSource(Config config) throws MusigdLaunchException {
        String network = config.walletNetwork().orElse(REGTEST);
        if (config.walletDir().isPresent() && config.walletPeers().isEmpty() && !REGTEST.equals(network)) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.NO_WALLET_PEER,
                    "A musigd wallet on " + network + " needs a --wallet-peer");
        }
    }

    private static String absolute(Path path, String name) throws MusigdLaunchException {
        if (!path.isAbsolute()) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.INVALID_CONFIG,
                    "The musigd " + name + " must be an absolute path");
        }
        return path.normalize().toString();
    }

    private static String checked(String value, Pattern pattern, String name) throws MusigdLaunchException {
        if (!pattern.matcher(value).matches()) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.INVALID_CONFIG,
                    "The musigd " + name + " is malformed");
        }
        return value;
    }

    // musigd refuses credentials in the URL; bisq2 refuses them before they reach a command line
    private static String checkedRpcUrl(String url) throws MusigdLaunchException {
        try {
            URI uri = new URI(url);
            if (uri.getRawUserInfo() != null || uri.getHost() == null
                    || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
                throw new MusigdLaunchException(MusigdLaunchException.Reason.INVALID_CONFIG,
                        "The Bitcoin Core RPC URL must be an http(s) URL without credentials");
            }
            return url;
        } catch (URISyntaxException e) {
            throw new MusigdLaunchException(MusigdLaunchException.Reason.INVALID_CONFIG, Optional.empty(),
                    "The Bitcoin Core RPC URL is malformed", null);
        }
    }
}
