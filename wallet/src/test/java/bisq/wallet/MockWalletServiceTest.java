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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.persistence.PersistenceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// BU-29: the mock checks and replaces a password as the daemon does, so the password card can be shown with each result
class MockWalletServiceTest {
    @TempDir
    private Path tempDirPath;
    private PersistenceService persistenceService;
    private MockWalletService walletService;

    @BeforeEach
    void setUp() throws Exception {
        persistenceService = new PersistenceService(tempDirPath);
        walletService = new MockWalletService(new WalletService.Config(true, true), persistenceService);
        walletService.initialize().get();
    }

    @AfterEach
    void tearDown() {
        persistenceService.persistAllClients().join();
    }

    @Test
    void theRightCurrentPasswordChangesItAndTheOldOneThenFails() throws Exception {
        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get();

        assertEquals(WalletException.Reason.WRONG_PASSWORD,
                reasonOf(() -> walletService.changePassword("Wallet-Pa55!", "Other-Pa55!").get()));
        assertDoesNotThrow(() -> walletService.changePassword("Wallet-Pa55!new", "Other-Pa55!").get());
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    @Test
    void aWrongCurrentPasswordIsRefusedAndChangesNothing() throws Exception {
        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        assertEquals(WalletException.Reason.WRONG_PASSWORD,
                reasonOf(() -> walletService.changePassword("Wrong-Pa55!", "Wallet-Pa55!new").get()));
        assertDoesNotThrow(() -> walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get());
    }

    // A mock which opened without a password, as with devModeWalletSetup
    @Test
    void theDefaultPasswordWorksWithoutAPriorOpen() {
        assertDoesNotThrow(() -> walletService.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD,
                "Wallet-Pa55!new").get());
    }

    @Test
    void aRestoredMockUsesThePasswordOfTheRestore() throws Exception {
        walletService.restoreWallet(List.of("abandon", "abandon", "abandon", "abandon", "abandon", "abandon",
                "abandon", "abandon", "abandon", "abandon", "abandon", "about"), "Restore-Pa55!").get();

        assertEquals(WalletException.Reason.WRONG_PASSWORD,
                reasonOf(() -> walletService.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!").get()));
        assertDoesNotThrow(() -> walletService.changePassword("Restore-Pa55!", "New-Pa55!").get());
    }

    // The delays of the "runs" tests are far longer than any pause of a loaded test host, and the "after" tests set no
    // upper bound, so no test depends on the wall clock
    @Test
    void aSlowChangeRunsUntilTheDelay() {
        MockWalletService slow = mockWith(WalletService.Config.MockPasswordChange.SLOW);
        slow.passwordChangeDelayMillis = TimeUnit.MINUTES.toMillis(10);

        CompletableFuture<Void> change = slow.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!");

        assertFalse(change.isDone(), "runs until the delay");
    }

    @Test
    void aSlowChangeReplacesThePasswordAfterTheDelay() throws Exception {
        MockWalletService slow = mockWith(WalletService.Config.MockPasswordChange.SLOW);
        slow.passwordChangeDelayMillis = 200;

        slow.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!").get(10, TimeUnit.SECONDS);

        assertEquals(WalletException.Reason.WRONG_PASSWORD,
                reasonOf(() -> slow.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "Other-Pa55!").get()));
    }

    @Test
    void aRefusedChangeSaysThatNothingWasAppliedAndKeepsThePassword() {
        MockWalletService refusing = mockWith(WalletService.Config.MockPasswordChange.REFUSED);

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> refusing.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.INVALID_REQUEST, walletException.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), walletException.getDaemonOutcome());
        assertEquals(Optional.empty(), walletException.getDetail());
        assertEquals(WalletException.Reason.WRONG_PASSWORD,
                reasonOf(() -> refusing.changePassword("New-Pa55!", "Other-Pa55!").get()));
    }

    @Test
    void anUnknownOutcomeRunsUntilTheDelay() {
        MockWalletService unknown = mockWith(WalletService.Config.MockPasswordChange.UNKNOWN);
        unknown.passwordChangeDelayMillis = TimeUnit.MINUTES.toMillis(10);

        CompletableFuture<Void> change = unknown.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!");

        assertFalse(change.isDone(), "runs until the delay");
    }

    @Test
    void anUnknownOutcomeTimesOutAfterTheDelayWithoutAnOutcome() {
        MockWalletService unknown = mockWith(WalletService.Config.MockPasswordChange.UNKNOWN);
        unknown.passwordChangeDelayMillis = 200;

        CompletableFuture<Void> change = unknown.changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!");

        ExecutionException failure = assertThrows(ExecutionException.class, () -> change.get(10, TimeUnit.SECONDS));
        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.CALL_TIMED_OUT, walletException.getReason());
        assertEquals(Optional.empty(), walletException.getDaemonOutcome());
    }

    // A change of unknown outcome which closed the wallet shows the unlock, which opens with either password
    @Test
    void aClosingChangeLocksTheWalletWhichThenOpensWithTheOldOrTheNewPassword() throws Exception {
        for (String opening : List.of(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!")) {
            MockWalletService closing = mockWith(WalletService.Config.MockPasswordChange.CLOSED);
            closing.passwordChangeDelayMillis = 200;
            closing.openOrCreateWallet(MockWalletService.MOCK_DEFAULT_PASSWORD).get();

            ExecutionException failure = assertThrows(ExecutionException.class, () -> closing
                    .changePassword(MockWalletService.MOCK_DEFAULT_PASSWORD, "New-Pa55!").get(10, TimeUnit.SECONDS));

            WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
            assertEquals(Optional.of(MusigdOutcome.MAYBE_APPLIED), walletException.getDaemonOutcome());
            assertEquals(WalletService.State.LOCKED, closing.getState().get());
            assertEquals(WalletException.Reason.WRONG_PASSWORD,
                    reasonOf(() -> closing.openOrCreateWallet("Other-Pa55!").get()));
            closing.openOrCreateWallet(opening).get();
            assertEquals(WalletService.State.OPEN, closing.getState().get(), opening);
        }
    }

    // Every fixture checks the current password first, at once, as the daemon does
    @Test
    void aWrongCurrentPasswordIsRefusedAtOnceWhateverTheFixture() {
        for (WalletService.Config.MockPasswordChange fixture : WalletService.Config.MockPasswordChange.values()) {
            MockWalletService mock = mockWith(fixture);
            mock.passwordChangeDelayMillis = 60_000;

            CompletableFuture<Void> change = mock.changePassword("Wrong-Pa55!", "New-Pa55!");

            assertTrue(change.isCompletedExceptionally(), fixture.name());
            assertEquals(WalletException.Reason.WRONG_PASSWORD, reasonOf(change::get), fixture.name());
        }
    }

    private MockWalletService mockWith(WalletService.Config.MockPasswordChange fixture) {
        MockWalletService mock = new MockWalletService(WalletService.Config.builder()
                .enabled(true)
                .mock(true)
                .mockPasswordChange(fixture)
                .build(), persistenceService);
        mock.initialize().join();
        return mock;
    }

    private static WalletException.Reason reasonOf(Executable call) {
        ExecutionException failure = assertThrows(ExecutionException.class, call);
        return assertInstanceOf(WalletException.class, failure.getCause()).getReason();
    }
}
