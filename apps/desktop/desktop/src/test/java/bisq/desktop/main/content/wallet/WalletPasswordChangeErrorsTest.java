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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;

// password-protection.md, Change of the wallet password, rules 3 and 4
class WalletPasswordChangeErrorsTest {
    // Without an outcome stated by the daemon, these may hide a change which the daemon made
    private static final Set<WalletException.Reason> UNKNOWN_WITHOUT_OUTCOME = EnumSet.of(
            WalletException.Reason.DAEMON_UNAVAILABLE,
            WalletException.Reason.CALL_TIMED_OUT,
            WalletException.Reason.DAEMON_ERROR);

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @ParameterizedTest
    @EnumSource(WalletException.Reason.class)
    void everyReasonWithoutAStatedOutcomeIsEitherUnknownOrNothingChanged(WalletException.Reason reason) {
        WalletException failure = new WalletException(reason, "failed", Optional.empty(), null);
        String message = WalletPasswordChangeErrors.toMessage(new CompletionException(failure));

        if (UNKNOWN_WITHOUT_OUTCOME.contains(reason)) {
            assertThat(WalletPasswordChangeErrors.isOutcomeUnknown(failure)).isTrue();
            assertThat(message).isEqualTo(Res.get("wallet.settings.password.error.outcomeUnknown"));
        } else {
            assertThat(WalletPasswordChangeErrors.isOutcomeUnknown(failure)).isFalse();
            assertThat(message).isNotEqualTo(Res.get("wallet.settings.password.error.outcomeUnknown"));
            assertThat(message).as(reason.name()).contains("Nothing was changed");
        }
    }

    @Test
    void theNothingChangedTextsOfTheIdentifiedRefusals() {
        assertThat(messageOf(WalletException.Reason.WRONG_PASSWORD, Optional.empty()))
                .isEqualTo(Res.get("wallet.settings.password.error.wrongPassword"));
        assertThat(messageOf(WalletException.Reason.INVALID_REQUEST, Optional.empty()))
                .isEqualTo(Res.get("wallet.settings.password.error.invalid"));
        assertThat(messageOf(WalletException.Reason.WALLET_NOT_OPEN, Optional.empty()))
                .isEqualTo(Res.get("wallet.settings.password.error.walletNotOpen"));
        assertThat(messageOf(WalletException.Reason.UNSUPPORTED_CALL, Optional.empty()))
                .isEqualTo(Res.get("wallet.settings.password.error.unsupported"));
        assertThat(messageOf(WalletException.Reason.CLIENT_NOT_READY, Optional.empty()))
                .isEqualTo(Res.get("wallet.settings.password.error.daemonUnavailable"));
    }

    @Test
    void anUnavailableDaemonOrATimeoutWithoutAStatedOutcomeNeverSaysNothingChanged() {
        for (WalletException.Reason reason : Set.of(WalletException.Reason.DAEMON_UNAVAILABLE,
                WalletException.Reason.CALL_TIMED_OUT)) {
            assertThat(messageOf(reason, Optional.empty())).doesNotContain("Nothing was changed");
        }
    }

    // STORE_LOCKED and SHUTTING_DOWN map to DAEMON_UNAVAILABLE; the daemon stated that nothing was applied
    @Test
    void aDaemonStatedNotAppliedOutcomeSaysNothingChangedAlsoForAnUnavailableDaemon() {
        for (MusigdOutcome outcome : Set.of(MusigdOutcome.NOT_APPLIED_RETRYABLE, MusigdOutcome.NOT_APPLIED_PERMANENT)) {
            assertThat(messageOf(WalletException.Reason.DAEMON_UNAVAILABLE, Optional.of(outcome)))
                    .isEqualTo(Res.get("wallet.settings.password.error.daemonUnavailable"));
            assertThat(messageOf(WalletException.Reason.DAEMON_ERROR, Optional.of(outcome)))
                    .isEqualTo(Res.get("wallet.settings.password.error.notChanged"));
        }
    }

    @Test
    void aStatedMaybeAppliedOutcomeOverridesAKnownLookingReason() {
        WalletException failure = failure(WalletException.Reason.WRONG_PASSWORD, Optional.of(MusigdOutcome.MAYBE_APPLIED));

        assertThat(WalletPasswordChangeErrors.toMessage(failure))
                .isEqualTo(Res.get("wallet.settings.password.error.outcomeUnknown"));
        assertThat(WalletPasswordChangeErrors.isWrongPassword(failure)).isFalse();
    }

    @Test
    void onlyAKnownWrongPasswordIsAWrongPassword() {
        assertThat(WalletPasswordChangeErrors.isWrongPassword(
                failure(WalletException.Reason.WRONG_PASSWORD, Optional.empty()))).isTrue();
        assertThat(WalletPasswordChangeErrors.isWrongPassword(
                failure(WalletException.Reason.INVALID_REQUEST, Optional.empty()))).isFalse();
    }

    private static String messageOf(WalletException.Reason reason, Optional<MusigdOutcome> outcome) {
        return WalletPasswordChangeErrors.toMessage(failure(reason, outcome));
    }

    private static WalletException failure(WalletException.Reason reason, Optional<MusigdOutcome> outcome) {
        return new WalletException(reason, "failed", Optional.empty(), null, Optional.empty(), outcome);
    }
}
