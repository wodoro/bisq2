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
import bisq.persistence.PersistenceService;
import bisq.wallet.vo.AddressBalance;
import bisq.wallet.vo.Utxo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class WalletServiceTest {
    @TempDir
    private Path tempDirPath;
    private MockWalletService walletService;
    private PersistenceService persistenceService;

    @BeforeEach
    void setUp() {
        WalletService.Config config = new WalletService.Config(true, true);
        persistenceService = new PersistenceService(tempDirPath);
        walletService = new MockWalletService(config, persistenceService);
    }

    @AfterEach
    void tearDown() {
        DevMode.setDevMode(false);
        DevMode.setDevModeWalletSetup(false);
        persistenceService.persistAllClients().join();
    }

    @Test
    void theMockIsNotSetUpUnlessDevModeWalletSetupIsOn() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());

        DevMode.setDevMode(true);
        DevMode.setDevModeWalletSetup(true);
        walletService.initialize().get();
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    // The hints which ask for a backup of the seed words can be shown with a wallet of devModeWalletSetup
    @Test
    void aMockWalletOfTheDevModeSetupRecordsTheBackupUnlessTheFixtureSaysNot() {
        DevMode.setDevMode(true);
        DevMode.setDevModeWalletSetup(true);
        MockWalletService unverified = new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                .mockSeedBackupUnverified(true).build(), persistenceService);

        walletService.initialize().join();
        unverified.initialize().join();

        assertTrue(walletService.getSeedBackupVerified().get());
        assertEquals(WalletService.State.OPEN, unverified.getState().get());
        assertFalse(unverified.getSeedBackupVerified().get());
    }

    // The mock decides its state in initialize, so the wallet page never stays on the checking page
    @Test
    void theStateOfTheMockIsKnownAfterInitialize() throws ExecutionException, InterruptedException {
        assertFalse(walletService.getStateKnown().get());

        walletService.initialize().get();

        assertTrue(walletService.getStateKnown().get());
    }

    // The snapshot of the wallet screen: empty while unknown, never the initial NOT_SET_UP as a known state
    @Test
    void theKnownStateIsEmptyUntilTheStateIsDetermined() throws ExecutionException, InterruptedException {
        assertEquals(Optional.empty(), walletService.getKnownState());

        walletService.initialize().get();

        assertEquals(Optional.of(walletService.getState().get()), walletService.getKnownState());
    }

    // With mockFirstProbeDelay the mock answers no probe before the delay, also one which the wallet screen asks for.
    // The delay is far longer than any pause of a loaded test host, so the check before it cannot fail by timing.
    @Test
    void aDelayedMockAnswersNoProbeBeforeTheDelay() {
        MockWalletService delayed = new MockWalletService(
                WalletService.Config.builder().enabled(true).mock(true)
                        .mockFirstProbeDelay(Duration.ofMinutes(10)).build(), persistenceService);

        assertTrue(delayed.initialize().join());
        CompletableFuture<Void> askedByTheScreen = delayed.refreshState();

        assertFalse(askedByTheScreen.isDone());
        assertFalse(delayed.getStateKnown().get());
    }

    @Test
    void aDelayedMockAnswersAfterTheDelay() throws Exception {
        MockWalletService delayed = new MockWalletService(
                WalletService.Config.builder().enabled(true).mock(true)
                        .mockFirstProbeDelay(Duration.ofMillis(200)).build(), persistenceService);
        assertTrue(delayed.initialize().get());

        delayed.refreshState().get(30, TimeUnit.SECONDS);

        assertTrue(delayed.getStateKnown().get());
        assertEquals(WalletService.State.NOT_SET_UP, delayed.getState().get());
    }

    @Test
    void theMockOpensWithoutADaemonAndNeverPersistsTheWalletRecord() throws ExecutionException, InterruptedException {
        walletService.initialize().get();

        walletService.openOrCreateWallet("anything").get();
        assertEquals(WalletService.State.OPEN, walletService.getState().get());

        persistenceService.persistAllClients().join();
        WalletStoreService stored = new WalletStoreService(new PersistenceService(tempDirPath));
        assertFalse(stored.readPersisted().map(WalletStore::isWalletExists).orElse(false));
    }

    @Test
    void anOpenMockReportsACompletedSync() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        walletService.openOrCreateWallet("anything").get();

        assertEquals(Boolean.TRUE, walletService.getWalletSynced().get());
    }

    @Test
    void aSyncingMockStaysOpenWithoutACompletedSync() throws ExecutionException, InterruptedException {
        MockWalletService syncing = new MockWalletService(new WalletService.Config(true, true, true),
                persistenceService);
        syncing.initialize().get();
        syncing.openOrCreateWallet("anything").get();

        assertEquals(WalletService.State.OPEN, syncing.getState().get());
        assertEquals(Boolean.FALSE, syncing.getWalletSynced().get());
    }

    // The syncing hints read getWalletSyncing, so a syncing mock must raise it
    @Test
    void aSyncingMockReportsThatItSyncsWhileOpen() throws ExecutionException, InterruptedException {
        MockWalletService syncing = new MockWalletService(new WalletService.Config(true, true, true),
                persistenceService);
        syncing.initialize().get();
        syncing.openOrCreateWallet("anything").get();
        assertEquals(Boolean.TRUE, syncing.getWalletSyncing().get());

        syncing.applyState(WalletService.State.LOCKED);

        assertEquals(Boolean.FALSE, syncing.getWalletSyncing().get());
    }

    @Test
    void anOpenMockWithoutMockSyncingDoesNotSync() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        walletService.openOrCreateWallet("anything").get();

        assertEquals(Boolean.FALSE, walletService.getWalletSyncing().get());
    }

    @Test
    void mockSyncingWithoutTheMockDoesNotSync() throws ExecutionException, InterruptedException {
        MockWalletService notAMock = new MockWalletService(new WalletService.Config(true, false, true),
                persistenceService);
        notAMock.initialize().get();
        notAMock.openOrCreateWallet("anything").get();

        assertEquals(Boolean.FALSE, notAMock.getWalletSyncing().get());
    }

    @Test
    void theDefaultMockCoinsAreTheElevenFixedCoins() throws ExecutionException, InterruptedException {
        assertEquals(11, walletService.listUtxos().get().size());
    }

    @Test
    void theMockCanListNoCoins() throws ExecutionException, InterruptedException {
        assertTrue(mockWithCoins(WalletService.Config.MockCoins.NONE).listUtxos().get().isEmpty());
    }

    @Test
    void aMockWithoutCoinsHasNoBalance() throws ExecutionException, InterruptedException {
        MockWalletService empty = mockWithCoins(WalletService.Config.MockCoins.NONE);

        assertEquals(0, empty.requestBalance().get().getValue());
        assertEquals(0, empty.getBalanceBreakdown().get().getSpendable());
        assertEquals(0, empty.getBalanceBreakdown().get().getLocked());
        assertEquals(2501234, walletService.requestBalance().get().getValue());
    }

    // The coin list must show long addresses, a reserved and an unconfirmed coin, an output without address and two
    // coins on one address
    @Test
    void theTaprootMockCoinsCoverTheCasesOfTheCoinList() throws ExecutionException, InterruptedException {
        List<Utxo> coins = mockWithCoins(WalletService.Config.MockCoins.TAPROOT).listUtxos().get();

        List<String> addresses = coins.stream().map(Utxo::getAddress).filter(address -> !address.isEmpty()).toList();
        assertTrue(addresses.stream().allMatch(address -> address.startsWith("bcrt1p") && address.length() == 64));
        assertEquals(1, coins.stream().filter(utxo -> utxo.isLocked() && utxo.getAmount() == 750_000L).count());
        assertEquals(1, coins.stream().filter(Utxo::isLocked).count());
        assertTrue(coins.stream().anyMatch(utxo -> utxo.getNumConfirmations() == 0));
        assertTrue(coins.stream().anyMatch(utxo -> utxo.getAddress().isEmpty()));
        assertTrue(addresses.size() > addresses.stream().distinct().count());
        assertTrue(coins.stream().allMatch(utxo -> utxo.getTxId().matches("[0-9a-f]{64}")));
    }

    @Test
    void aMockWithoutARefusalSends() throws ExecutionException, InterruptedException {
        assertEquals(MockWalletService.MOCK_SENT_TX_ID, mockWithSendRefusal(WalletService.Config.MockSendRefusal.NONE)
                .sendToAddress(Optional.empty(), "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());
    }

    // As WalletGrpcClient reports musigd c6b980a's BROADCAST_REJECTED: no recorded transaction to rebroadcast
    @Test
    void aRejectingMockReportsThePaymentTheNodeRefused() {
        WalletException refusal = sendRefusal(WalletService.Config.MockSendRefusal.REJECTED);

        assertEquals(WalletException.Reason.DAEMON_ERROR, refusal.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), refusal.getDaemonOutcome());
        assertEquals(Optional.of(MusigdReason.BROADCAST_REJECTED), refusal.getDaemonReason());
        assertEquals(Optional.of("transaction " + MockWalletService.MOCK_REFUSED_TX_ID
                + " was refused by the node and not recorded: min relay fee not met, 110 < 141"), refusal.getDetail());
        assertTrue(refusal.getUnbroadcastTxId().isEmpty());
    }

    // musigd reports a node which answers -28 as CHAIN_BACKEND_UNAVAILABLE, which the client maps to an unavailable daemon
    @Test
    void aWarmingUpMockReportsANodeWhichIsStillStartingUp() {
        WalletException refusal = sendRefusal(WalletService.Config.MockSendRefusal.WARMUP);

        assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, refusal.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), refusal.getDaemonOutcome());
        assertEquals(Optional.of(MusigdReason.CHAIN_BACKEND_UNAVAILABLE), refusal.getDaemonReason());
        assertTrue(refusal.getDetail().orElseThrow().endsWith("was refused by the node and not recorded: Loading block index..."));
        assertTrue(refusal.getUnbroadcastTxId().isEmpty());
    }

    // musigd 0a07b80's refusal of a send at its wait limit, as WalletGrpcClient reports it
    @Test
    void aBusyMockReportsTheWaitLimitOfTheDaemon() {
        WalletException refusal = sendRefusal(WalletService.Config.MockSendRefusal.BUSY);

        assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, refusal.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), refusal.getDaemonOutcome());
        assertEquals(Optional.of(MusigdReason.DAEMON_NOT_READY), refusal.getDaemonReason());
        assertFalse(WalletCallOutcome.isUnknown(refusal));
    }

    @Test
    void aMockWhichCannotListTheTransactionsDoesNotSend() {
        WalletException refusal = sendRefusal(WalletService.Config.MockSendRefusal.NOT_STARTED);

        assertEquals(WalletException.Reason.SEND_NOT_STARTED, refusal.getReason());
        assertEquals(Optional.of(WalletException.Reason.CALL_TIMED_OUT),
                WalletCallOutcome.findWalletException(refusal.getCause()).map(WalletException::getReason));
        assertFalse(WalletCallOutcome.isUnknown(refusal));
    }

    // The fixtures of a send of unknown outcome run the check of WalletService against the mock, for the captures of
    // each answer (wallet-state.md, Broadcast failure of a send rule 8)
    @Test
    void eachFixtureOfASendOfUnknownOutcomeEndsTheCheckOfTheWalletServiceInItsPhase() throws Exception {
        assertPhase(WalletService.Config.MockSendUnknown.SENT, UnknownOutcomeSend.Phase.SENT);
        assertPhase(WalletService.Config.MockSendUnknown.CONFIRMED, UnknownOutcomeSend.Phase.CONFIRMED);
        assertPhase(WalletService.Config.MockSendUnknown.RECORDED, UnknownOutcomeSend.Phase.RECORDED);
        assertPhase(WalletService.Config.MockSendUnknown.NOT_SENT, UnknownOutcomeSend.Phase.NOT_SENT);
        assertPhase(WalletService.Config.MockSendUnknown.LISTED_AGAIN, UnknownOutcomeSend.Phase.NOT_SENT);
        assertPhase(WalletService.Config.MockSendUnknown.NO_LONGER_TRACKED, UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        assertPhase(WalletService.Config.MockSendUnknown.UNKNOWN_REASON, UnknownOutcomeSend.Phase.CHECK_FAILED);
        assertPhase(WalletService.Config.MockSendUnknown.SEVERAL, UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES);
        assertPhase(WalletService.Config.MockSendUnknown.SEVERAL_CONFIRMED, UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES);
        assertPhase(WalletService.Config.MockSendUnknown.CHECK_FAILED, UnknownOutcomeSend.Phase.CHECK_FAILED);
        assertPhase(WalletService.Config.MockSendUnknown.CHECK_LOCKED, UnknownOutcomeSend.Phase.CHECK_FAILED);
        assertPhase(WalletService.Config.MockSendUnknown.LONG_REASON, UnknownOutcomeSend.Phase.CHECK_FAILED);
        assertPhase(WalletService.Config.MockSendUnknown.ONE_LEFT, UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES);
        assertPhase(WalletService.Config.MockSendUnknown.WAITING, UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT);
    }

    @Test
    void theMockWhoseSecondCandidateIsGoneNamesItBesideTheResult() throws Exception {
        MockWalletService mock = openMockWithSendUnknown(WalletService.Config.MockSendUnknown.ONE_LEFT);
        assertThrows(ExecutionException.class, () -> mock.sendToAddress(Optional.of("Mock-Pa55word!"),
                "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());

        mock.checkUnknownOutcomeSendAgain();

        UnknownOutcomeSend sent = mock.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.SENT, sent.phase());
        assertEquals(1, sent.otherTxIds().size());
    }

    @Test
    void theMockWhichListsThePaymentAgainRefusesTheRetryWhichWasConfirmedBefore() throws Exception {
        MockWalletService mock = openMockWithSendUnknown(WalletService.Config.MockSendUnknown.LISTED_AGAIN);
        assertThrows(ExecutionException.class, () -> mock.sendToAddress(Optional.of("Mock-Pa55word!"),
                "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());
        UnknownOutcomeSend held = mock.getUnknownOutcomeSend().get();

        ExecutionException refused = assertThrows(ExecutionException.class, () -> mock.sendToAddressAfterConfirmation(
                Optional.of("Mock-Pa55word!"), "bcrt1qaddress", 10_000L, held.id(), mock.getLastSendId()).get());

        assertEquals(WalletException.Reason.SEND_UNRESOLVED,
                assertInstanceOf(WalletException.class, refused.getCause()).getReason());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, mock.getUnknownOutcomeSend().get().phase());
    }

    @Test
    void aMockWhoseBroadcastFailedReportsTheRecordedPayment() {
        WalletException failure = sendRefusal(WalletService.Config.MockSendRefusal.BROADCAST_FAILED);

        assertEquals(WalletException.Reason.BROADCAST_FAILED, failure.getReason());
        assertEquals(Optional.of(MockWalletService.MOCK_SENT_TX_ID), failure.getUnbroadcastTxId());
    }

    // Only the first send is of unknown outcome; once the check no longer blocks, a confirmed one is sent
    @Test
    void theMockSendsAgainAfterTheCheckOfItsFirstSend() throws Exception {
        MockWalletService mock = openMockWithSendUnknown(WalletService.Config.MockSendUnknown.NOT_SENT);
        assertThrows(ExecutionException.class, () -> mock.sendToAddress(Optional.of("Mock-Pa55word!"),
                "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());

        assertEquals(MockWalletService.MOCK_SENT_TX_ID, mock.sendToAddressAfterConfirmation(
                Optional.of("Mock-Pa55word!"), "bcrt1qaddress", 10_000L, mock.getUnknownOutcomeSend().get().id(),
                mock.getLastSendId()).get());
    }

    @Test
    void theShutdownOfTheMockCancelsACheckWhichWaits() {
        AtomicInteger waitingChecks = new AtomicInteger();
        MockWalletService mock = new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                .mockSendUnknown(WalletService.Config.MockSendUnknown.WAITING).build(), persistenceService,
                (delay, task) -> {
                    waitingChecks.incrementAndGet();
                    return waitingChecks::decrementAndGet;
                });
        mock.openOrCreateWallet("Mock-Pa55word!").join();
        assertThrows(ExecutionException.class, () -> mock.sendToAddress(Optional.of("Mock-Pa55word!"),
                "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());
        assertEquals(1, waitingChecks.get());

        mock.shutdown().join();

        assertEquals(0, waitingChecks.get());
    }

    private void assertPhase(WalletService.Config.MockSendUnknown fixture,
                             UnknownOutcomeSend.Phase expected) throws Exception {
        MockWalletService mock = openMockWithSendUnknown(fixture);

        ExecutionException failure = assertThrows(ExecutionException.class, () -> mock.sendToAddress(
                Optional.of("Mock-Pa55word!"), "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());

        assertTrue(WalletCallOutcome.isUnknown(failure.getCause()), fixture.name());
        UnknownOutcomeSend held = mock.getUnknownOutcomeSend().get();
        assertEquals(expected, held.phase(), fixture.name());
        assertEquals("bcrt1qaddress", held.address());
        assertEquals(10_000L, held.amount());
    }

    private MockWalletService openMockWithSendUnknown(WalletService.Config.MockSendUnknown fixture) throws Exception {
        MockWalletService mock = new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                .mockSendUnknown(fixture).build(), persistenceService);
        mock.openOrCreateWallet("Mock-Pa55word!").get();
        return mock;
    }

    private WalletException sendRefusal(WalletService.Config.MockSendRefusal refusal) {
        ExecutionException failure = assertThrows(ExecutionException.class, () -> mockWithSendRefusal(refusal)
                .sendToAddress(Optional.empty(), "bcrt1qaddress", 10_000L, OptionalLong.empty()).get());
        return assertInstanceOf(WalletException.class, failure.getCause());
    }

    private MockWalletService mockWithSendRefusal(WalletService.Config.MockSendRefusal refusal) {
        return new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                .mockSendRefusal(refusal).build(), persistenceService);
    }

    private MockWalletService mockWithCoins(WalletService.Config.MockCoins coins) {
        return new MockWalletService(WalletService.Config.builder().enabled(true).mock(true).mockCoins(coins).build(),
                persistenceService);
    }

    /**
     * Test that requestAddressBalances() correctly aggregates UTXOs by address.
     */
    @Test
    void requestAddressBalances_aggregatesUtxosByAddress() throws ExecutionException, InterruptedException {
        // Act: request address balances from wallet service
        var observableSet = walletService.requestAddressBalances().get();

        // Assert: verify the observable set is populated with address balances
        assertNotNull(observableSet);
        assertFalse(observableSet.isEmpty(), "Address balances should not be empty");

        // Get all address balances
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Verify we have the expected addresses (from mock data)
        var addresses = addressBalances.stream().map(AddressBalance::getAddress).collect(Collectors.toSet());
        assertTrue(addresses.contains("bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"), "Expected address should be present");
        assertTrue(addresses.contains("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"), "Expected address should be present");
    }

    /**
     * Test that amounts are correctly summed for addresses with multiple UTXOs.
     */
    @Test
    void requestAddressBalances_correctlyAggregatesAmounts() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: address "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa" has 2 UTXOs (u2: 200000, u7: 125000)
        AddressBalance addressBalance = addressBalances.stream()
                .filter(ab -> ab.getAddress().equals("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Address balance not found"));

        // Expected amount: 200000 + 125000 = 325000
        assertEquals(325000L, addressBalance.getAmount(), "Amount should be sum of all UTXOs for this address");
    }

    /**
     * Test that numUsage correctly counts the number of UTXOs per address.
     */
    @Test
    void requestAddressBalances_correctlyCountsUtxos() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: address "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa" should have numUsage=2
        AddressBalance addressBalance = addressBalances.stream()
                .filter(ab -> ab.getAddress().equals("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Address balance not found"));

        assertEquals(2, addressBalance.getNumUsage(), "NumUsage should be 2 (two UTXOs for this address)");
    }

    /**
     * Test that numConfirmations is the minimum of all UTXOs for an address.
     */
    @Test
    void requestAddressBalances_correctlyCalculatesMinConfirmations() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: address "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa" has UTXOs with confirmations 3 and 2
        // The minimum should be 2
        AddressBalance addressBalance = addressBalances.stream()
                .filter(ab -> ab.getAddress().equals("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Address balance not found"));

        assertEquals(2, addressBalance.getNumConfirmations(), 
                "NumConfirmations should be minimum (2) of all UTXOs for this address");
    }

    /**
     * Test that a single-UTXO address is correctly aggregated (trivial case).
     */
    @Test
    void requestAddressBalances_handlesSingleUtxoAddress() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().collect(Collectors.toList());

        // Assert: address "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh" has 1 UTXO
        AddressBalance addressBalance = addressBalances.stream()
                .filter(ab -> ab.getAddress().equals("bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Address balance not found"));

        assertEquals(100000L, addressBalance.getAmount(), "Single UTXO amount should be as-is");
        assertEquals(1, addressBalance.getNumUsage(), "Single UTXO address should have numUsage=1");
        assertEquals(6, addressBalance.getNumConfirmations(), "Single UTXO confirmations should match");
    }

    /**
     * Test that all UTXOs from listUtxos() are accounted for in the aggregation.
     */
    @Test
    void requestAddressBalances_accountsForAllUtxos() throws ExecutionException, InterruptedException {
        // Get raw UTXOs from mock service
        List<Utxo> allUtxos = walletService.listUtxos().get();

        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: total sum of amounts in address balances equals sum of all UTXO amounts
        long expectedTotalAmount = allUtxos.stream().mapToLong(Utxo::getAmount).sum();
        long actualTotalAmount = addressBalances.stream().mapToLong(AddressBalance::getAmount).sum();

        assertEquals(expectedTotalAmount, actualTotalAmount, 
                "Total amount in address balances should equal sum of all UTXOs");

        // Assert: total numUsage equals total number of UTXOs
        long expectedTotalUsage = allUtxos.size();
        long actualTotalUsage = addressBalances.stream().mapToLong(AddressBalance::getNumUsage).sum();

        assertEquals(expectedTotalUsage, actualTotalUsage, 
                "Total numUsage should equal total UTXO count");
    }

    /**
     * Test that the observable set remains in sync with future calls (idempotence).
     */
    @Test
    void requestAddressBalances_returnsSameObservableSet() throws ExecutionException, InterruptedException {
        // Act: request address balances twice
        var observableSet1 = walletService.requestAddressBalances().get();
        var observableSet2 = walletService.requestAddressBalances().get();

        // Assert: both calls return the same observable set instance (idempotent)
        assertSame(observableSet1, observableSet2, "requestAddressBalances should return the same observable set instance");
    }

    /**
     * Test that address balance with 0 confirmations is handled correctly.
     */
    @Test
    void requestAddressBalances_handlesUnconfirmedUtxo() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: find address with 0 confirmations (u3 and u6 in mock data have 0 confirmations)
        // u3: address "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", 0 confirmations
        AddressBalance addressBalance = addressBalances.stream()
                .filter(ab -> ab.getAddress().equals("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Address balance not found"));

        assertEquals(0, addressBalance.getNumConfirmations(), 
                "Address with unconfirmed UTXO should have numConfirmations=0");
    }

    /**
     * Test that addresses are unique in the result (no duplicates).
     */
    @Test
    void requestAddressBalances_noduplicateAddresses() throws ExecutionException, InterruptedException {
        // Act: request address balances
        var observableSet = walletService.requestAddressBalances().get();
        List<AddressBalance> addressBalances = observableSet.stream().toList();

        // Assert: all addresses are unique
        long uniqueAddressCount = addressBalances.stream()
                .map(AddressBalance::getAddress)
                .distinct()
                .count();

        assertEquals(addressBalances.size(), uniqueAddressCount, 
                "All addresses in result should be unique (no duplicates)");
    }

    @Test
    void mockMarksTheOutputsOfIncomingTransactionsAsMine() throws ExecutionException, InterruptedException {
        var transactions = walletService.requestTransactions().get();

        assertFalse(transactions.isEmpty());
        transactions.forEach(transaction -> transaction.getOutputs().forEach(output ->
                assertEquals(transaction.isIncoming(), output.isMine(), transaction.getTxId())));
    }
}

