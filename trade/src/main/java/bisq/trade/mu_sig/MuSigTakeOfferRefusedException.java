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

package bisq.trade.mu_sig;

import lombok.Getter;

/**
 * The taker's node refuses to take a MuSig offer before any trade, key or message exists.
 */
@Getter
public class MuSigTakeOfferRefusedException extends RuntimeException {
    public enum Reason {
        // No usable oracle burningman list (bisq-musig ADR-0007 D4); there is no fallback receiver.
        NO_BURNINGMAN_SNAPSHOT,
        // The buyer fee leaves no trade amount above dust, or the prepared fee rate is too high for
        // the seller deposit (ADR-0007 D2, ADR-0008 D2).
        TRADE_AMOUNTS_NOT_SUPPORTED,
        // The offer is of another trade protocol version than this node runs (ADR-0008 D5).
        PROTOCOL_VERSION_NOT_SUPPORTED,
        // The wallet has not reported a completed sync, so it could fund the deposit with a spent coin.
        WALLET_NOT_SYNCED,
        // The account payload carries a secret which must not go to the peer, such as a Monero private view key
        // (AccountUtils.canShareWithPeer)
        ACCOUNT_SECRET_NOT_SHAREABLE
    }

    private final Reason reason;

    public MuSigTakeOfferRefusedException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public MuSigTakeOfferRefusedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
