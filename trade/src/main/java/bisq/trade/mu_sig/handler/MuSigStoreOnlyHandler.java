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

package bisq.trade.mu_sig.handler;

/**
 * A handler of a peer's trade message which only checks and stores data: it calls no daemon, moves no state, applies
 * no queued event and sends no trade message, so its transition is internal. It may post the usual trade log line to
 * the chat of the trade, as the two handlers of the late account data do. A trade restriction lets it run, as the
 * money steps which use the stored data stay held (docs/specifications/trade/trade-restrictions.md rule 1a). Only the
 * handlers which that rule names carry it: the late account data of each trader and the two settlement messages.
 * <p>
 * The test of the marker checks the class of each marked handler (not a daemon step, not a sender of trade messages)
 * and that its transitions are internal. It cannot show that the handler calls no daemon: the handler of the taker's
 * late account data at the maker inherits the musigd stub from its base class and leaves it unused, as its process
 * and commit do not call the base class. So the review of a change to a marked handler checks it for daemon calls.
 */
public interface MuSigStoreOnlyHandler {
}
