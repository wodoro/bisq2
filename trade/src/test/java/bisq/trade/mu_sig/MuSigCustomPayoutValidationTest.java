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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// ADR-0006 D2: the pot before SignCustomPayoutTx, split and fee bound after it
class MuSigCustomPayoutValidationTest {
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

    @Test
    void theFeeStaysWithinFivePercentOfThePot() {
        long budget = pot * 5 / 100;
        long sellerFee = budget / 2;
        accept(buyerGross - (budget - sellerFee), sellerGross - sellerFee);
        refuse(buyerGross - (budget - sellerFee + 1), sellerGross - sellerFee);
    }

    @Test
    void theTransactionIdAndOutputsMustBeThePsbts() {
        MuSigTestPsbts.Fixture fixture = MuSigTestPsbts.customPayout(buyerGross - 100, sellerGross - 100);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(new CustomPayoutPsbt(
                fixture.psbt(), "ab".repeat(32), buyerGross - 100, sellerGross - 100), contract, result))
                .isInstanceOf(IllegalArgumentException.class);
        // Fields which claim another split than the transaction pays
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(new CustomPayoutPsbt(
                fixture.psbt(), fixture.txId(), buyerGross - 101, sellerGross - 100), contract, result))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkPsbtTxId(new byte[]{1, 2, 3}, fixture.txId()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void accept(long buyerOutput, long sellerOutput) {
        MuSigCustomPayoutValidation.checkSigningResponse(response(buyerOutput, sellerOutput), contract, result);
    }

    private void refuse(long buyerOutput, long sellerOutput) {
        assertThatThrownBy(() -> MuSigCustomPayoutValidation.checkSigningResponse(
                response(buyerOutput, sellerOutput), contract, result))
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
