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

import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.protobuf.CustomPayoutPreview;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// bisq-musig ADR-0006 D2: the pot before SignCustomPayoutTx, split and fee bound after it
class MuSigCustomPayoutValidationTest {
    // 10 sat/vB: the largest custom payout pays 2955 sat
    private static final long FEE_RATE = 2_500;
    private MuSigContract contract;
    private long pot;
    private long buyerGross;
    private long sellerGross;
    private MuSigMediationResult result;

    @BeforeEach
    void setUp() {
        contract = MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true).getContract();
        MuSigSecurityDeposits deposits = contract.getSecurityDeposits();
        pot = 100_000 + deposits.getBuyerSecurityDeposit() + deposits.getSellerSecurityDeposit();
        sellerGross = 40_000;
        buyerGross = pot - sellerGross;
        result = customPayout(buyerGross, sellerGross);
    }

    @Test
    void aResultWhichDistributesThePotPassesTheSellerGrossAmount() {
        assertThat(MuSigCustomPayoutValidation.checkBeforeSigning(contract, result)).isEqualTo(sellerGross);
    }

    @Test
    void aResultWithoutPayoutOrWithAnotherSumNeverReachesTheDaemon() {
        MuSigMediationResult noPayout = new MuSigMediationResult(new byte[20], MediationResultReason.OTHER,
                MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty());
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkBeforeSigning(contract, noPayout))
                .isInstanceOf(IllegalArgumentException.class);
        // A shortfall would go to the buyer, as the request carries only the seller amount
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkBeforeSigning(contract,
                customPayout(buyerGross - 1, sellerGross))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkBeforeSigning(contract,
                customPayout(buyerGross + 1, sellerGross))).isInstanceOf(IllegalArgumentException.class);
    }

    // The mediator's amounts are compared without a sum, so huge values are a refusal and not an ArithmeticException
    @Test
    void aResultWithOverflowingAmountsIsRefused() {
        MuSigMediationResult bothHuge = customPayout(Long.MAX_VALUE, Long.MAX_VALUE);

        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkBeforeSigning(contract, bothHuge))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSellerPaysTheLowerHalfOfTheFee() {
        accept(buyerGross - 100, sellerGross - 100);
        accept(buyerGross - 101, sellerGross - 100);
        accept(buyerGross, sellerGross);
        refuse(buyerGross - 100, sellerGross - 101);
        refuse(buyerGross - 102, sellerGross - 100);
        refuse(buyerGross + 1, sellerGross + 1);
        refuse(buyerGross - 1, sellerGross + 1);
    }

    // At a rate whose fee for the largest payout exceeds the budget, the budget is the bound
    @Test
    void theFeeStaysWithinFivePercentOfThePot() {
        long budget = pot * 5 / 100;
        long sellerFee = budget / 2;
        long highRate = 1_000_000;
        assertThat(MuSigDepositParams.feeAt(highRate, MuSigCustomPayoutValidation.MAX_SIGNED_CUSTOM_PAYOUT_TX_WEIGHT))
                .isGreaterThan(budget);
        accept(buyerGross - (budget - sellerFee), sellerGross - sellerFee, highRate);
        refuse(buyerGross - (budget - sellerFee + 1), sellerGross - sellerFee, highRate);
    }

    // The e2e run against musigd: 250 sat/kwu and a fee of 296 sat for two P2TR outputs (1182 wu, rounded up). One sat
    // more is a daemon defect, which the 5% budget alone (7500 sat here) would let through
    @Test
    void theFeeStaysWithinTheFeeOfTheLargestPayoutAtTheRequestedRate() {
        assertThat(MuSigCustomPayoutValidation.getMaxFee(contract, 250)).isEqualTo(296);
        accept(buyerGross - 148, sellerGross - 148, 250);
        refuse(buyerGross - 149, sellerGross - 148, 250);
        refuse(buyerGross - 1000, sellerGross - 1000, 250);
    }

    @Test
    void thePreviewFeeStaysWithinTheFeeOfTheLargestPayoutAtTheRequestedRate() {
        MuSigCustomPayoutValidation.checkPreview(preview(buyerGross - 148, sellerGross - 148, 296), contract, result,
                250);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkPreview(
                preview(buyerGross - 149, sellerGross - 148, 297), contract, result, 250))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static CustomPayoutPreview preview(long buyerOutput, long sellerOutput, long fee) {
        return CustomPayoutPreview.newBuilder().setTxId("ab".repeat(32)).setBuyersPayoutAmountIncludingFee(buyerOutput)
                .setSellersPayoutAmountIncludingFee(sellerOutput).setFee(fee).build();
    }

    @Test
    void theTransactionIdAndOutputsMustBeThePsbts() {
        MuSigTestPsbts.Fixture fixture = MuSigTestPsbts.customPayout(buyerGross - 100, sellerGross - 100);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(new CustomPayoutPsbt(
                fixture.psbt(), "ab".repeat(32), buyerGross - 100, sellerGross - 100), contract, result, FEE_RATE))
                .isInstanceOf(IllegalArgumentException.class);
        // Fields which claim another split than the transaction pays
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(new CustomPayoutPsbt(
                fixture.psbt(), fixture.txId(), buyerGross - 101, sellerGross - 100), contract, result, FEE_RATE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkPsbtTxId(new byte[]{1, 2, 3}, fixture.txId()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // The payout match of the rejection guard (MuSigCustomPayoutEligibility): the fee bound of the rate at which musigd
    // signed, inclusive, with the agreed split of the fee
    @Test
    void aDaemonPayoutMatchesUpToTheFeeBoundOfItsRate() {
        long maxFee = MuSigCustomPayoutValidation.getMaxFee(contract, FEE_RATE);
        assertThat(maxFee).isEqualTo(2_955);
        assertThat(isPayoutOf(maxFee, FEE_RATE)).isTrue();
        assertThat(isPayoutOf(maxFee + 1, FEE_RATE)).isFalse();
        // Inside the 5 percent budget of the pot, but above the bound of a lower rate
        assertThat(maxFee).isLessThan(pot * MuSigCustomPayoutValidation.FEE_BUDGET_BASIS_POINTS / 10_000);
        assertThat(isPayoutOf(maxFee, FEE_RATE / 10)).isFalse();
        // The seller pays the lower half of an odd fee, never the higher one
        assertThat(MuSigCustomPayoutValidation.isPayoutOf(buyerGross - 1_000, sellerGross - 1_001, contract, result,
                FEE_RATE)).isFalse();
    }

    // A payout of the fee, the buyer paying the higher half of an odd fee
    private boolean isPayoutOf(long fee, long feeRate) {
        long sellerFee = fee / 2;
        return MuSigCustomPayoutValidation.isPayoutOf(buyerGross - (fee - sellerFee), sellerGross - sellerFee,
                contract, result, feeRate);
    }

    private void accept(long buyerOutput, long sellerOutput) {
        accept(buyerOutput, sellerOutput, FEE_RATE);
    }

    private void accept(long buyerOutput, long sellerOutput, long feeRate) {
        MuSigCustomPayoutValidation.checkSigningResponse(response(buyerOutput, sellerOutput), contract, result,
                feeRate);
    }

    private void refuse(long buyerOutput, long sellerOutput) {
        refuse(buyerOutput, sellerOutput, FEE_RATE);
    }

    private void refuse(long buyerOutput, long sellerOutput, long feeRate) {
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(
                response(buyerOutput, sellerOutput), contract, result, feeRate))
                .as("buyer %s, seller %s", buyerOutput, sellerOutput)
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static CustomPayoutPsbt response(long buyerOutput, long sellerOutput) {
        MuSigTestPsbts.Fixture fixture = MuSigTestPsbts.customPayout(buyerOutput, sellerOutput);
        return new CustomPayoutPsbt(fixture.psbt(), fixture.txId(), buyerOutput, sellerOutput);
    }

    private static MuSigMediationResult customPayout(long buyer, long seller) {
        return new MuSigMediationResult(new byte[20], MediationResultReason.OTHER,
                MediationPayoutDistributionType.CUSTOM_PAYOUT, Optional.of(buyer), Optional.of(seller),
                Optional.empty(), Optional.empty());
    }
}
