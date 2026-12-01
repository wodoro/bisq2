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

package bisq.support.arbitration.mu_sig;

import bisq.common.util.MathUtils;
import bisq.common.util.StringUtils;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public final class MuSigArbitrationPayoutResolver {
    public record PayoutContext(long tradeAmount, long buyerSecurityDeposit, long sellerSecurityDeposit,
                                long totalPayoutAmount) {
    }

    public record PayoutAmounts(long buyerAmountAsSats, long sellerAmountAsSats) {
    }

    public static Optional<PayoutContext> createPayoutContext(MuSigContract contract) {
        MuSigSecurityDeposits securityDeposits;
        try {
            securityDeposits = contract.getSecurityDeposits();
        } catch (IllegalArgumentException e) {
            // Create and take refuse such an offer, but a dispute request carries a contract the policy did not check.
            log.warn("No payout context for the MuSig contract of offer {}: {}",
                    StringUtils.sanitizeForLog(contract.getOffer().getId()), e.getMessage());
            return Optional.empty();
        }

        long tradeAmount = contract.getCheckedBtcSideAmount();
        long buyerSecurityDeposit = securityDeposits.getBuyerSecurityDeposit();
        long sellerSecurityDeposit = securityDeposits.getSellerSecurityDeposit();
        long totalPayoutAmount = tradeAmount + buyerSecurityDeposit + sellerSecurityDeposit;
        return Optional.of(new PayoutContext(
                tradeAmount,
                buyerSecurityDeposit,
                sellerSecurityDeposit,
                totalPayoutAmount));
    }

    public static Optional<PayoutAmounts> calculateForType(ArbitrationPayoutDistributionType payoutDistributionType,
                                                           PayoutContext context) {
        return switch (payoutDistributionType) {
            case CUSTOM_PAYOUT -> Optional.empty();
            case BUYER_GETS_TRADE_AMOUNT -> Optional.of(new PayoutAmounts(
                    context.tradeAmount() + context.buyerSecurityDeposit(),
                    0));
            case SELLER_GETS_TRADE_AMOUNT -> Optional.of(new PayoutAmounts(
                    0,
                    context.tradeAmount() + context.sellerSecurityDeposit()));
        };
    }

    public static Optional<PayoutAmounts> resolveCustomPayout(PayoutContext context,
                                                              Optional<Long> buyerPayoutAmountAsSats,
                                                              Optional<Long> sellerPayoutAmountAsSats,
                                                              boolean buyerFieldEdited) {
        if (buyerPayoutAmountAsSats.isEmpty() || sellerPayoutAmountAsSats.isEmpty()) {
            return Optional.empty();
        }

        long buyerAmountAsSats = MathUtils.bounded(0, context.totalPayoutAmount(), buyerPayoutAmountAsSats.get());
        long sellerAmountAsSats = MathUtils.bounded(0, context.totalPayoutAmount(), sellerPayoutAmountAsSats.get());
        long excessAmount = buyerAmountAsSats + sellerAmountAsSats - context.totalPayoutAmount();
        if (excessAmount > 0) {
            if (buyerFieldEdited) {
                sellerAmountAsSats = Math.max(0, sellerAmountAsSats - excessAmount);
            } else {
                buyerAmountAsSats = Math.max(0, buyerAmountAsSats - excessAmount);
            }
        }
        return Optional.of(new PayoutAmounts(buyerAmountAsSats, sellerAmountAsSats));
    }

    /**
     * The check of the arbitrator's close, for a trader which receives the result (INV-0006-14). Untrusted
     * input: any failure is a false. A result may pay less than the pot, never more (bisq-musig ADR-0006 D10).
     */
    public static boolean hasValidPayouts(MuSigContract contract, MuSigArbitrationResult result) {
        try {
            return createPayoutContext(contract)
                    .map(context -> {
                        checkPayoutAmounts(result.getArbitrationPayoutDistributionType(), context,
                                result.getBuyerPayoutAmount(), result.getSellerPayoutAmount());
                        return true;
                    })
                    .orElse(false);
        } catch (RuntimeException e) {
            log.warn("MuSigArbitrationResult has invalid payouts: {}", e.getMessage());
            return false;
        }
    }

    public static void checkPayoutAmounts(ArbitrationPayoutDistributionType payoutDistributionType,
                                          PayoutContext context,
                                          long buyerPayoutAmountAsSats,
                                          long sellerPayoutAmountAsSats) {
        checkArgument(buyerPayoutAmountAsSats >= 0, "buyerPayoutAmountAsSats must not be negative");
        checkArgument(sellerPayoutAmountAsSats >= 0, "sellerPayoutAmountAsSats must not be negative");

        if (payoutDistributionType == ArbitrationPayoutDistributionType.CUSTOM_PAYOUT) {
            checkArgument(buyerPayoutAmountAsSats <= context.totalPayoutAmount() &&
                            sellerPayoutAmountAsSats <= context.totalPayoutAmount() - buyerPayoutAmountAsSats,
                    "Custom payout amounts must not exceed totalPayoutAmount");
            return;
        }

        PayoutAmounts expectedPayoutAmounts = calculateForType(payoutDistributionType, context).orElseThrow();
        checkArgument(buyerPayoutAmountAsSats == expectedPayoutAmounts.buyerAmountAsSats() &&
                        sellerPayoutAmountAsSats == expectedPayoutAmounts.sellerAmountAsSats(),
                "Payout amounts do not match arbitrationPayoutDistributionType");
    }
}
