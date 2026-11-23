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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.review;

import bisq.common.monetary.Coin;
import bisq.i18n.Res;
import bisq.offer.amount.OfferAmountFormatter;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTakerFunding;

import java.util.Optional;

/**
 * The sentence of the take review which names what the taker locks in the multisig escrow until the trade ends. The
 * amounts come from MuSigTakerFunding.escrow, the rule of the wallet funds check, so the sentence and the check agree.
 */
final class MuSigEscrowNotice {
    private MuSigEscrowNotice() {
    }

    /**
     * @param btcSideAmount the Bitcoin amount of the trade in sats
     * @return empty for an amount whose escrow cannot be computed; the take is refused for it later
     */
    static Optional<String> find(MuSigOffer offer, long btcSideAmount) {
        MuSigTakerFunding.Escrow escrow;
        try {
            escrow = MuSigTakerFunding.escrow(offer, btcSideAmount);
            if (!escrow.sellsBitcoin()) {
                return Optional.of(Res.get("muSig.offer.taker.review.escrowNotice.buyer"));
            }
            String total = OfferAmountFormatter.formatDepositAmountAsBTC(Coin.asBtcFromValue(escrow.totalSats()));
            return Optional.of(Res.get("muSig.offer.taker.review.escrowNotice.seller", total));
        } catch (IllegalArgumentException | ArithmeticException e) {
            return Optional.empty();
        }
    }
}
