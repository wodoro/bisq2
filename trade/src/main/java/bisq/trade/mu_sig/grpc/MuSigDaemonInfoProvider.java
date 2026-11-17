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

package bisq.trade.mu_sig.grpc;

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.trade.mu_sig.protocol.MuSigProtocol;

import java.util.Optional;

/**
 * The one source of the musigd info for this node: the activation gate, the dev shortcuts and the trade network read
 * it here (ADR-0008 D5).
 */
public class MuSigDaemonInfoProvider {
    /**
     * @return the daemon info, empty while the daemon is unknown
     */
    public Optional<MuSigDaemonInfo> findDaemonInfo() {
        // TODO Answer from musigd GetInfo once the daemon has it (ADR-0009 D5, bisq-musig WP-07), and evaluate the
        //  gate again when the answer or the instance changes.
        return MuSigDaemonInfo.untilReported(MuSigProtocol.VERSION);
    }

    public BitcoinNetwork getTradeNetwork() {
        return MuSigDaemonInfo.tradeNetwork(findDaemonInfo());
    }
}
