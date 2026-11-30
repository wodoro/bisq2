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

import bisq.common.application.DevMode;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.monetary.Coin;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.persistence.PersistenceService;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import bisq.wallet.vo.BalanceBreakdown;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionInput;
import bisq.wallet.vo.TransactionOutput;
import bisq.wallet.vo.Utxo;
import bisq.wallet.protobuf.SendToAddressRequest;
import com.google.common.annotations.VisibleForTesting;

import javax.annotation.Nullable;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public class MockWalletService extends WalletService {
    // The wallet password of a mock which opened without a password, for example with devModeWalletSetup
    public static final String MOCK_DEFAULT_PASSWORD = "Mock-Pa55word!";
    static final String MOCK_SENT_TX_ID = "69111c8de670d7a12b8c4db85c67485889b30335cdd3fd7f18924104e88e9fc3";
    static final String MOCK_REFUSED_TX_ID = "4f1c2a9d8b7e6f5a4c3b2a1908f7e6d5c4b3a29180f7e6d5c4b3a2918f7e6d5c";
    // The descriptions of musigd's refusals of GetUnusedAddress at bisq-musig 361659d (wallet/src/error.rs Recovering,
    // rpc/src/bmp_wallet_service.rs NoChainSource). musigd describes a failure of unknown outcome by a fixed text, so
    // the store failure text is the mock's own. The app decides by the reason only, never by a description.
    static final String MOCK_RECOVERING_DESCRIPTION = "the wallet is still scanning the chain for the history of its "
            + "seed words; try again once the scan has finished";
    static final String MOCK_NO_CHAIN_SOURCE_DESCRIPTION = "this wallet has not synced since it was restored or "
            + "reloaded, and this daemon has no chain source to sync it from; start musigd with --wallet-peer";
    static final String MOCK_STORE_FAILURE_DESCRIPTION = "the wallet store could not be written";
    // The payment of a send of unknown outcome as the mock lists it (Config.mockSendUnknown), and a second one
    static final String MOCK_UNKNOWN_OUTCOME_TX_ID = "b8e1f04c7d2a93e65f1c0b4d8a7e2f6c3d9b05a1e4f7c2d8b6a3e0f9c5d1b7a2";
    static final String MOCK_SECOND_CANDIDATE_TX_ID = "1d7c3b9a5e2f8d4c0b6a1e7f3d9c5b2a8e4f0d6c1b7a3e9f5d2c8b4a0e6f1d3c";

    // The mock keeps its wallet in memory and never touches the persisted flag of the real service. A delayed first
    // answer (Config.mockFirstProbeDelay) reads it on another thread.
    private volatile boolean walletExists;
    // Until then the mock gives no answer, as a daemon which still starts (Config.mockFirstProbeDelay)
    private volatile long firstAnswerAtMillis;
    // The password of the last successful open or restore, which a password change checks and replaces
    private static final String LONG_DAEMON_TEXT = "a description of the daemon which is longer than any place where "
            + "Bisq shows it, " + "with one more detail of the wallet database, ".repeat(50);

    private String password = MOCK_DEFAULT_PASSWORD;
    // The password which opens the wallet besides `password`, after a change which closed it (MockPasswordChange.CLOSED)
    private Optional<String> otherOpeningPassword = Optional.empty();
    private volatile boolean walletClosed;
    // The time of a slow password change (Config.mockPasswordChange), long enough to capture the running change
    @VisibleForTesting
    long passwordChangeDelayMillis = 8000;
    // The request of the first send while Config.mockSendUnknown is set, without its passphrase; null before it
    @Nullable
    private volatile UnknownRequest unknownOutcomeRequest;

    // Started checks of that send
    private final AtomicInteger sendChecks = new AtomicInteger();

    private record UnknownRequest(String address, long amount) {
    }

    public MockWalletService(Config config, PersistenceService persistenceService) {
        super(config, persistenceService);
    }

    @VisibleForTesting
    MockWalletService(Config config, PersistenceService persistenceService, WalletEventStream.Timer sendCheckTimer) {
        super(config, persistenceService, sendCheckTimer);
    }

    @Override
    public CompletableFuture<Boolean> initialize() {
        walletExists = DevMode.isDevMode() && DevMode.isDevModeWalletSetup();
        seedBackupVerified.set(walletExists && !config.isMockSeedBackupUnverified());
        firstAnswerAtMillis = System.currentTimeMillis() + config.getMockFirstProbeDelay().toMillis();
        // The application does not wait for a delayed first answer
        refreshState();
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public CompletableFuture<Boolean> shutdown() {
        stopWaitingSendCheck();
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public void startPolling() {
    }

    @Override
    public void stopPolling() {
    }

    @Override
    public CompletableFuture<Void> refreshState() {
        long waitMillis = firstAnswerAtMillis - System.currentTimeMillis();
        if (waitMillis > 0) {
            return CompletableFuture.runAsync(this::applyMockState,
                    CompletableFuture.delayedExecutor(waitMillis, TimeUnit.MILLISECONDS));
        }
        applyMockState();
        return CompletableFuture.completedFuture(null);
    }

    private void applyMockState() {
        applyState(!walletExists ? State.NOT_SET_UP : walletClosed ? State.LOCKED : State.OPEN);
    }

    // After a change which closed the wallet, the old and the new password open it, as the daemon's load tries both
    // salts; any other password is wrong. Otherwise the mock opens with any password and keeps it.
    @Override
    public CompletableFuture<Void> openOrCreateWallet(String password) {
        synchronized (this) {
            if (walletClosed && !this.password.equals(password)
                    && !otherOpeningPassword.filter(password::equals).isPresent()) {
                return CompletableFuture.failedFuture(new WalletException(WalletException.Reason.WRONG_PASSWORD,
                        "OpenOrCreateWallet refused by the mock: wrong password", Optional.empty(), null));
            }
            this.password = password;
            otherOpeningPassword = Optional.empty();
            walletClosed = false;
        }
        walletExists = true;
        applyState(State.OPEN);
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<RestoreResult> restoreWallet(List<String> seedWords, String password) {
        try {
            WalletSeedWords.parse(String.join(" ", seedWords));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new WalletException(WalletException.Reason.INVALID_REQUEST,
                    e.getMessage(), Optional.of(e.getMessage()), null));
        }
        synchronized (this) {
            this.password = password;
        }
        walletExists = true;
        seedBackupVerified.set(true);
        applyState(State.OPEN);
        return CompletableFuture.completedFuture(new RestoreResult(false));
    }

    // The mock has no chain to scan. With mockSyncing it never completes its sync and reports that it syncs.
    @Override
    protected synchronized void applyState(State newState) {
        super.applyState(newState);
        walletSynced.set(newState == State.OPEN && !config.isMockSyncing());
        walletSyncing.set(newState == State.OPEN && config.isMockSyncing());
    }

    @Override
    public synchronized CompletableFuture<Void> changePassword(String oldPassword, String newPassword) {
        if (!password.equals(oldPassword)) {
            return CompletableFuture.failedFuture(new WalletException(WalletException.Reason.WRONG_PASSWORD,
                    "ChangePassword refused by the mock: wrong password", Optional.empty(), null));
        }
        Executor afterTheDelay = CompletableFuture.delayedExecutor(passwordChangeDelayMillis, TimeUnit.MILLISECONDS);
        return switch (config.getMockPasswordChange()) {
            case CHECK -> {
                password = newPassword;
                yield CompletableFuture.completedFuture(null);
            }
            case SLOW -> CompletableFuture.runAsync(() -> replacePassword(oldPassword, newPassword), afterTheDelay);
            // As WalletGrpcClient reports it: the client drops the daemon's description of this call
            case REFUSED -> CompletableFuture.failedFuture(new WalletException(WalletException.Reason.INVALID_REQUEST,
                    "ChangePassword failed with INVALID_ARGUMENT (WEAK_PASSWORD, NOT_APPLIED_PERMANENT)",
                    Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                    Optional.of(MusigdReason.WEAK_PASSWORD)));
            // The mock keeps the current password; a daemon may have replaced it
            case UNKNOWN -> CompletableFuture.supplyAsync(() -> {
                throw new WalletException(WalletException.Reason.CALL_TIMED_OUT,
                        "ChangePassword refused by the mock: the call timed out", Optional.empty(), null);
            }, afterTheDelay);
            // As WalletService does after a change of unknown outcome, the mock then reports its state: LOCKED
            case CLOSED -> CompletableFuture.<Void>supplyAsync(() -> {
                closeAfterFailedChange(newPassword);
                throw new WalletException(WalletException.Reason.DAEMON_ERROR,
                        "ChangePassword failed with INTERNAL (STORE_FAILURE, MAYBE_APPLIED)", Optional.empty(), null,
                        Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED),
                        Optional.of(MusigdReason.STORE_FAILURE));
            }, afterTheDelay).whenComplete((nothing, failure) -> refreshState());
        };
    }

    private synchronized void replacePassword(String oldPassword, String newPassword) {
        if (password.equals(oldPassword)) {
            password = newPassword;
        }
    }

    private synchronized void closeAfterFailedChange(String newPassword) {
        otherOpeningPassword = Optional.of(newPassword);
        walletClosed = true;
    }

    @Override
    public void markSeedBackupVerified() {
        seedBackupVerified.set(true);
    }

    @Override
    public CompletableFuture<List<String>> getSeedWords(String password) {
        return CompletableFuture.completedFuture(List.of("car", "van", "lion",
                "water", "bero", "cycle",
                "love", "key", "system",
                "wife", "husband", "trade"));
    }

    @Override
    protected CompletableFuture<ReceiveAddressEntry> getUnusedAddress(boolean refusedAsRecoveringBefore) {
        switch (config.getMockAddressRefusal()) {
            case RECOVERING -> {
                return CompletableFuture.failedFuture(daemonError(WalletException.Reason.DAEMON_UNAVAILABLE,
                        "GetUnusedAddress", "UNAVAILABLE", MusigdReason.DAEMON_NOT_READY,
                        MusigdOutcome.NOT_APPLIED_RETRYABLE, MOCK_RECOVERING_DESCRIPTION, Optional.empty()));
            }
            case NO_CHAIN_SOURCE -> {
                return CompletableFuture.failedFuture(daemonError(WalletException.Reason.DAEMON_ERROR,
                        "GetUnusedAddress", "FAILED_PRECONDITION", MusigdReason.ILLEGAL_STATE,
                        MusigdOutcome.NOT_APPLIED_PERMANENT, MOCK_NO_CHAIN_SOURCE_DESCRIPTION, Optional.empty()));
            }
            case STORE_FAILURE -> {
                return CompletableFuture.failedFuture(daemonError(WalletException.Reason.DAEMON_ERROR,
                        "GetUnusedAddress", "INTERNAL", MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED,
                        MOCK_STORE_FAILURE_DESCRIPTION, Optional.empty()));
            }
            case NONE -> {
            }
        }
        String address = "1433be6e1769d40d8bcd7b7765333a4e6a";
        return CompletableFuture.completedFuture(address)
                .thenApply(receiveAddressService::findOrAddReceiveAddressEntry);
    }

    @Override
    public CompletableFuture<ReadOnlyObservableSet<String>> requestWalletAddresses() {
        return CompletableFuture.completedFuture(walletAddresses);
    }

    @Override
    public CompletableFuture<List<Transaction>> listTransactions() {
        return CompletableFuture.completedFuture(List.of());
    }

    @Override
    protected CompletableFuture<List<Transaction>> listTransactionsBeforeSend() {
        if (config.getMockSendRefusal() == Config.MockSendRefusal.NOT_STARTED) {
            return CompletableFuture.failedFuture(listTimedOut());
        }
        UnknownRequest request = unknownOutcomeRequest;
        return CompletableFuture.completedFuture(
                request != null && config.getMockSendUnknown() == Config.MockSendUnknown.LISTED_AGAIN
                        ? List.of(payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 0))
                        : List.of());
    }

    private static WalletException listTimedOut() {
        return new WalletException(WalletException.Reason.CALL_TIMED_OUT,
                "ListTransactions failed with DEADLINE_EXCEEDED", Optional.empty(), null);
    }

    // After a send of unknown outcome the list holds what Config.mockSendUnknown says the daemon recorded
    @Override
    protected CompletableFuture<List<Transaction>> listTransactionsForSendCheck() {
        UnknownRequest request = unknownOutcomeRequest;
        if (request == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return switch (config.getMockSendUnknown()) {
            case NONE, WAITING -> CompletableFuture.completedFuture(List.of());
            case CHECK_FAILED -> CompletableFuture.failedFuture(listTimedOut());
            case CHECK_LOCKED -> CompletableFuture.failedFuture(new WalletException(
                    WalletException.Reason.WALLET_NOT_OPEN, "ListTransactions failed with FAILED_PRECONDITION",
                    Optional.empty(), null));
            case ONE_LEFT -> CompletableFuture.completedFuture(sendChecks.getAndIncrement() > 0
                    ? List.of(payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 0))
                    : List.of(payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 0),
                    payment(MOCK_SECOND_CANDIDATE_TX_ID, request, 0)));
            case SEVERAL -> CompletableFuture.completedFuture(List.of(payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 0),
                    payment(MOCK_SECOND_CANDIDATE_TX_ID, request, 0)));
            case SEVERAL_CONFIRMED -> CompletableFuture.completedFuture(List.of(
                    payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 1), payment(MOCK_SECOND_CANDIDATE_TX_ID, request, 1)));
            default -> CompletableFuture.completedFuture(List.of(payment(MOCK_UNKNOWN_OUTCOME_TX_ID, request, 0)));
        };
    }

    private static Transaction payment(String txId, UnknownRequest request, int numConfirmations) {
        return new Transaction(txId, List.of(),
                List.of(new TransactionOutput(request.amount(), request.address(), new byte[0], false)),
                0, 0, new Date(), numConfirmations, request.amount() + 141, false);
    }

    @Override
    public CompletableFuture<List<Utxo>> listUtxos() {
        return CompletableFuture.completedFuture(switch (config.getMockCoins()) {
            case DEFAULT -> defaultCoins();
            case NONE -> List.of();
            case TAPROOT -> taprootCoins();
        });
    }

    private static List<Utxo> defaultCoins() {
        Utxo u1 = new Utxo("tx1", 0, 100000L, "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh", 6, false);
        Utxo u2 = new Utxo("tx2", 1, 200000L, "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", 3, false);
        Utxo u3 = new Utxo("tx3", 0, 50000L, "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", 0, false);
        Utxo u4 = new Utxo("tx4", 2, 750000L, "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080", 1, true);
        Utxo u5 = new Utxo("tx5", 0, 150000L, "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", 12, false);
        Utxo u6 = new Utxo("tx6", 1, 300000L, "3P1oKqQ1oQf2t1Zb1p7b6g9a4n5v8x7y6z", 0, false);
        Utxo u7 = new Utxo("tx7", 0, 125000L, "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", 2, false); // repeated address
        Utxo u8 = new Utxo("tx8", 0, 28000L, "bc1qxy2kgQGefi2DMPTfTL5SLmv7DivfNayrf2493p", 6, false);
        Utxo u9 = new Utxo("tx9", 0, 100000L, "bc1q5fe4gQGefi2DMPTfTL5SLmv7Diyrf2493pvfNa", 5, false);
        Utxo u10 = new Utxo("tx10", 0, 300000L, "bc1qx8hEysxRefi2DMPTfTL5SLyrf2493pmv7DvfNa", 6, false);
        Utxo u11 = new Utxo("tx11", 0, 250000L, "bc1cs3dkgqGefi2DMPTfTL5SLmv7Dyrf2493pivfNa", 1, false);
        return List.of(u1, u2, u3, u4, u5, u6, u7, u8, u9, u10, u11);
    }

    // Valid regtest taproot addresses (the BIP86 test vectors with the regtest prefix) and made-up transaction IDs
    private static List<Utxo> taprootCoins() {
        String first = "bcrt1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqvg32hk";
        String second = "bcrt1p4qhjn9zdvkux4e44uhx8tc55attvtyu358kutcqkudyccelu0waslcutpz";
        String third = "bcrt1p3qkhfews2uk44qtvauqyr2ttdsw7svhkl9nkm9s9c3x4ax5h60wq5jq7et";
        return List.of(
                new Utxo("a20a6c8b56700ddede93fc13a304befcd70b519ff773df9750331b9cccc8138a", 0, 1_250_000L, first, 6, false),
                new Utxo("961af9fc84f5cc49df833a58f794c20fd94f26cfbb8695780201a61bf072fb5d", 1, 750_000L, second, 3, true),
                new Utxo("d3df2e48645d78a4f26ccc8572694524604f09e9bbfd7ec3108a6347087991e8", 0, 42_000L, third, 0, false),
                new Utxo("a4f579d1630eb3228cdca3bf5ad779aa141971594d172b7a94e08ad45d08f347", 2, 10_000L, "", 12, false),
                new Utxo("308a8b4b211e4485d207bbca4127dc84f5b0f1abe5df3d3e28947bc02cfda9dd", 0, 300_000L, first, 2, false));
    }

    @Override
    public CompletableFuture<ReceiveAddressEntry> createReceiveAddress() {
        String address = "1" + (UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", ""))
                .substring(0, 33);
        return CompletableFuture.completedFuture(address)
                .thenApply(this::addReceiveAddress);
    }

    private ReceiveAddressEntry addReceiveAddress(String address) {
        ReceiveAddressEntry receiveAddressEntry = new ReceiveAddressEntry(address);
        receiveAddressService.addReceiveAddressEntry(receiveAddressEntry);
        return receiveAddressEntry;
    }

    // Replaces the daemon call only, so the gate of WalletService for a send of unknown outcome runs against the mock
    @Override
    protected CompletableFuture<String> submitSend(SendToAddressRequest request) {
        long delayMillis = config.getMockSendDelay().toMillis();
        if (delayMillis == 0) {
            return answerSend(request);
        }
        Executor delayed = CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS);
        return CompletableFuture.supplyAsync(() -> answerSend(request), delayed).thenCompose(Function.identity());
    }

    private CompletableFuture<String> answerSend(SendToAddressRequest request) {
        if (config.getMockSendUnknown() != Config.MockSendUnknown.NONE && unknownOutcomeRequest == null) {
            unknownOutcomeRequest = new UnknownRequest(request.getAddress().getAddress(), request.getAmount());
            return CompletableFuture.failedFuture(daemonError(WalletException.Reason.DAEMON_ERROR, "SendToAddress",
                    "INTERNAL", MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED,
                    config.getMockSendUnknown() == Config.MockSendUnknown.LONG_REASON
                            ? LONG_DAEMON_TEXT
                            : "the payment could not be stored", Optional.empty()));
        }
        return switch (config.getMockSendRefusal()) {
            case NONE, NOT_STARTED -> CompletableFuture.completedFuture(MOCK_SENT_TX_ID);
            case REJECTED -> CompletableFuture.failedFuture(nodeRefusal(WalletException.Reason.DAEMON_ERROR,
                    "FAILED_PRECONDITION", MusigdReason.BROADCAST_REJECTED, MusigdOutcome.NOT_APPLIED_PERMANENT,
                    "min relay fee not met, 110 < 141"));
            case WARMUP -> CompletableFuture.failedFuture(nodeRefusal(WalletException.Reason.DAEMON_UNAVAILABLE,
                    "UNAVAILABLE", MusigdReason.CHAIN_BACKEND_UNAVAILABLE, MusigdOutcome.NOT_APPLIED_RETRYABLE,
                    "Loading block index..."));
            case BUSY -> CompletableFuture.failedFuture(daemonError(WalletException.Reason.DAEMON_UNAVAILABLE,
                    "SendToAddress", "UNAVAILABLE", MusigdReason.DAEMON_NOT_READY, MusigdOutcome.NOT_APPLIED_RETRYABLE,
                    "the wallet stayed busy with another operation for 60 s; the payment was not made",
                    Optional.empty()));
            case BROADCAST_FAILED -> CompletableFuture.failedFuture(daemonError(WalletException.Reason.BROADCAST_FAILED,
                    "SendToAddress", "INTERNAL", MusigdReason.BROADCAST_FAILED, MusigdOutcome.MAYBE_APPLIED,
                    "the Bitcoin node is not reachable", Optional.of(MOCK_SENT_TX_ID)));
        };
    }

    // The WalletException which WalletGrpcClient makes of a musigd error with a detail
    private static WalletException daemonError(WalletException.Reason reason,
                                               String rpcName,
                                               String statusCode,
                                               MusigdReason daemonReason,
                                               MusigdOutcome outcome,
                                               String description,
                                               Optional<String> unbroadcastTxId) {
        return new WalletException(reason,
                rpcName + " failed with " + statusCode + " (" + daemonReason + ", " + outcome + "): " + description,
                Optional.of(description), null, unbroadcastTxId, Optional.of(outcome), Optional.of(daemonReason));
    }

    @Override
    protected CompletableFuture<Boolean> requestWalletSynced() {
        long delayMillis = config.getMockSendCheckDelay().toMillis();
        return delayMillis == 0
                ? CompletableFuture.completedFuture(Boolean.TRUE.equals(walletSynced.get()))
                : CompletableFuture.supplyAsync(() -> Boolean.TRUE.equals(walletSynced.get()),
                CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS));
    }

    // The WalletException which WalletGrpcClient makes of musigd's error for a payment the node refused
    // (WalletGrpcClientTest compares the two)
    private static WalletException nodeRefusal(WalletException.Reason reason,
                                               String statusCode,
                                               MusigdReason daemonReason,
                                               MusigdOutcome outcome,
                                               String nodeReason) {
        String description = "transaction " + MOCK_REFUSED_TX_ID + " was refused by the node and not recorded: "
                + nodeReason;
        return new WalletException(reason,
                "SendToAddress failed with " + statusCode + " (" + daemonReason + ", " + outcome + "): " + description,
                Optional.of(description), null, Optional.empty(), Optional.of(outcome), Optional.of(daemonReason));
    }

    // The one rebroadcast of the check of a send of unknown outcome ends as Config.mockSendUnknown says
    @Override
    public CompletableFuture<List<String>> rebroadcastTransaction(String txId) {
        if (!MOCK_UNKNOWN_OUTCOME_TX_ID.equals(txId)) {
            return CompletableFuture.completedFuture(List.of(txId));
        }
        return switch (config.getMockSendUnknown()) {
            case CONFIRMED -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.DAEMON_ERROR,
                    "FAILED_PRECONDITION", MusigdReason.TX_ALREADY_CONFIRMED, "the transaction is already confirmed",
                    Optional.empty()));
            case RECORDED -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.BROADCAST_FAILED,
                    "INTERNAL", MusigdReason.BROADCAST_FAILED, "the Bitcoin node is not reachable", Optional.of(txId)));
            case NOT_SENT, LISTED_AGAIN -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.DAEMON_ERROR,
                    "NOT_FOUND", MusigdReason.TX_NOT_FOUND, "transaction not found", Optional.empty()));
            case NO_LONGER_TRACKED -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.DAEMON_ERROR,
                    "FAILED_PRECONDITION", MusigdReason.ILLEGAL_STATE, "the transaction is not pending",
                    Optional.empty()));
            case LONG_REASON -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.DAEMON_ERROR,
                    "FAILED_PRECONDITION", MusigdReason.UNKNOWN, LONG_DAEMON_TEXT, Optional.empty()));
            case UNKNOWN_REASON -> CompletableFuture.failedFuture(rebroadcastError(WalletException.Reason.DAEMON_ERROR,
                    "FAILED_PRECONDITION", MusigdReason.UNKNOWN, "a reason of a newer daemon", Optional.empty()));
            default -> CompletableFuture.completedFuture(List.of(txId));
        };
    }

    private static WalletException rebroadcastError(WalletException.Reason reason,
                                                    String statusCode,
                                                    MusigdReason daemonReason,
                                                    String description,
                                                    Optional<String> unbroadcastTxId) {
        MusigdOutcome outcome = daemonReason == MusigdReason.BROADCAST_FAILED
                ? MusigdOutcome.MAYBE_APPLIED
                : MusigdOutcome.NOT_APPLIED_PERMANENT;
        return daemonError(reason, "RebroadcastTransaction", statusCode, daemonReason, outcome, description,
                unbroadcastTxId);
    }

    @Override
    public CompletableFuture<Boolean> isWalletEncrypted() {
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public CompletableFuture<Coin> requestBalance() {
        // A wallet without coins has no balance, so a capture of the empty coin list shows a consistent header
        boolean noCoins = config.getMockCoins() == WalletService.Config.MockCoins.NONE;
        Coin total = Coin.asBtcFromValue(noCoins ? 0 : 2501234);
        balance.set(total);
        balanceBreakdown.set(noCoins
                ? new BalanceBreakdown(0, 0, 0, 0, 0, 0)
                : new BalanceBreakdown(2501234, 2000000, 501234, 0, 0, 750000));
        return CompletableFuture.completedFuture(total);
    }

    @Override
    public CompletableFuture<ReadOnlyObservableSet<Transaction>> requestTransactions() {
        TransactionInput input1 = new TransactionInput(
                "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3x4y5z6a7b8c9d0e1f2",
                0,
                4294967295L,
                new byte[]{(byte)0x01, (byte)0x02},
                ""
        );
        TransactionOutput output1 = new TransactionOutput(
                100000L,
                "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh",
                new byte[]{(byte)0x76, (byte)0xa9},
                true
        );
        Transaction tx1 = new Transaction(
                "69111c8de670d7a12b8c4db85c67485889b30335cdd3fd7f18924104e88e9fc3",
                List.of(input1),
                List.of(output1),
                0L,
                800000,
                new java.util.Date(System.currentTimeMillis() - 86400000L), // 1 day ago
                6,
                100000L,
                true
        );

        TransactionInput input2 = new TransactionInput(
                "f2e1d0c9b8a7z6y5x4w3v2u1t0s9r8q7p6o5n4m3l2k1j0i9h8g7f6e5d4c3b2a1",
                1,
                4294967294L,
                new byte[]{(byte)0x03, (byte)0x04},
                ""
        );
        TransactionOutput output2 = new TransactionOutput(
                2000000L,
                "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa",
                new byte[]{(byte)0x76, (byte)0xa9},
                false
        );
        Transaction tx2 = new Transaction(
                "b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3x4y5z6a7b8c9d0e1f2a1",
                List.of(input2),
                List.of(output2),
                0L,
                800001,
                new java.util.Date(System.currentTimeMillis() - 43200000L), // 12 hours ago
                3,
                2000000L,
                false
        );

        TransactionInput input3 = new TransactionInput(
                "c3b2a1f2e1d0c9b8a7z6y5x4w3v2u1t0s9r8q7p6o5n4m3l2k1j0i9h8g7f6e5d4",
                0,
                4294967293L,
                new byte[]{(byte)0x05, (byte)0x06},
                ""
        );
        TransactionOutput output3 = new TransactionOutput(
                50000L,
                "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy",
                new byte[]{(byte)0x76, (byte)0xa9},
                false
        );
        Transaction tx3 = new Transaction(
                "c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4",
                List.of(input3),
                List.of(output3),
                0L,
                800002,
                new java.util.Date(System.currentTimeMillis() - 172800000L), // 2 days ago
                0,
                50000L,
                false
        );

        TransactionInput input4 = new TransactionInput(
                "d4c3b2a1f0e9d8c7b6a5f4e3d2c1b0a9f8e7d6c5b4a3f2e1d0c9b8a7z6y5x4w3",
                2,
                4294967292L,
                new byte[]{(byte)0x07, (byte)0x08},
                ""
        );
        TransactionOutput output4 = new TransactionOutput(
                750000L,
                "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080",
                new byte[]{(byte)0x76, (byte)0xa9},
                true
        );
        Transaction tx4 = new Transaction(
                "d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5",
                List.of(input4),
                List.of(output4),
                0L,
                800003,
                new java.util.Date(System.currentTimeMillis() - 3 * 3600 * 1000L), // 3 hours ago
                1,
                750000L,
                true
        );

        TransactionInput input5 = new TransactionInput(
                "e5d4c3b2a1f0e9d8c7b6a5f4e3d2c1b0a9f8e7d6c5b4a3f2e1d0c9b8a7z6y5x4",
                0,
                4294967291L,
                new byte[]{(byte)0x09, (byte)0x0A},
                ""
        );
        TransactionOutput output5 = new TransactionOutput(
                150000L,
                "1BoatSLRHtKNngkdXEeobR76b53LETtpyT",
                new byte[]{(byte)0x76, (byte)0xa9},
                true
        );
        Transaction tx5 = new Transaction(
                "e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6",
                List.of(input5),
                List.of(output5),
                0L,
                799999,
                new java.util.Date(System.currentTimeMillis() - 7L * 24L * 3600L * 1000L), // 7 days ago
                12,
                150000L,
                true
        );

        TransactionInput input6 = new TransactionInput(
                "f6e5d4c3b2a1f0e9d8c7b6a5f4e3d2c1b0a9f8e7d6c5b4a3f2e1d0c9b8a7z6y5",
                1,
                4294967290L,
                new byte[]{(byte)0x0B, (byte)0x0C},
                ""
        );
        TransactionOutput output6 = new TransactionOutput(
                300000L,
                "3P1oKqQ1oQf2t1Zb1p7b6g9a4n5v8x7y6z",
                new byte[]{(byte)0x76, (byte)0xa9},
                false
        );
        Transaction tx6 = new Transaction(
                "f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a7",
                List.of(input6),
                List.of(output6),
                0L,
                800004,
                new java.util.Date(System.currentTimeMillis() - 30L * 60L * 1000L), // 30 minutes ago
                0,
                300000L,
                false
        );

        TransactionInput input7 = new TransactionInput(
                "a7f6e5d4c3b2a1f0e9d8c7b6a5f4e3d2c1b0a9f8e7d6c5b4a3f2e1d0c9b8a7z6",
                0,
                4294967289L,
                new byte[]{(byte)0x0D, (byte)0x0E},
                ""
        );
        TransactionOutput output7 = new TransactionOutput(
                125000L,
                "1Ez69SnzzmePmZX3WpEzMKTrcBF2gpNQ55",
                new byte[]{(byte)0x76, (byte)0xa9},
                true
        );
        Transaction tx7 = new Transaction(
                "a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a7b8",
                List.of(input7),
                List.of(output7),
                0L,
                800005,
                new java.util.Date(System.currentTimeMillis() - 10L * 3600L * 1000L), // 10 hours ago
                2,
                125000L,
                true
        );

        transactions.clear();
        transactions.add(tx1);
        transactions.add(tx2);
        transactions.add(tx3);
        transactions.add(tx4);
        transactions.add(tx5);
        transactions.add(tx6);
        transactions.add(tx7);
        return CompletableFuture.completedFuture(transactions);
    }
}
