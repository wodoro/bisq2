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

/**
 * The wallet has not reported its completed sync, so a step which would sign the DepositTx from it does not write the
 * deposit signing marker and does not call SignDepositTx (step-failures.md rule 16). Its earlier calls, such as
 * GetPartialSignatures of the maker, musigd answers again from its stored response, so the step can run again after
 * the sync.
 */
public final class MuSigWalletNotSyncedException extends RuntimeException {
    public MuSigWalletNotSyncedException(String message) {
        super(message);
    }
}
