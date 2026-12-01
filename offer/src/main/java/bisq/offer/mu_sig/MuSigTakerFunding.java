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
 * The wallet funds which a taker needs for a take (take-offer.md, wallet affordability check): what it commits to the
 * DepositTx (its security deposit and trade fee, and the trade amount when it is the Bitcoin seller) and its Redirect
 * reserve, which the DepositTx creates in the own wallet and which stays held until the trade ends (bisq-musig ADR-0003
 * D4 (e)). The mining fee of the DepositTx is not part of it: its size depends on the coins which musigd selects, and
 * musigd refuses a deposit which the wallet cannot pay. The offer module does not know the reserve; the caller passes
 * it.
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
     * @param requiredSats the commitment and the reserve; 0 if the refusal is WALLET_NOT_READY or AMOUNT_INVALID
     */
    public record Check(Refusal refusal, long requiredSats) {
    }

    /**
     * What a trader locks in the multisig escrow of the DepositTx until the trade ends: its security deposit, and the
     * trade amount when it sells Bitcoin. Its trade fee goes to the DepositTx too but is not returned.
     *
     * @param tradeAmountSats 0 unless the trader sells Bitcoin
     */
    public record Escrow(long depositSats, long tradeAmountSats, boolean sellsBitcoin) {
        public long totalSats() {
            return Math.addExact(depositSats, tradeAmountSats);
        }
    }

    private MuSigTakerFunding() {
    }

    /**
     * The affordability check of a take offer (take-offer.md).
     *
     * @param spendableSats       empty while the wallet has not reported a balance
     * @param walletSyncing       true unless the wallet reported that it completed its sync
     *                            (WalletService.getWalletSynced)
     * @param redirectReserveSats the taker's Redirect reserve, or a lower bound of it
     */
    public static Check check(boolean walletOpen,
                              Optional<Long> spendableSats,
                              boolean walletSyncing,
                              MuSigOffer offer,
                              long btcSideAmount,
                              long redirectReserveSats) {
        if (!walletOpen || spendableSats.isEmpty()) {
            return new Check(Refusal.WALLET_NOT_READY, 0);
        }
        long required;
        try {
            required = Math.addExact(requiredSats(offer, btcSideAmount), redirectReserveSats);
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
     * What the taker commits to the DepositTx, without the reserve.
     *
     * @param btcSideAmount the Bitcoin amount of the trade in sats
     * @throws IllegalArgumentException as MuSigSecurityDeposits.compute and MuSigTradeFee.compute
     */
    public static long requiredSats(MuSigOffer offer, long btcSideAmount) {
        return committedSats(offer, btcSideAmount, false);
    }

    /**
     * What a trader commits to the DepositTx: its security deposit and trade fee, and the trade amount when it is the
     * Bitcoin seller. The maker checks its own commitment when it admits a take offer request (take-offer-request-
     * validation.md).
     *
     * @param btcSideAmount the Bitcoin amount of the trade in sats
     * @throws IllegalArgumentException as MuSigSecurityDeposits.compute and MuSigTradeFee.compute
     */
    public static long committedSats(MuSigOffer offer, long btcSideAmount, boolean isMaker) {
        long fee = MuSigTradeFee.compute(offer, btcSideAmount).getFee(isMaker);
        return Math.addExact(escrow(offer, btcSideAmount, isMaker).totalSats(), fee);
    }

    /**
     * What the taker locks in the escrow (take-offer.md, Review).
     *
     * @param btcSideAmount the Bitcoin amount of the trade in sats
     * @throws IllegalArgumentException as MuSigSecurityDeposits.compute
     */
    public static Escrow escrow(MuSigOffer offer, long btcSideAmount) {
        return escrow(offer, btcSideAmount, false);
    }

    private static Escrow escrow(MuSigOffer offer, long btcSideAmount, boolean isMaker) {
        MuSigSecurityDeposits deposits = MuSigSecurityDeposits.compute(offer, btcSideAmount);
        // The offer direction is the maker's, from the Bitcoin side
        boolean isBuyer = offer.getDirection().isBuy() == isMaker;
        return isBuyer
                ? new Escrow(deposits.getBuyerSecurityDeposit(), 0, false)
                : new Escrow(deposits.getSellerSecurityDeposit(), btcSideAmount, true);
    }

    public static boolean isAffordable(long spendableSats, long requiredSats) {
        return spendableSats >= requiredSats;
    }
}
