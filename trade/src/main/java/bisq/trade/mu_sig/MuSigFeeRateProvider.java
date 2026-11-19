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

import com.google.common.annotations.VisibleForTesting;

import static com.google.common.base.Preconditions.checkArgument;

// The constant rates of a trade set up before the fee rate agreement (MuSigTrade.getFeeRates), and the early filter of
// the pre-take SwapTx coverage checks. A setup step uses the rates agreed in messages A and B instead
// (docs/specifications/trade/mu-sig/fee-rate-agreement.md)
public class MuSigFeeRateProvider {
    public static final long DEFAULT_OPTIMAL_SAT_PER_V_BYTE = 10;

    private static long optimalSatPerVByte = DEFAULT_OPTIMAL_SAT_PER_V_BYTE;

    // Changing it would change the rates of every stored trade without agreement, so it stays a test hook
    @VisibleForTesting
    static void setOptimalSatPerVByte(long optimalSatPerVByte) {
        checkArgument(optimalSatPerVByte >= 1);
        checkArgument(optimalSatPerVByte <= 1000); // Just some sanity check. Maybe we let user set max fee rate in settings.
        MuSigFeeRateProvider.optimalSatPerVByte = optimalSatPerVByte;
    }

    public static long getDepositTxFeeRate() {
        return 300 * optimalSatPerVByte; // convert to sat per kwu, plus 20% extra
    }

    public static long getPreparedTxFeeRate() {
        return 250 * optimalSatPerVByte; // convert to sat per kwu
    }
}
