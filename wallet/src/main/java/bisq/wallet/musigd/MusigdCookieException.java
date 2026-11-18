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

import lombok.Getter;

// Also the reason why a valid cookie does not lead to a usable daemon (GetInfo check of MusigdChannel)
@Getter
public final class MusigdCookieException extends Exception {
    public enum Reason {
        MISSING,
        NOT_A_REGULAR_FILE,
        INSECURE_PERMISSIONS,
        WRONG_OWNER,
        MALFORMED,
        UNREADABLE,
        // The cookie is valid, but no daemon answered GetInfo at its port
        NO_DAEMON,
        // The daemon at the cookie's port has another instance id: another run answers at the port of an old cookie
        INSTANCE_MISMATCH,
        API_VERSION_UNSUPPORTED
    }

    private final Reason reason;

    // The message never holds the cookie content, as that contains the token
    public MusigdCookieException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public MusigdCookieException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }
}
