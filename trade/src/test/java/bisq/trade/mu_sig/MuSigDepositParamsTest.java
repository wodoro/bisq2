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

import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.common.market.Market;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.offer.options.CollateralOption;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigDepositParamsTest {
    private static final MuSigTradeFee.Schedule SCHEDULE = new MuSigTradeFee.Schedule(15, 115, 546, 200);

    // INV-0007-08: BP = B' + T' = B + T, SP = S, fee output = f_b + f_s; refund equivalence.
    @ParameterizedTest
    @CsvSource({"1230000, true", "1230000, false", "100000, true", "5000000, false"})
    void mappedAmountsKeepTheEscrowsOfTheContract(long tradeAmount, boolean isMakerBuyer) {
        MuSigSecurityDeposits deposits = deposits(tradeAmount);
        MuSigTradeFee fee = MuSigTradeFee.compute(tradeAmount, isMakerBuyer, SCHEDULE);
        MuSigDepositParams params = MuSigDepositParams.fromContract(tradeAmount, deposits, fee);

        long b = deposits.getBuyerSecurityDeposit();
        long s = deposits.getSellerSecurityDeposit();
        assertThat(params.getBuyerDeposit()).isEqualTo(b + fee.getBuyerFee());
        assertThat(params.getTradeAmount()).isEqualTo(tradeAmount - fee.getBuyerFee());
        assertThat(params.getSellerDeposit()).isEqualTo(s);
        assertThat(params.getTradeFeeOutput()).isEqualTo(fee.getBuyerFee() + fee.getSellerFee());
        // BP and SP as without a fee.
        assertThat(params.getBuyerDeposit() + params.getTradeAmount()).isEqualTo(b + tradeAmount);
        // The seller half funds T' + S + fee output = T + S + f_s, the buyer half B' = B + f_b.
        long sellerFunds = params.getTradeAmount() + params.getSellerDeposit() + params.getTradeFeeOutput();
        assertThat(sellerFunds).isEqualTo(tradeAmount + s + fee.getSellerFee());
        // Refund (B to the buyer, T + S to the seller): each trader is down by exactly their own fee.
        assertThat(params.getBuyerDeposit() - b).isEqualTo(fee.getBuyerFee());
        assertThat(sellerFunds - (tradeAmount + s)).isEqualTo(fee.getSellerFee());
    }

    @Test
    void currentScheduleMapsToTheContractAmounts() {
        MuSigSecurityDeposits deposits = deposits(1_230_000);
        MuSigDepositParams params = MuSigDepositParams.fromContract(1_230_000, deposits,
                MuSigTradeFee.compute(1_230_000, true, MuSigTradeFee.SCHEDULE));
        assertThat(params.getBuyerDeposit()).isEqualTo(deposits.getBuyerSecurityDeposit());
        assertThat(params.getTradeAmount()).isEqualTo(1_230_000);
        assertThat(params.getTradeFeeOutput()).isZero();
    }

    // INV-0007-08 setup guard: f_b < T and T - f_b above the dust limit.
    @Test
    void buyerFeeThatLeavesNoTradeAmountAboveDustIsRefused() {
        MuSigTradeFee.Schedule allToBuyer = new MuSigTradeFee.Schedule(9_200, 0, 546, 10_000);
        assertThatThrownBy(() -> MuSigDepositParams.fromContract(6_000, deposits(6_000),
                MuSigTradeFee.compute(6_000, true, allToBuyer)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> MuSigDepositParams.fromContract(6_000, deposits(6_000),
                MuSigTradeFee.compute(6_000, false, allToBuyer)))
                .doesNotThrowAnyException();
    }

    // INV-0008-05 (bisq2 part): for a 50,000 sat seller deposit 56,306 sat/kwu passes, 56,307 fails.
    @Test
    void swapTxCoverageBoundaryAtTheDepositFloor() {
        MuSigDepositParams params = MuSigDepositParams.fromContract(100_000, deposits(100_000),
                MuSigTradeFee.compute(100_000, true, MuSigTradeFee.SCHEDULE));
        assertThat(params.getSellerDeposit()).isEqualTo(50_000);
        assertThatCode(() -> params.checkSwapTxCoverage(56_306)).doesNotThrowAnyException();
        assertThatThrownBy(() -> params.checkSwapTxCoverage(56_307)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> params.checkSwapTxCoverage(0)).isInstanceOf(IllegalArgumentException.class);
    }

    // INV-0003-05 (bisq2 part): BP + SP is 200,000 sat, so the budget is 10,000 sat. At 7,751 sat/kwu the Warning Tx
    // (846 wu) and the Claim Tx (444 wu) pay 6,558 + 3,442 = 10,000 sat, at 7,752 sat/kwu 6,559 + 3,442 = 10,001 sat
    @Test
    void presignedFeeBudgetBoundaryAtTheDepositFloor() {
        MuSigDepositParams params = MuSigDepositParams.fromContract(100_000, deposits(100_000),
                MuSigTradeFee.compute(100_000, true, MuSigTradeFee.SCHEDULE));
        assertThat(params.getBuyerDeposit() + params.getTradeAmount() + params.getSellerDeposit()).isEqualTo(200_000);
        assertThatCode(() -> params.checkPresignedFeeBudget(7_751)).doesNotThrowAnyException();
        assertThatThrownBy(() -> params.checkPresignedFeeBudget(7_752)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> params.checkPresignedFeeBudget(0)).isInstanceOf(IllegalArgumentException.class);
    }

    // The budget vector of bisq-musig rpc/src/protocol/trade_tests.rs (BP + SP = 260,000 sat, budget 13,000 sat): at
    // 7,000 sat/kwu musigd accepts, so bisq2 must too. At 10,000 sat/kwu musigd refuses for the Redirect Tx (788 wu)
    // while the Warning and Claim Tx fees alone, 8,460 + 4,440 = 12,900 sat, still fit: bisq2 leaves that refusal to
    // musigd
    @Test
    void presignedFeeBudgetRefusesNoRateWhichMusigdAccepts() {
        MuSigDepositParams params = MuSigDepositParams.fromContract(160_000, deposits(160_000),
                MuSigTradeFee.compute(160_000, true, MuSigTradeFee.SCHEDULE));
        assertThat(params.getBuyerDeposit() + params.getTradeAmount() + params.getSellerDeposit()).isEqualTo(260_000);
        assertThatCode(() -> params.checkPresignedFeeBudget(7_000)).doesNotThrowAnyException();
        assertThatCode(() -> params.checkPresignedFeeBudget(10_000)).doesNotThrowAnyException();
    }

    // INV-0007-08 on an altcoin/BTC market: the offer stores the Bitcoin-side direction, so a maker
    // who buys XMR pays BTC and is the Bitcoin seller, and the taker's fee moves to the buyer deposit.
    @ParameterizedTest
    @CsvSource({"BUY, false", "SELL, true"})
    void buyerFeeOnAnAltcoinMarketIsTheFeeOfTheBitcoinBuyer(Direction makersDisplayDirection, boolean isMakerBitcoinBuyer) {
        Market xmrBtc = new Market("XMR", "BTC", "Monero", "Bitcoin");
        Direction offerDirection = Direction.displayDirectionToOfferDirection(makersDisplayDirection, xmrBtc);
        long btcAmount = 2_000_000;
        MuSigContract contract = contract(xmrBtc, 50_000_000_000L, btcAmount, offerDirection,
                new CollateralOption(0.25, 0.25));

        MuSigDepositParams params = MuSigDepositParams.fromContract(contract, SCHEDULE);

        long makerFee = 3_000; // 15 bps of 2,000,000
        long takerFee = 23_000; // 115 bps of 2,000,000
        long buyerFee = isMakerBitcoinBuyer ? makerFee : takerFee;
        long deposit = MuSigSecurityDeposits.computeDeposit(btcAmount, 2_500);
        assertThat(params.getBuyerDeposit()).isEqualTo(deposit + buyerFee);
        assertThat(params.getTradeAmount()).isEqualTo(btcAmount - buyerFee);
        assertThat(params.getSellerDeposit()).isEqualTo(deposit);
        assertThat(params.getTradeFeeOutput()).isEqualTo(makerFee + takerFee);
    }

    // A market without a Bitcoin leg has no sats for musigd, whatever the order of the reads in fromContract.
    @Test
    void contractOfAMarketWithoutABitcoinLegHasNoDepositParams() {
        MuSigContract contract = contract(new Market("XMR", "USD", "Monero", "US Dollar"),
                2_000_000, 1_000_000, Direction.BUY, new CollateralOption(0.25, 0.25));

        assertThatThrownBy(() -> MuSigDepositParams.fromContract(contract))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has no Bitcoin leg");
        assertThatThrownBy(() -> MuSigDepositParams.fromContract(contract, SCHEDULE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has no Bitcoin leg");
    }

    // A contract with a real offer; the non-Bitcoin side pays with XMR.
    private static MuSigContract contract(Market market,
                                          long baseSideAmount,
                                          long quoteSideAmount,
                                          Direction offerDirection,
                                          CollateralOption collateralOption) {
        PaymentMethodSpec<?> xmrSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(new CryptoPaymentMethod("XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-offer",
                null,
                offerDirection,
                market,
                null,
                null,
                List.of(xmrSpec.getPaymentMethod()),
                List.of(collateralOption),
                MuSigProtocol.VERSION);
        return new MuSigContract(1_700_000_000_000L,
                offer,
                null,
                baseSideAmount,
                quoteSideAmount,
                xmrSpec,
                new byte[20],
                Optional.empty(),
                Optional.empty(),
                null,
                0,
                1,
                new byte[32]);
    }

    private static MuSigSecurityDeposits deposits(long tradeAmount) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.25)));
        return MuSigSecurityDeposits.compute(offer, tradeAmount);
    }
}
