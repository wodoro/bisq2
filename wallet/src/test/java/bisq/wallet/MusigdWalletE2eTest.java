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

import bisq.common.mu_sig.MusigdReason;
import bisq.persistence.PersistenceService;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The wallet of bisq2's {@link WalletService} against a real musigd on regtest: setup, seed words, the BIP86
 * address of the words, a send, two sends whose answer to the app is lost, restart, a change of the password, a lost
 * wallet directory, restore and the receive address while the restored wallet recovers, a restore on a daemon without
 * a wallet peer, the event stream and the cookie path of the public constructor, and the refusals of a wrong password
 * (open, send, password change), of a weak new password and of seed words with a bad checksum.
 * It runs only inside the toolchain script {@code e2e-java-musigd.sh}, which starts the node and sets
 * {@value #DIR_VARIABLE}; the script runs Gradle with {@code --rerun} and fails a run in which this class was
 * skipped. The test starts its own musigd in {@code wallet/} of the run directory; the maker and taker daemons of the
 * script are not used. Each stage is a test of its own, in order; a stage after a failed one is skipped. The setup
 * stage asserts the owner-only modes of the wallet files, so the class needs a musigd with {@code restrict_to_owner}
 * (bisq-musig wallet/src/persisted.rs); it was observed on an earlier musigd build of this branch, not
 * necessarily on the current pin.
 * <p>
 * The wallet passwords and the seed words are secrets of the run: no assertion message, log line or exception text
 * of this class carries them, nor the seed and the master key derived from the words. The script scans the Gradle
 * output, the result XML and HTML report and the daemon logs for all of them, raw and in hex and base64, from the
 * needles file of {@value #NEEDLES_VARIABLE}.
 * <p>
 * Each daemon process lives briefly, because musigd leaks one compact block filter connection per wallet sync, and
 * after about 114 of them the node refuses the daemon. So the daemon restarts before the event stream stage.
 */
@Slf4j
@EnabledIfEnvironmentVariable(named = MusigdWalletE2eTest.DIR_VARIABLE, matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
// Per stage, above the bounded waits of the longest stage, so that a slow stage fails with the message of its own
// wait: stage 5 waits up to 810 s (the shutdown, connect and refresh of 90 s, six calls of 60 s and four waits of
// 90 s); stage 7 waits up to 680 s (six calls of 60 s, a call of 30 s, the shutdown, restart and connect of 140 s and
// two waits of 90 s); stage 4 waits up to 510 s (30 s, four waits of 90 s, a refused send of 60 s and the send of
// 60 s), plus nine btc-cli calls of up to 70 s each, which a normal run answers at once. The script's E2E_TIMEOUT (900 s) bounds the
// whole run; either bound fails the run, neither can pass it.
@Timeout(value = 15, unit = TimeUnit.MINUTES)
class MusigdWalletE2eTest {
    static final String DIR_VARIABLE = "BISQ_MUSIGD_E2E_DIR";
    static final String NEEDLES_VARIABLE = "BISQ_E2E_NEEDLES";
    private static final Duration WAIT = Duration.ofSeconds(90);
    private static final Duration STREAM_WAIT = Duration.ofSeconds(15);
    private static final long FUNDING = 100_000_000;
    private static final long SEND_AMOUNT = 10_000_000;
    private static final String WALLET_DB = "bmp_bdk_wallet.db3";
    private static final byte[] SQLITE_HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    // BIP86 test vector: the first receive address of "abandon ... about" (coin type 0) and its output key
    private static final String CONTROL_ADDRESS = "bcrt1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqvg32hk";
    private static final String CONTROL_OUTPUT_KEY = "a60869f0dbcf1dc659c9cecbaf8050135ea9e8cdc487053f1dc6880949dc684c";

    private Path walletRunDir;
    private Path walletDir;
    private Path movedWalletDir;
    private Path appDataDir;
    private Path btcCli;
    private Path needlesFile;
    private WalletE2eDaemon daemon;
    private WalletGrpcClient client;
    private WalletService walletService;
    // The password in force; passwords holds it and every earlier one of the run, for the scans
    private String password;
    private final List<String> passwords = new ArrayList<>();
    private List<String> seedWords = List.of();
    private String firstReceiveAddress;
    private long balanceAfterSend;
    private boolean previousStagePassed = true;

    @BeforeAll
    void prepare() throws IOException {
        // Fails closed: at debug level the gRPC frame logger writes the password and the words of the run to the log
        assertFalse(LoggerFactory.getLogger("io.grpc.netty.shaded.io.grpc.netty.NettyClientHandler").isDebugEnabled(),
                "the gRPC frame logger logs at debug level");
        Path e2eDir = Path.of(requiredVariable(DIR_VARIABLE));
        walletRunDir = e2eDir.resolve("wallet");
        walletDir = walletRunDir.resolve("wallet-dir");
        movedWalletDir = walletRunDir.resolve("wallet-dir.moved");
        appDataDir = e2eDir.resolve("wallet-app");
        btcCli = Path.of(requiredVariable("BISQ_BTC_CLI"));
        needlesFile = Path.of(requiredVariable(NEEDLES_VARIABLE));
        Files.createDirectories(appDataDir,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        daemon = new WalletE2eDaemon(Path.of(requiredVariable("BISQ_MUSIGD_BIN")), appDataDir, walletDir,
                walletRunDir.resolve("musigd.log"), walletRunDir.resolve("musigd.stdout"),
                Path.of(requiredVariable("BISQ_BTC_RPC_COOKIE")));
        password = randomPassword();
        passwords.add(password);
    }

    @AfterAll
    void stop() throws Exception {
        try {
            shutDownWalletService();
        } finally {
            if (daemon != null) {
                daemon.close();
            }
        }
    }

    // --- Stages ---

    @Test
    @Order(1)
    void controlCaseDerivesTheBip86VectorAddress() throws Exception {
        stage("control: BIP86 vector address", () -> {
            String address = derivedReceiveAddress(Bip39Bip86DerivationTest.ABANDON_ABOUT, 0);
            assertEquals(CONTROL_ADDRESS, address);
            assertEquals(CONTROL_OUTPUT_KEY, jsonString(btcCli("validateaddress", address), "witness_program"));
        });
    }

    @Test
    @Order(2)
    void aFreshInstallHasNoWallet() throws Exception {
        stage("fresh install", () -> {
            daemon.start();
            replaceWalletService(Duration.ofSeconds(30));
            walletService.refreshState().get(30, TimeUnit.SECONDS);

            assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
            IsWalletReadyResponse report = client.isWalletReady().get(30, TimeUnit.SECONDS);
            assertTrue(report.hasExists() && !report.getExists(), "the daemon reports no wallet");
            assertFalse(Files.exists(walletDir.resolve(WALLET_DB)), "no wallet database before the setup");
        });
    }

    @Test
    @Order(3)
    void setupCreatesAWalletWith24SeedWords() throws Exception {
        stage("setup and seed words", () -> {
            walletService.openOrCreateWallet(password).get(60, TimeUnit.SECONDS);
            assertEquals(WalletService.State.OPEN, walletService.getState().get());
            await("persisted wallet record", Duration.ofSeconds(10),
                    () -> Optional.of(true).filter(any -> isWalletRecordStored()));
            assertTrue(isPlainSqlite(plainSqliteControlFile()), "control: a file with the SQLite header");
            assertFalse(isPlainSqlite(walletDir.resolve(WALLET_DB)),
                    "the wallet database does not start with the SQLite header");

            seedWords = List.copyOf(walletService.getSeedWords(password).get(30, TimeUnit.SECONDS));
            writeNeedles();
            assertEquals(24, seedWords.size(), "number of seed words");

            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.getSeedWords(password + "x")));

            walletService.markSeedBackupVerified();
            assertTrue(walletService.getSeedBackupVerified().get());
            assertOwnerOnlyModes();
        });
    }

    @Test
    @Order(4)
    void theFirstAddressIsTheBip86AddressOfTheWordsAndASendSpendsFromIt() throws Exception {
        stage("BIP86 address and send", () -> {
            firstReceiveAddress = walletService.getUnusedAddress().get(30, TimeUnit.SECONDS).getAddress();
            assertEquals(derivedReceiveAddress(seedWords, 1), firstReceiveAddress,
                    "first receive address against BIP86 index 0 of m/86h/1h/0h/0");

            String minerAddress = btcCli("getnewaddress").trim();
            btcCli("sendtoaddress", firstReceiveAddress, "1.0");
            btcCli("generatetoaddress", "1", minerAddress);
            awaitConfirmedBalance(FUNDING);

            String recipient = btcCli("getnewaddress").trim();
            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.sendToAddress(Optional.of(password + "x"), recipient, SEND_AMOUNT)));
            assertEquals("[]", btcCli("getrawmempool").replaceAll("\\s", ""), "mempool after a refused send");
            awaitConfirmedBalance(FUNDING);

            String txId = walletService.sendToAddress(Optional.of(password), recipient, SEND_AMOUNT)
                    .get(60, TimeUnit.SECONDS);
            long fee = new BigDecimal(jsonNumber(btcCli("getmempoolentry", txId), "base"))
                    .movePointRight(8).longValueExact();
            log.info("TC02 send {} with fee {} sat", txId, fee);
            btcCli("generatetoaddress", "1", minerAddress);
            balanceAfterSend = FUNDING - SEND_AMOUNT - fee;
            awaitConfirmedBalance(balanceAfterSend);

            Transaction sent = await("confirmed send in the transaction list", WAIT, () -> {
                walletService.requestTransactions().join();
                return findTransaction(txId).filter(tx -> tx.getNumConfirmations() >= 1);
            });
            assertFalse(sent.isIncoming(), "the send is outgoing");
            TransactionOutput toRecipient = sent.getOutputs().stream()
                    .filter(output -> recipient.equals(output.getAddress()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no output pays the recipient"));
            assertEquals(SEND_AMOUNT, toRecipient.getValue());
            assertFalse(toRecipient.isMine(), "the recipient output is not a wallet output");
            assertTrue(sent.getOutputs().stream().anyMatch(output -> output.isMine()
                    && output.getValue() == balanceAfterSend), "the change output is a wallet output");
        });
    }

    // wallet-state.md, Broadcast failure of a send rule 8, against the daemon's own list and rebroadcast: the daemon
    // makes each payment, and only the answer to the app is lost
    @Test
    @Order(5)
    void aSendWhoseAnswerIsLostIsFoundInTheWalletAndPaidOnce() throws Exception {
        stage("send without an answer", () -> {
            String minerAddress = btcCli("getnewaddress").trim();
            assertEquals("[]", btcCli("getrawmempool").replaceAll("\\s", ""), "mempool before the sends");
            AtomicReference<LostAnswerWalletService> created = new AtomicReference<>();
            replaceWalletService(persistenceService -> {
                created.set(new LostAnswerWalletService(persistenceService, client));
                return created.get();
            });
            LostAnswerWalletService service = created.get();
            service.refreshState().get(30, TimeUnit.SECONDS);

            // In the mempool, not confirmed
            String recipient = btcCli("getnewaddress").trim();
            CompletableFuture<String> first = service.sendToAddress(Optional.of(password), recipient, SEND_AMOUNT);
            String firstTxId = service.awaitMadePayment();
            long fees = mempoolFee(firstTxId);
            assertEquals(Optional.of(WalletException.Reason.SEND_UNRESOLVED),
                    failureReason(service.sendToAddress(Optional.of(password), recipient, SEND_AMOUNT)),
                    "a second send while the first is in flight");
            service.loseAnswer();
            assertEquals(Optional.of(WalletException.Reason.DAEMON_UNAVAILABLE), failureReason(first));
            assertChecked(service, UnknownOutcomeSend.Phase.SENT, firstTxId);
            assertPaidOnce(recipient);

            // Confirmed before the check
            recipient = btcCli("getnewaddress").trim();
            CompletableFuture<String> second = service.sendToAddress(Optional.of(password), recipient, SEND_AMOUNT);
            String secondTxId = service.awaitMadePayment();
            fees += mempoolFee(secondTxId);
            btcCli("generatetoaddress", "1", minerAddress);
            await("the second payment as confirmed", WAIT, () -> {
                service.requestTransactions().join();
                return service.getTransactions().stream()
                        .filter(tx -> tx.getTxId().equals(secondTxId) && tx.getNumConfirmations() >= 1)
                        .findFirst();
            });
            service.loseAnswer();
            assertEquals(Optional.of(WalletException.Reason.DAEMON_UNAVAILABLE), failureReason(second));
            assertChecked(service, UnknownOutcomeSend.Phase.CONFIRMED, secondTxId);
            assertPaidOnce(recipient);

            assertEquals(Optional.of(MusigdReason.TX_NOT_FOUND),
                    failure(service.rebroadcastTransaction("f".repeat(64))).flatMap(WalletException::getDaemonReason),
                    "the reason of a transaction which the wallet does not hold");

            balanceAfterSend -= 2 * SEND_AMOUNT + fees;
            awaitConfirmedBalance(balanceAfterSend);
        });
    }

    private void assertChecked(WalletService service, UnknownOutcomeSend.Phase expected, String txId) {
        UnknownOutcomeSend checked = await("an answer of the check", WAIT,
                () -> Optional.ofNullable(service.getUnknownOutcomeSend().get()).filter(send -> send.phase().isAnswered()));
        assertEquals(expected, checked.phase());
        assertEquals(List.of(txId), checked.candidateTxIds(), "the candidate is the payment of the daemon");
        service.dismissUnknownOutcomeSend(checked.id());
    }

    private void assertPaidOnce(String recipient) throws Exception {
        assertEquals(0, BigDecimal.valueOf(SEND_AMOUNT, 8)
                        .compareTo(new BigDecimal(btcCli("getreceivedbyaddress", recipient, "0").trim())),
                "the recipient is paid once");
    }

    private long mempoolFee(String txId) throws Exception {
        return new BigDecimal(jsonNumber(btcCli("getmempoolentry", txId), "base")).movePointRight(8).longValueExact();
    }

    // The daemon makes the payment; the app loses its answer when the test says so
    private static class LostAnswerWalletService extends WalletService {
        private volatile CompletableFuture<String> madePayment = new CompletableFuture<>();
        private volatile CompletableFuture<Void> answerLost = new CompletableFuture<>();

        private LostAnswerWalletService(PersistenceService persistenceService, WalletGrpcClient client) {
            super(new Config(true, false), persistenceService, client, Duration.ofSeconds(30));
        }

        @Override
        protected CompletableFuture<String> submitSend(SendToAddressRequest request) {
            CompletableFuture<Void> lost = answerLost;
            CompletableFuture<String> made = madePayment;
            return super.submitSend(request)
                    .whenComplete((txId, failure) -> {
                        if (failure == null) {
                            made.complete(txId);
                        } else {
                            made.completeExceptionally(failure);
                        }
                    })
                    .thenCombine(lost, (txId, nothing) -> {
                        throw new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "the answer was lost",
                                Optional.empty(), null);
                    });
        }

        private String awaitMadePayment() throws Exception {
            return madePayment.get(60, TimeUnit.SECONDS);
        }

        private void loseAnswer() {
            CompletableFuture<Void> lost = answerLost;
            madePayment = new CompletableFuture<>();
            answerLost = new CompletableFuture<>();
            lost.complete(null);
        }
    }

    @Test
    @Order(6)
    void aRestartedDaemonGivesALockedWalletWhichOpensWithItsBalance() throws Exception {
        stage("restart", () -> {
            shutDownWalletService();
            daemon.restart();
            replaceWalletService(Duration.ofSeconds(30));
            awaitState(WalletService.State.LOCKED);

            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.openOrCreateWallet(password + "x")));
            assertEquals(WalletService.State.LOCKED, walletService.getState().get(), "state after a wrong password");

            walletService.openOrCreateWallet(password).get(60, TimeUnit.SECONDS);
            assertEquals(WalletService.State.OPEN, walletService.getState().get());
            awaitConfirmedBalance(balanceAfterSend);
        });
    }

    // password-protection.md, Change of the wallet password: the daemon checks the current password and the rules of
    // the new one before it changes anything, and after a change only the new password opens the wallet, also in a new
    // daemon process
    @Test
    @Order(7)
    void aPasswordChangeLeavesOnlyTheNewPasswordInForceAlsoAfterARestart() throws Exception {
        stage("password change", () -> {
            String oldPassword = password;
            String newPassword = randomPassword();
            // Before the daemon sees it, so that the scan covers every run which sent it
            passwords.add(newPassword);
            writeNeedles();

            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.changePassword(oldPassword + "x", newPassword)));
            // No uppercase letter, no digit and no special character (musigd's Password::PATTERN)
            assertEquals(Optional.of(WalletException.Reason.INVALID_REQUEST),
                    failureReason(walletService.changePassword(oldPassword, "weakpassword")));
            // Neither refusal changed the password: the change with the old password succeeds
            walletService.changePassword(oldPassword, newPassword).get(60, TimeUnit.SECONDS);
            password = newPassword;
            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.getSeedWords(oldPassword)), "the old password after the change");
            // assertEquals would print both word lists on a failure
            assertTrue(seedWords.equals(walletService.getSeedWords(newPassword).get(30, TimeUnit.SECONDS)),
                    "the seed words with the new password");

            shutDownWalletService();
            daemon.restart();
            replaceWalletService(Duration.ofSeconds(30));
            awaitState(WalletService.State.LOCKED);

            assertEquals(Optional.of(WalletException.Reason.WRONG_PASSWORD),
                    failureReason(walletService.openOrCreateWallet(oldPassword)), "the old password after a restart");
            assertEquals(WalletService.State.LOCKED, walletService.getState().get(), "state after the old password");
            walletService.openOrCreateWallet(newPassword).get(60, TimeUnit.SECONDS);
            assertEquals(WalletService.State.OPEN, walletService.getState().get());
            awaitConfirmedBalance(balanceAfterSend);
        });
    }

    @Test
    @Order(8)
    void aMovedWalletDirectoryGivesMissingAndNoNewWallet() throws Exception {
        stage("moved wallet directory", () -> {
            shutDownWalletService();
            daemon.stop();
            Files.move(walletDir, movedWalletDir);
            daemon.start();
            replaceWalletService(Duration.ofSeconds(30));
            awaitState(WalletService.State.MISSING);

            assertEquals(Optional.of(WalletException.Reason.WALLET_MISSING),
                    failureReason(walletService.openOrCreateWallet(password)));
            assertFalse(Files.exists(walletDir.resolve(WALLET_DB)), "the refused open created no wallet database");

            // 24 times "abandon" has the form of seed words, but its checksum word would be "art"
            assertEquals(Optional.of(WalletException.Reason.INVALID_REQUEST),
                    failureReason(walletService.restoreWallet(Collections.nCopies(24, "abandon"), password)));
            assertFalse(Files.exists(walletDir.resolve(WALLET_DB)), "the refused restore created no wallet database");
            awaitState(WalletService.State.MISSING);
        });
    }

    @Test
    @Order(9)
    void aRestoreFromTheSeedWordsBringsBackTheAddressAndTheBalance() throws Exception {
        stage("restore", () -> {
            walletService.restoreWallet(seedWords, password).get(120, TimeUnit.SECONDS);
            assertEquals(WalletService.State.OPEN, walletService.getState().get());
            // Asked before the scan of the restore is applied: until then musigd refuses an address as recovering, as
            // the restored wallet would give index 0 again, which stage 4 funded. The app asks again after each such
            // refusal; any other failure ends the request
            AtomicInteger recoveringRefusals = new AtomicInteger();
            CompletableFuture<ReceiveAddressEntry> unusedAddress =
                    walletService.getUnusedAddressWhileRecovering(recoveringRefusals::incrementAndGet);
            String address;
            try {
                address = unusedAddress.get(WAIT.toSeconds(), TimeUnit.SECONDS).getAddress();
            } finally {
                unusedAddress.cancel(false);
            }
            // Not asserted: a scan which is applied before the first request legitimately gives zero refusals. The retry
            // itself is pinned by WalletServiceUnusedAddressTest; this stage proves the wiring against musigd
            log.info("TC02 the restored wallet gave an unused address after {} refusals while it recovered",
                    recoveringRefusals.get());
            assertNotEquals(firstReceiveAddress, address, "the restored wallet gave the address which stage 4 used");
            await("restored wallet synced", WAIT, () -> Optional.of(client.isWalletReady().join())
                    .filter(IsWalletReadyResponse::getReady));

            await("first receive address in the restored wallet", WAIT,
                    () -> Optional.of(walletService.requestWalletAddresses().join())
                            .filter(addresses -> addresses.contains(firstReceiveAddress)));
            awaitConfirmedBalance(balanceAfterSend);

            assertEquals(Optional.of(WalletException.Reason.WALLET_ALREADY_EXISTS),
                    failureReason(walletService.restoreWallet(seedWords, password)));
        });
    }

    // A daemon without a wallet peer, which musigd allows on regtest only, has no chain data source, so a restored
    // wallet never recovers: musigd refuses an address for good, and the app does not ask again
    @Test
    @Order(10)
    void aRestoredWalletWithoutAWalletPeerRefusesAnAddressForGood() throws Exception {
        stage("restore without a wallet peer", () -> {
            shutDownWalletService();
            daemon.stop();
            Path peerlessAppDataDir = appDataDir.resolveSibling("wallet-app-peerless");
            Files.createDirectories(peerlessAppDataDir,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            // The logs of the daemon with a wallet peer, which the log scans read
            WalletE2eDaemon peerless = new WalletE2eDaemon(Path.of(requiredVariable("BISQ_MUSIGD_BIN")),
                    peerlessAppDataDir, walletRunDir.resolve("wallet-dir.peerless"),
                    walletRunDir.resolve("musigd.log"), walletRunDir.resolve("musigd.stdout"),
                    Path.of(requiredVariable("BISQ_BTC_RPC_COOKIE")), false);
            try {
                peerless.start();
                PersistenceService persistenceService = new PersistenceService(peerlessAppDataDir);
                client = new WalletGrpcClient(peerless.cookieFile());
                walletService = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                        Duration.ofSeconds(30));
                persistenceService.readAllPersisted().join();
                assertTrue(walletService.initialize().get(30, TimeUnit.SECONDS), "the client connects");
                walletService.restoreWallet(seedWords, password).get(120, TimeUnit.SECONDS);

                AtomicInteger recoveringRefusals = new AtomicInteger();
                WalletException refusal = failure(
                        walletService.getUnusedAddressWhileRecovering(recoveringRefusals::incrementAndGet))
                        .orElseThrow(() -> new AssertionError("a wallet which never synced gave an address"));
                assertEquals(Optional.of(MusigdReason.ILLEGAL_STATE), refusal.getDaemonReason());
                assertEquals(Optional.of(UnusedAddressRefusal.NO_CHAIN_SOURCE), UnusedAddressRefusal.find(refusal));
                assertEquals(0, recoveringRefusals.get(), "refusals read as recovering");
            } finally {
                try {
                    shutDownWalletService();
                } finally {
                    peerless.close();
                }
            }
        });
    }

    @Test
    @Order(11)
    void theEventStreamDeliversAConfirmedTransactionWithoutAPoll() throws Exception {
        stage("event stream", () -> {
            shutDownWalletService();
            daemon.restart();
            // The poll interval is far beyond the wait below, so only the stream can deliver the transaction
            replaceWalletService(Duration.ofMinutes(10));
            walletService.openOrCreateWallet(password).get(60, TimeUnit.SECONDS);
            String address = walletService.getUnusedAddress().get(30, TimeUnit.SECONDS).getAddress();
            String minerAddress = btcCli("getnewaddress").trim();
            walletService.startPolling();
            await("baseline transactions", WAIT, () -> Optional.of(walletService.getTransactions())
                    .filter(transactions -> !transactions.isEmpty()));

            // In this window the test reads only the observable of the service
            String txId = btcCli("sendtoaddress", address, "0.5").trim();
            btcCli("generatetoaddress", "1", minerAddress);
            await("streamed confirmed transaction", STREAM_WAIT,
                    () -> findTransaction(txId).filter(tx -> tx.getNumConfirmations() >= 1));
        });
    }

    @Test
    @Order(12)
    void thePublicConstructorFindsTheDaemonThroughTheCookie() throws Exception {
        stage("public constructor", () -> {
            shutDownWalletService();
            PersistenceService persistenceService = new PersistenceService(appDataDir);
            WalletService viaCookie = new WalletService(new WalletService.Config(true, false), persistenceService);
            persistenceService.readAllPersisted().join();
            try {
                assertTrue(viaCookie.initialize().get(30, TimeUnit.SECONDS), "the client connects");
                viaCookie.refreshState().get(30, TimeUnit.SECONDS);
                WalletService.State state = viaCookie.getState().get();
                assertTrue(state == WalletService.State.LOCKED || state == WalletService.State.OPEN,
                        "state " + state);
            } finally {
                viaCookie.shutdown().get(30, TimeUnit.SECONDS);
            }
        });
    }

    @Test
    @Order(13)
    void theDaemonLogsHoldNoPasswordAndNoSeedWords() throws Exception {
        stage("daemon log scan", () -> {
            daemon.stop();
            for (Path log : List.of(walletRunDir.resolve("musigd.log"), walletRunDir.resolve("musigd.stdout"))) {
                assertTrue(Files.exists(log), log.getFileName() + " exists");
                String text = Files.readString(log, StandardCharsets.UTF_8);
                for (int i = 0; i < passwords.size(); i++) {
                    assertFalse(text.contains(passwords.get(i)), log.getFileName() + " holds wallet password " + i);
                }
                assertFalse(text.contains(String.join(" ", seedWords)), log.getFileName() + " holds the seed phrase");
                assertFalse(holdsThreeSeedWordsInARow(text), log.getFileName() + " holds 3 seed words in a row");
            }
        });
    }

    // --- Stage control ---

    private void stage(String name, ThrowingRunnable body) throws Exception {
        assumeTrue(previousStagePassed, "an earlier stage failed");
        previousStagePassed = false;
        log.info("TC02 stage '{}' starts", name);
        body.run();
        log.info("TC02 stage '{}' passed", name);
        previousStagePassed = true;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    // --- Wallet service ---

    // Every service gets a shut-down predecessor and a fresh persistence service which read the stores, as at an app
    // start
    private void replaceWalletService(Duration refreshInterval) throws Exception {
        replaceWalletService(persistenceService -> new WalletService(new WalletService.Config(true, false),
                persistenceService, client, refreshInterval));
    }

    private void replaceWalletService(Function<PersistenceService, WalletService> factory) throws Exception {
        shutDownWalletService();
        PersistenceService persistenceService = new PersistenceService(appDataDir);
        client = new WalletGrpcClient(daemon.cookieFile());
        walletService = factory.apply(persistenceService);
        persistenceService.readAllPersisted().join();
        assertTrue(walletService.initialize().get(30, TimeUnit.SECONDS), "the client connects");
    }

    private void shutDownWalletService() throws Exception {
        if (walletService != null) {
            WalletService previous = walletService;
            walletService = null;
            client = null;
            previous.shutdown().get(30, TimeUnit.SECONDS);
        }
    }

    // SQLCipher encrypts the whole file, its first page included, so an encrypted database lacks the SQLite header
    private static boolean isPlainSqlite(Path database) throws IOException {
        try (InputStream in = Files.newInputStream(database)) {
            byte[] start = in.readNBytes(SQLITE_HEADER.length);
            assertEquals(SQLITE_HEADER.length, start.length, "bytes at the start of the wallet database");
            return Arrays.equals(SQLITE_HEADER, start);
        }
    }

    // Outside the wallet directory, which holds only the daemon's files
    private Path plainSqliteControlFile() throws IOException {
        Path control = walletRunDir.resolve("plain-sqlite-control.db3");
        byte[] content = Arrays.copyOf(SQLITE_HEADER, 4096);
        Files.write(control, content);
        return control;
    }

    private boolean isWalletRecordStored() {
        return new WalletStoreService(new PersistenceService(appDataDir)).readPersisted()
                .map(WalletStore::isWalletExists)
                .orElse(false);
    }

    private void awaitState(WalletService.State expected) {
        await("state " + expected, WAIT, () -> {
            walletService.refreshState().join();
            return Optional.of(walletService.getState().get()).filter(expected::equals);
        });
    }

    private void awaitConfirmedBalance(long expected) {
        await("confirmed balance " + expected, WAIT, () -> {
            walletService.requestBalance().join();
            return Optional.ofNullable(walletService.getBalanceBreakdown().get())
                    .filter(breakdown -> breakdown.getConfirmed() == expected);
        });
    }

    private Optional<Transaction> findTransaction(String txId) {
        return walletService.getTransactions().stream()
                .filter(tx -> tx.getTxId().equals(txId))
                .findFirst();
    }

    private static Optional<WalletException.Reason> failureReason(CompletableFuture<?> future)
            throws InterruptedException {
        return failure(future).map(WalletException::getReason);
    }

    private static Optional<WalletException> failure(CompletableFuture<?> future) throws InterruptedException {
        try {
            future.get(60, TimeUnit.SECONDS);
            return Optional.empty();
        } catch (ExecutionException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof WalletException walletException) {
                    return Optional.of(walletException);
                }
            }
            throw new AssertionError("The call failed without a WalletException: " + e.getCause().getClass(), e);
        } catch (TimeoutException e) {
            throw new AssertionError("The call did not complete within 60 s", e);
        }
    }

    // Polls every 250 ms; an exception of an attempt counts as "not yet", and the last one is named at the timeout
    private static <T> T await(String description, Duration timeout, Supplier<Optional<T>> attempt) {
        long deadline = System.nanoTime() + timeout.toNanos();
        Throwable last = null;
        while (true) {
            try {
                Optional<T> result = attempt.get();
                if (result.isPresent()) {
                    return result.get();
                }
            } catch (RuntimeException e) {
                last = e;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("Timed out after " + timeout.toSeconds() + " s waiting for " + description
                        + (last == null ? "" : "; last failure: " + last), last);
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for " + description, e);
            }
        }
    }

    // --- Derivation and node ---

    // Index 0 of the BIP86 external chain of the words, expanded by the node from the master key. The master key
    // goes to btc-cli only on its stdin, which no command line and no message shows.
    private String derivedReceiveAddress(List<String> words, int coinType) throws Exception {
        String masterKey = Bip39Bip86Derivation.masterKey(Bip39Bip86Derivation.seed(words, ""),
                Bip39Bip86Derivation.TESTNET_PRIVATE);
        String descriptor = Bip39Bip86Derivation.externalDescriptor(masterKey, coinType);
        String checksum = jsonString(secretBtcCli("getdescriptorinfo", descriptor), "checksum");
        String addresses = secretBtcCli("deriveaddresses", descriptor + "#" + checksum, "[0,0]");
        Matcher matcher = Pattern.compile("\"(bcrt1[a-z0-9]+)\"").matcher(addresses);
        if (!matcher.find()) {
            throw new AssertionError("deriveaddresses returned no regtest address");
        }
        return matcher.group(1);
    }

    private String btcCli(String rpc, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(rpc));
        command.addAll(List.of(arguments));
        return runBtcCli(rpc, command, "", false);
    }

    // The arguments go to bitcoin-cli on stdin (-stdin, one per line), so no command line which other processes can
    // read carries them, and no message shows the arguments or the output: both can carry the master key
    private String secretBtcCli(String rpc, String... arguments) throws IOException, InterruptedException {
        return runBtcCli(rpc, List.of("-stdin", rpc), String.join("\n", arguments) + "\n", true);
    }

    private String runBtcCli(String rpc, List<String> arguments, String stdin, boolean secret)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(btcCli.toString());
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        // Read while the process runs, so that a full pipe cannot block it, and bound both by the deadline below
        CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> {
            try {
                return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        try (var input = process.getOutputStream()) {
            input.write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("btc-cli " + rpc + " did not finish within 60 s");
        }
        String text;
        try {
            text = output.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            // Neither the cause nor the message: the output can carry the master key
            throw new AssertionError("btc-cli " + rpc + " gave no readable output");
        }
        if (process.exitValue() != 0) {
            throw new AssertionError("btc-cli " + rpc + " failed with exit " + process.exitValue()
                    + (secret ? "" : ": " + String.join(" ", arguments) + ": " + text.trim()));
        }
        return text;
    }

    private static String jsonString(String json, String field) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        if (!matcher.find()) {
            throw new AssertionError("No string field " + field + " in the btc-cli answer");
        }
        return matcher.group(1);
    }

    private static String jsonNumber(String json, String field) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*([0-9.]+)").matcher(json);
        if (!matcher.find()) {
            throw new AssertionError("No number field " + field + " in the btc-cli answer");
        }
        return matcher.group(1);
    }

    // --- Secrets of the run ---

    // Line 1 the first password, then the words in phrase order, then "raw " lines with the BIP32 master key of the
    // words (testnet version bytes, as in the daemon's private descriptor), the BIP39 seed in hex and each later
    // password, which the scan matches as fixed strings (the format of the toolchain's e2e-leakscan.sh). The file is created owner-only, never with
    // wider permissions first. It is written as soon as the words are known: the scan
    // refuses a needles file with fewer than 12 words and then scans nothing, so writing the password alone earlier
    // would not get a run scanned which fails before the words exist (such a run fails all the same).
    private void writeNeedles() throws IOException {
        Files.deleteIfExists(needlesFile);
        Files.createFile(needlesFile,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        byte[] seed = Bip39Bip86Derivation.seed(seedWords, "");
        String masterKey = Bip39Bip86Derivation.masterKey(seed, Bip39Bip86Derivation.TESTNET_PRIVATE);
        StringBuilder needles = new StringBuilder(passwords.get(0) + "\n" + String.join(" ", seedWords) + "\n"
                + "raw " + masterKey + "\n" + "raw " + HexFormat.of().formatHex(seed) + "\n");
        passwords.stream().skip(1).forEach(laterPassword -> needles.append("raw ").append(laterPassword).append("\n"));
        Files.writeString(needlesFile, needles, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);
    }

    private boolean holdsThreeSeedWordsInARow(String text) {
        Set<String> windows = new HashSet<>();
        for (int i = 0; i + 2 < seedWords.size(); i++) {
            windows.add(seedWords.get(i) + " " + seedWords.get(i + 1) + " " + seedWords.get(i + 2));
        }
        List<String> tokens = Stream.of(text.toLowerCase(Locale.ROOT).split("[^a-z]+"))
                .filter(token -> !token.isEmpty())
                .toList();
        for (int i = 0; i + 2 < tokens.size(); i++) {
            if (windows.contains(tokens.get(i) + " " + tokens.get(i + 1) + " " + tokens.get(i + 2))) {
                return true;
            }
        }
        return false;
    }

    // The wallet directory holds the encrypted seed and keys and the salt of their key, so whoever reads it can guess
    // the password offline. musigd makes the directory 0700 and the database files 0600 (restrict_to_owner);
    // an older daemon, which left 0755 and 0644, fails here. The modes are logged for the run record as
    // well.
    private void assertOwnerOnlyModes() throws IOException {
        String dirMode = PosixFilePermissions.toString(Files.getPosixFilePermissions(walletDir));
        log.info("TC02 wallet dir mode {}", dirMode);
        List<String> wideFiles = new ArrayList<>();
        try (Stream<Path> files = Files.list(walletDir)) {
            for (Path file : files.sorted().toList()) {
                String mode;
                try {
                    mode = PosixFilePermissions.toString(Files.getPosixFilePermissions(file));
                } catch (NoSuchFileException vanished) {
                    // The SQLite rollback journal exists only during a write, and the daemon syncs every second
                    log.info("TC02 wallet file {} vanished before its mode was read", file.getFileName());
                    continue;
                }
                log.info("TC02 wallet file {} mode {}", file.getFileName(), mode);
                if (!mode.equals("rw-------")) {
                    wideFiles.add(file.getFileName() + " " + mode);
                }
            }
        }
        assertEquals("rwx------", dirMode, "mode of the wallet directory");
        assertEquals(List.of(), wideFiles, "files of the wallet directory which are not owner-only");
    }

    private static String randomPassword() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
        SecureRandom random = new SecureRandom();
        StringBuilder password = new StringBuilder("Pw9-");
        for (int i = 0; i < 20; i++) {
            password.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return password.toString();
    }

    private static String requiredVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not set; run this class through e2e-java-musigd.sh");
        }
        return value;
    }
}
