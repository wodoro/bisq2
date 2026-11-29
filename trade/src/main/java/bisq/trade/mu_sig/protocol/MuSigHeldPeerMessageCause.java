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

package bisq.trade.mu_sig.protocol;

/**
 * Why a message of the peer waits in the event queue of a committed trade beyond the order of the protocol
 * (docs/specifications/trade/trade-restrictions.md rule 1c).
 */
public enum MuSigHeldPeerMessageCause {
    // A halt of trading, or a minimum version which this version does not reach (rule 1a)
    RESTRICTION,
    // A ban of the peer (queued-trade-messages.md rule 4b). A message which a ban and a restriction both hold runs
    // when both have ended, and the ban is the one which may not end
    BAN
}
