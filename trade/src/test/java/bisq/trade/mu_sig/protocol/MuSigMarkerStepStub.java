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

import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import org.mockito.invocation.InvocationOnMock;

/**
 * The marker step of message C for tests which mock the trade service, as
 * MuSigTradeService.persistDepositSigningMarker(MuSigTrade, MuSigStepGuard, Runnable) does it: the write-ahead and the
 * marker in one action of the guard. Without the wallet sync gate and the write of the store. A stub which leaves out
 * the write-ahead shows another event queue than production has from the marker on.
 */
final class MuSigMarkerStepStub {
    private MuSigMarkerStepStub() {
    }

    static void writeAheadAndSetMarker(InvocationOnMock invocation) {
        MuSigTrade trade = invocation.getArgument(0);
        MuSigStepGuard guard = invocation.getArgument(1);
        Runnable writeAhead = invocation.getArgument(2);
        if (!guard.runIfCurrent(() -> {
            writeAhead.run();
            trade.markDepositSigningStarted(1);
        })) {
            throw new IllegalStateException("The step is not current anymore");
        }
    }
}
