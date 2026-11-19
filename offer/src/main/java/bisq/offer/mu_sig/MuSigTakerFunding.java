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

package bisq.offer.mu_sig;

import java.util.Optional;

/**
 * The Bitcoin which a taker commits to the DepositTx (take-offer.md, wallet affordability check): the taker's
 * security deposit and trade fee, and the trade amount when the taker is the Bitcoin seller. The mining fee of the
 * DepositTx is not part of it: its size depends on the coins which musigd selects, and musigd refuses a deposit which
 * the wallet cannot pay.
 */
public final class MuSigTakerFunding {
    public enum Refusal {
        NONE,
        WALLET_NOT_READY,
        AMOUNT_INVALID,
        // The wallet still scans the chain, so its balance can grow and a coin it holds may be spent already
        WALLET_SYNCING,
        INSUFFICIENT_FUNDS
    }

    /**
     * @param requiredSats 0 if the refusal is WALLET_NOT_READY or AMOUNT_INVALID
     */
    public record Check(Refusal refusal, long requiredSats) {
    }

    private MuSigTakerFunding() {
    }

    /**
     * The affordability check of a take offer (take-offer.md).
     *
     * @param spendableSats empty while the wallet has not reported a balance
     * @param walletSyncing  true unless the wallet reported that it completed its sync (WalletService.getWalletSynced)
     */
    public static Check check(boolean walletOpen,
                              Optional<Long> spendableSats,
                              boolean walletSyncing,
                              MuSigOffer offer,
                              long btcSideAmount) {
        if (!walletOpen || spendableSats.isEmpty()) {
            return new Check(Refusal.WALLET_NOT_READY, 0);
        }
        long required;
        try {
            required = requiredSats(offer, btcSideAmount);
        } catch (IllegalArgumentException | ArithmeticException e) {
            return new Check(Refusal.AMOUNT_INVALID, 0);
        }
        // A wallet which has not scanned the chain to its end may still count a coin which a later block spent. musigd
        // would fund the deposit with it, and the DepositTx could never confirm.
        if (walletSyncing) {
            return new Check(Refusal.WALLET_SYNCING, required);
        }
        if (isAffordable(spendableSats.get(), required)) {
            return new Check(Refusal.NONE, required);
        }
        return new Check(Refusal.INSUFFICIENT_FUNDS, required);
    }

    /**
     * @param btcSideAmount the Bitcoin amount of the trade in sats
     * @throws IllegalArgumentException as MuSigSecurityDeposits.compute and MuSigTradeFee.compute
     */
    public static long requiredSats(MuSigOffer offer, long btcSideAmount) {
        MuSigSecurityDeposits deposits = MuSigSecurityDeposits.compute(offer, btcSideAmount);
        long takerFee = MuSigTradeFee.compute(offer, btcSideAmount).getFee(false);
        // The offer direction is the maker's, from the Bitcoin side
        boolean takerIsBuyer = !offer.getDirection().isBuy();
        long deposit = takerIsBuyer ? deposits.getBuyerSecurityDeposit() : deposits.getSellerSecurityDeposit();
        long required = Math.addExact(deposit, takerFee);
        return takerIsBuyer ? required : Math.addExact(required, btcSideAmount);
    }

    public static boolean isAffordable(long spendableSats, long requiredSats) {
        return spendableSats >= requiredSats;
    }
}
