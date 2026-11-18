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
package bisq.desktop.main.content.wallet;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.i18n.Res;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The routing of a restore result: the form may be closed while the daemon works, so a result must neither be lost
// nor hide the form twice, and one form never sends a second restore while one runs
class RestoreWalletFlowTest {
    private static final String WORDS = String.join(" ", Collections.nCopies(12, "zoo"));
    private static final String PASSWORD = "Wallet-Pa55!";

    private final List<String> events = new ArrayList<>();
    private final List<CompletableFuture<WalletService.RestoreResult>> calls = new ArrayList<>();
    private final AtomicInteger restored = new AtomicInteger();
    private RestoreWalletFlow flow;

    @BeforeAll
    static void setUpLanguage() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void setUp() {
        flow = new RestoreWalletFlow(input -> {
            CompletableFuture<WalletService.RestoreResult> call = new CompletableFuture<>();
            calls.add(call);
            return call;
        }, Runnable::run, restored::incrementAndGet, new RestoreWalletFlow.Form() {
            @Override
            public void showError(String text) {
                events.add("error:" + text);
            }

            @Override
            public void setBusy(boolean busy) {
                events.add("busy:" + busy);
            }

            @Override
            public void clearInput() {
                events.add("clear");
            }

            @Override
            public void hide() {
                events.add("hide");
            }

            @Override
            public void showWarning(String text) {
                events.add("warning:" + text);
            }

            @Override
            public void showInformation(String text) {
                events.add("information:" + text);
            }
        });
        flow.onOpened();
    }

    @Test
    void invalidInputShowsTheErrorAndCallsNothing() {
        flow.start("zoo zoo", PASSWORD, PASSWORD);

        assertTrue(calls.isEmpty());
        assertEquals(List.of("error:" + Res.get("wallet.restore.error.seedWords")), events);
    }

    @Test
    void aSecondStartWhileARestoreRunsSendsNothing() {
        flow.start(WORDS, PASSWORD, PASSWORD);
        flow.start(WORDS, PASSWORD, PASSWORD);

        assertEquals(1, calls.size());
        assertEquals(List.of("error:", "busy:true"), events);
    }

    @Test
    void aFailureWhileTheFormIsOpenIsShownInTheFormAndAllowsANewStart() {
        flow.start(WORDS, PASSWORD, PASSWORD);
        events.clear();

        calls.get(0).completeExceptionally(refused());

        assertEquals(List.of("busy:false", "error:" + Res.get("wallet.restore.error.refused")), events);
        flow.start(WORDS, PASSWORD, PASSWORD);
        assertEquals(2, calls.size());
    }

    @Test
    void aFailureAfterTheCloseIsAWarningOfItsOwn() {
        flow.start(WORDS, PASSWORD, PASSWORD);
        flow.onClosed();
        events.clear();

        calls.get(0).completeExceptionally(maybeApplied());

        assertEquals(List.of("busy:false", "warning:" + Res.get("wallet.restore.error.afterClose.outcomeUnknown")),
                events);
        assertEquals(0, restored.get());
    }

    @Test
    void aSuccessWhileTheFormIsOpenHidesAndClearsItOnce() {
        flow.start(WORDS, PASSWORD, PASSWORD);
        events.clear();

        calls.get(0).complete(new WalletService.RestoreResult(true));

        assertEquals(List.of("busy:false", "hide", "clear", "information:" + Res.get("wallet.restore.success")),
                events);
        assertEquals(1, restored.get());
    }

    @Test
    void aSuccessAfterTheCloseDoesNotHideTheFormAgain() {
        flow.start(WORDS, PASSWORD, PASSWORD);
        flow.onClosed();
        events.clear();

        calls.get(0).complete(new WalletService.RestoreResult(true));

        assertFalse(events.contains("hide"));
        assertFalse(events.contains("clear"));
        assertEquals(List.of("busy:false", "information:" + Res.get("wallet.restore.success")), events);
        assertEquals(1, restored.get());
    }

    @Test
    void closingTheFormClearsItsInput() {
        flow.onClosed();

        assertEquals(List.of("clear"), events);
    }

    private static WalletException refused() {
        return new WalletException(WalletException.Reason.INVALID_REQUEST, "refused", Optional.empty(), null);
    }

    private static WalletException maybeApplied() {
        return new WalletException(WalletException.Reason.DAEMON_ERROR, "internal", Optional.empty(), null,
                Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED));
    }
}
