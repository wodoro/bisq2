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
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * Why bisq2 could not start musigd, or why musigd stopped (ADR-0009 D8). Each reason has a message for the user.
 */
@Getter
public final class MusigdLaunchException extends Exception {
    public enum Reason {
        // The exit codes of bisq-musig rpc/README.md
        EXITED_CLEANLY(0),
        FAILED(1),
        DATA_FORMAT_REFUSED(65),
        DATA_DIR_IN_USE(75),
        CONFIGURATION_ERROR(78),
        UNKNOWN_EXIT_CODE(-1),
        // Failures before musigd runs or reports its cookie
        INVALID_CONFIG(-1),
        NOT_STARTED(-1),
        NO_COOKIE(-1),
        COOKIE_REJECTED(-1),
        // A wallet off regtest without a wallet peer, which musigd refuses with 78
        NO_WALLET_PEER(-1);

        private final int exitCode;

        Reason(int exitCode) {
            this.exitCode = exitCode;
        }

        public static Reason fromExitCode(int exitCode) {
            return Arrays.stream(values())
                    .filter(reason -> reason.exitCode >= 0 && reason.exitCode == exitCode)
                    .findFirst()
                    .orElse(UNKNOWN_EXIT_CODE);
        }

        // A restart can help after these; the others need the user or a developer
        public boolean isRetryable() {
            return this == FAILED || this == NO_COOKIE || this == UNKNOWN_EXIT_CODE;
        }

        String getI18nKey() {
            return "wallet.musigd.launch." + switch (this) {
                case EXITED_CLEANLY -> "exitedCleanly";
                case FAILED -> "failed";
                case DATA_FORMAT_REFUSED -> "dataFormatRefused";
                case DATA_DIR_IN_USE -> "dataDirInUse";
                case CONFIGURATION_ERROR -> "configurationError";
                case UNKNOWN_EXIT_CODE -> "unknownExitCode";
                case INVALID_CONFIG -> "invalidConfig";
                case NOT_STARTED -> "notStarted";
                case NO_COOKIE -> "noCookie";
                case COOKIE_REJECTED -> "cookieRejected";
                case NO_WALLET_PEER -> "noWalletPeer";
            };
        }
    }

    private final Reason reason;
    private final Optional<Integer> exitCode;

    public MusigdLaunchException(Reason reason, String message) {
        this(reason, Optional.empty(), message, null);
    }

    public MusigdLaunchException(Reason reason, Optional<Integer> exitCode, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.exitCode = exitCode;
    }

    static MusigdLaunchException ofExitCode(int exitCode) {
        Reason reason = Reason.fromExitCode(exitCode);
        return new MusigdLaunchException(reason, Optional.of(exitCode),
                "musigd exited with code " + exitCode + " (" + reason + ")", null);
    }

    /**
     * The text for the user. It names the exit code where there is one, never a path, a token or a password.
     */
    public String toUserMessage() {
        return Res.get(reason.getI18nKey(), exitCode.map(String::valueOf).orElse("-"));
    }
}
