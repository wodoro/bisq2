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

import bisq.offer.Direction;
import bisq.offer.options.CollateralOption;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigTakerFundingTest {
    private static final long AMOUNT = 1_000_000;
    // The Redirect reserve for 5 receivers at a prepared rate of 2,500 sat/kwu (bisq-musig fees.rs)
    private static final long RESERVE = 24_725;

    // The maker sells, so the taker is the buyer: the buyer deposit and the taker fee
    @Test
    void aBuyingTakerCommitsTheBuyerDepositAndItsFee() {
        MuSigOffer offer = offer(Direction.SELL);

        long required = MuSigTakerFunding.requiredSats(offer, AMOUNT);

        long expected = MuSigSecurityDeposits.compute(offer, AMOUNT).getBuyerSecurityDeposit()
                + MuSigTradeFee.compute(offer, AMOUNT).getFee(false);
        assertThat(required).isEqualTo(expected).isEqualTo(250_000 + MuSigTradeFee.compute(offer, AMOUNT).getFee(false));
    }

    // The maker buys, so the taker is the seller: the seller deposit, its fee and the trade amount
    @Test
    void aSellingTakerAlsoCommitsTheTradeAmount() {
        MuSigOffer offer = offer(Direction.BUY);

        long required = MuSigTakerFunding.requiredSats(offer, AMOUNT);

        assertThat(required).isEqualTo(300_000 + MuSigTradeFee.compute(offer, AMOUNT).getFee(false) + AMOUNT);
    }

    @Test
    void theBalanceMustCoverTheRequiredAmount() {
        assertThat(MuSigTakerFunding.isAffordable(1_000, 1_001)).isFalse();
        assertThat(MuSigTakerFunding.isAffordable(1_001, 1_001)).isTrue();
        assertThat(MuSigTakerFunding.isAffordable(1_002, 1_001)).isTrue();
        assertThat(MuSigTakerFunding.isAffordable(0, 1)).isFalse();
    }

    // A selling taker of 1,000,000 sats with a 30 % seller deposit and its fee
    @Test
    void theCheckRefusesEachCaseOfTheController() {
        MuSigOffer offer = offer(Direction.BUY);
        long required = MuSigTakerFunding.requiredSats(offer, AMOUNT) + RESERVE;

        assertThat(MuSigTakerFunding.check(false, Optional.of(required), false, offer, AMOUNT, RESERVE).refusal())
                .isEqualTo(MuSigTakerFunding.Refusal.WALLET_NOT_READY);
        assertThat(MuSigTakerFunding.check(true, Optional.empty(), false, offer, AMOUNT, RESERVE).refusal())
                .isEqualTo(MuSigTakerFunding.Refusal.WALLET_NOT_READY);
        assertThat(MuSigTakerFunding.check(true, Optional.of(required), false, offer, AMOUNT, RESERVE))
                .isEqualTo(new MuSigTakerFunding.Check(MuSigTakerFunding.Refusal.NONE, required));
        assertThat(MuSigTakerFunding.check(true, Optional.of(required - 1), false, offer, AMOUNT, RESERVE))
                .isEqualTo(new MuSigTakerFunding.Check(MuSigTakerFunding.Refusal.INSUFFICIENT_FUNDS, required));
        assertThat(MuSigTakerFunding.check(true, Optional.of(required - 1), true, offer, AMOUNT, RESERVE))
                .isEqualTo(new MuSigTakerFunding.Check(MuSigTakerFunding.Refusal.WALLET_SYNCING, required));
        // BI-24: a syncing wallet is refused also with enough funds, as it may count a coin which is spent already
        assertThat(MuSigTakerFunding.check(true, Optional.of(required), true, offer, AMOUNT, RESERVE))
                .isEqualTo(new MuSigTakerFunding.Check(MuSigTakerFunding.Refusal.WALLET_SYNCING, required));
    }

    // BT-55: a wallet which holds the commitment but not the Redirect reserve cannot fund the take, as musigd refuses
    // the setup at GetNonceShares
    @Test
    void theCheckCountsTheRedirectReserve() {
        MuSigOffer offer = offer(Direction.SELL);
        long commitment = MuSigTakerFunding.requiredSats(offer, AMOUNT);

        assertThat(MuSigTakerFunding.check(true, Optional.of(commitment), false, offer, AMOUNT, RESERVE))
                .isEqualTo(new MuSigTakerFunding.Check(MuSigTakerFunding.Refusal.INSUFFICIENT_FUNDS,
                        commitment + RESERVE));
        assertThat(MuSigTakerFunding.check(true, Optional.of(commitment + RESERVE), false, offer, AMOUNT, RESERVE)
                .refusal()).isEqualTo(MuSigTakerFunding.Refusal.NONE);
        assertThat(MuSigTakerFunding.check(true, Optional.of(Long.MAX_VALUE), false, offer, AMOUNT, Long.MAX_VALUE)
                .refusal()).isEqualTo(MuSigTakerFunding.Refusal.AMOUNT_INVALID);
    }

    // The maker's commitment: the maker sells, so it commits the seller deposit, its fee and the trade amount; the
    // maker buys, so it commits the buyer deposit and its fee
    @Test
    void theMakersCommitmentIsItsDepositItsFeeAndTheAmountWhenItSells() {
        MuSigOffer selling = offer(Direction.SELL);
        MuSigOffer buying = offer(Direction.BUY);

        assertThat(MuSigTakerFunding.committedSats(selling, AMOUNT, true))
                .isEqualTo(300_000 + MuSigTradeFee.compute(selling, AMOUNT).getFee(true) + AMOUNT);
        assertThat(MuSigTakerFunding.committedSats(buying, AMOUNT, true))
                .isEqualTo(250_000 + MuSigTradeFee.compute(buying, AMOUNT).getFee(true));
        assertThat(MuSigTakerFunding.committedSats(selling, AMOUNT, false))
                .isEqualTo(MuSigTakerFunding.requiredSats(selling, AMOUNT));
    }

    @Test
    void anAmountWhoseFundsCannotBeComputedIsRefused() {
        MuSigOffer offer = offer(Direction.BUY);

        assertThat(MuSigTakerFunding.check(true, Optional.of(Long.MAX_VALUE), false, offer, Long.MAX_VALUE, RESERVE).refusal())
                .isEqualTo(MuSigTakerFunding.Refusal.AMOUNT_INVALID);
        assertThat(MuSigTakerFunding.check(true, Optional.of(Long.MAX_VALUE), false, offer, -1, RESERVE).refusal())
                .isEqualTo(MuSigTakerFunding.Refusal.AMOUNT_INVALID);
    }

    private static MuSigOffer offer(Direction makersDirection) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.30)));
        when(offer.getDirection()).thenReturn(makersDirection);
        return offer;
    }
}
