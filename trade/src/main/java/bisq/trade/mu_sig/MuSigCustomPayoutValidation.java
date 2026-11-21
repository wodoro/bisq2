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

import bisq.common.validation.NetworkDataValidation;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.protobuf.CustomPayoutPreview;

import java.util.List;
import java.util.NoSuchElementException;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The checks of a mediated custom payout (ADR-0006 D2). The pot is the one input musigd cannot check from the
 * SignCustomPayoutTx request, which carries only the seller's gross amount: musigd gives the buyer the rest of the
 * escrow. So bisq2 checks the mediation result against the contract pot before the call. The second check before the
 * call, setup escrow equals contract pot, is an identity of {@link MuSigDepositParams} today; it guards a later change
 * of that mapping. The checks after the call are the effective protection of the amounts: they derive txid and outputs
 * from the PSBT and bound the fee by the largest signed weight of a custom payout at the requested fee rate. Rounding
 * and dust stay with musigd.
 * <p>
 * The amounts of the contract are validated when the contract is created, so the sums of the pot do not overflow; an
 * {@link ArithmeticException} of {@link Math#addExact} would mean a contract which passed no validation.
 * <p>
 * bisq2 deliberately leaves to musigd: the binding of the peer's PSBT to the mediation result (the peer's PSBT is
 * checked here only against its own stated txid) and the verification of the peer's signatures when musigd combines
 * the PSBTs.
 */
public final class MuSigCustomPayoutValidation {
    private static final int MAX_PSBT_SIZE = 4_096;
    // ADR-0003 D2 limits the presigned fees at setup to this share of BP + SP; the custom payout fee is below them
    static final long FEE_BUDGET_BASIS_POINTS = 500;
    // The signed weight of a custom payout to two P2TR outputs, as SIGNED_CUSTOM_PAYOUT_TX_WEIGHT in bisq-musig
    // protocol/src/transaction.rs. musigd corrects it for other output scripts; the P2TR script (34 bytes) is the longest
    // of the five which a deposit allows, so no custom payout weighs more. A re-pin of the musigd protos must re-check it.
    static final long MAX_SIGNED_CUSTOM_PAYOUT_TX_WEIGHT = 1182;

    private MuSigCustomPayoutValidation() {
    }

    public static void validatePsbt(byte[] psbt) {
        NetworkDataValidation.validateByteArray(psbt, 1, MAX_PSBT_SIZE);
    }

    /**
     * @throws IllegalArgumentException if the transaction ID is not the one of the PSBT's unsigned transaction
     */
    public static void checkPsbtTxId(byte[] psbt, String txId) {
        validatePsbt(psbt);
        checkArgument(MuSigPsbtUnsignedTx.fromPsbt(psbt).getTxId().equals(txId),
                "The transaction ID is not the one of the PSBT");
    }

    /**
     * The checks before SignCustomPayoutTx: a result with a payout whose gross amounts add up to the contract pot
     * B + S + T, and setup amounts which gave musigd the same pot as BP + SP.
     *
     * @return the seller's gross amount, the one amount the request carries
     * @throws IllegalArgumentException if the result must not reach SignCustomPayoutTx
     */
    public static long checkBeforeSigning(MuSigContract contract, MuSigMediationResult mediationResult) {
        checkArgument(mediationResult.getMediationPayoutDistributionType() != MediationPayoutDistributionType.NO_PAYOUT,
                "A mediation result without a payout has no custom payout");
        long buyerGross = mediationResult.getProposedBuyerPayoutAmount()
                .orElseThrow(() -> new IllegalArgumentException("The mediation result has no buyer payout"));
        long sellerGross = mediationResult.getProposedSellerPayoutAmount()
                .orElseThrow(() -> new IllegalArgumentException("The mediation result has no seller payout"));
        long pot = getPot(contract);
        // Compared without a sum: two amounts of the mediator must not overflow into an ArithmeticException
        checkArgument(buyerGross >= 0 && sellerGross >= 0 && buyerGross <= pot && sellerGross == pot - buyerGross,
                "The mediation payouts " + buyerGross + " and " + sellerGross + " do not add up to the pot " + pot);
        MuSigDepositParams setup = MuSigDepositParams.fromContract(contract);
        long escrow = Math.addExact(Math.addExact(setup.getBuyerDeposit(), setup.getTradeAmount()), setup.getSellerDeposit());
        checkArgument(escrow == pot, "The setup escrow " + escrow + " is not the contract pot " + pot);
        return sellerGross;
    }

    /**
     * The checks of the SignCustomPayoutTx response, with f_b and f_s the gross amount minus the returned output of
     * buyer and seller: the transaction ID and both outputs are the PSBT's, f_s is not negative, f_b - f_s is 0 or 1
     * (the seller pays floor(fee / 2)), and f_b + f_s is at most the fee of the largest custom payout at the requested
     * fee rate and within the fee budget of the pot.
     *
     * @param feeRate the fee rate of the request in sat/kwu
     * @throws IllegalArgumentException if the response must not be stored or sent
     */
    public static void checkSigningResponse(CustomPayoutPsbt response, MuSigContract contract,
                                            MuSigMediationResult mediationResult, long feeRate) {
        checkPsbtTxId(response.getPsbt(), response.getTxId());
        MuSigPsbtUnsignedTx unsignedTx = MuSigPsbtUnsignedTx.fromPsbt(response.getPsbt());
        checkArgument(unsignedTx.getOutputAmounts().equals(List.of(
                        response.getBuyersPayoutAmountIncludingFee(), response.getSellersPayoutAmountIncludingFee())),
                "The PSBT outputs are not the returned buyer and seller payouts");

        checkPayouts(response.getBuyersPayoutAmountIncludingFee(), response.getSellersPayoutAmountIncludingFee(),
                contract, mediationResult, getMaxFee(contract, feeRate));
    }

    /**
     * The checks of the PreviewCustomPayoutTx answer before the trader signs (ADR-0006 A1): the payouts of
     * {@link #checkSigningResponse} and a fee which is what the payouts leave of the pot. A failure here leaves the
     * daemon without a signature, so the single shot is not used up by a payout which would fail its checks.
     *
     * @param feeRate the fee rate of the request in sat/kwu
     * @throws IllegalArgumentException if the trader must not sign
     */
    public static void checkPreview(CustomPayoutPreview preview, MuSigContract contract,
                                    MuSigMediationResult mediationResult, long feeRate) {
        long buyerPayout = preview.getBuyersPayoutAmountIncludingFee();
        long sellerPayout = preview.getSellersPayoutAmountIncludingFee();
        // A uint64 above the long range arrives negative
        checkArgument(buyerPayout >= 0 && sellerPayout >= 0 && preview.getFee() >= 0,
                "The preview has an amount out of range");
        checkArgument(!preview.getTxId().isEmpty(), "The preview has no transaction ID");
        checkPayouts(buyerPayout, sellerPayout, contract, mediationResult, getMaxFee(contract, feeRate));
        long fee = getPot(contract) - buyerPayout - sellerPayout;
        checkArgument(preview.getFee() == fee, "The preview fee " + preview.getFee() + " is not the " + fee
                + " which the payouts leave of the pot");
    }

    /**
     * Whether the two payouts, for example those of a custom payout which musigd reports, are the payouts of the
     * mediation result at the fee rate: the checks of {@link #checkSigningResponse} on the amounts, with the fee bound
     * of that rate. musigd reports the rate at which it signed (CustomPayoutStatus.feeRate); the caller compares it.
     *
     * @param feeRate the fee rate in sat/kwu at which musigd signed
     */
    public static boolean isPayoutOf(long buyerPayout, long sellerPayout, MuSigContract contract,
                                     MuSigMediationResult mediationResult, long feeRate) {
        try {
            checkPayouts(buyerPayout, sellerPayout, contract, mediationResult, getMaxFee(contract, feeRate));
            return true;
        } catch (IllegalArgumentException | ArithmeticException | NoSuchElementException e) {
            return false;
        }
    }

    // f_b and f_s are the gross amount minus the payout of buyer and seller
    private static void checkPayouts(long buyerPayout, long sellerPayout, MuSigContract contract,
                                     MuSigMediationResult mediationResult, long maxFee) {
        long buyerFee = mediationResult.getProposedBuyerPayoutAmount().orElseThrow() - buyerPayout;
        long sellerFee = mediationResult.getProposedSellerPayoutAmount().orElseThrow() - sellerPayout;
        checkArgument(sellerFee >= 0 && (buyerFee - sellerFee == 0 || buyerFee - sellerFee == 1),
                "The returned payouts do not split the fee as agreed: buyer " + buyerFee + ", seller " + sellerFee);
        checkArgument(buyerFee + sellerFee <= maxFee,
                "The custom payout fee " + (buyerFee + sellerFee) + " exceeds the bound " + maxFee);
    }

    // musigd's fee is the rate times the weight of the signed tx; a fee above it at the largest weight is a daemon defect
    static long getMaxFee(MuSigContract contract, long feeRate) {
        return Math.min(getFeeBudget(contract), MuSigDepositParams.feeAt(feeRate, MAX_SIGNED_CUSTOM_PAYOUT_TX_WEIGHT));
    }

    private static long getFeeBudget(MuSigContract contract) {
        return getPot(contract) * FEE_BUDGET_BASIS_POINTS / 10_000;
    }

    // B + S + T of the contract, which the mediator distributes (MuSigMediationPayoutResolver)
    static long getPot(MuSigContract contract) {
        MuSigSecurityDeposits deposits = contract.getSecurityDeposits();
        return Math.addExact(Math.addExact(deposits.getBuyerSecurityDeposit(), deposits.getSellerSecurityDeposit()),
                contract.getCheckedBtcSideAmount());
    }
}
