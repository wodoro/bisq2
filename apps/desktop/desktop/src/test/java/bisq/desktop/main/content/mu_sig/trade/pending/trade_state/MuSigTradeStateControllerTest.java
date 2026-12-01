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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MusigdReason;
import bisq.i18n.Res;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus.SendState;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTimelocks;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessageCause;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessages;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class MuSigTradeStateControllerTest {
    private static final MuSigTradeStateController.TradeBan NO_BAN = MuSigTradeStateController.TradeBan.NONE;
    private static final MuSigTradeStateController.TradeBan OWN_BAN = MuSigTradeStateController.TradeBan.OWN_PROFILE;
    private static final MuSigTradeStateController.TradeBan PEER_BAN = MuSigTradeStateController.TradeBan.PEER;

    private static final String TX_ID = "ab".repeat(32);

    // Every test reads texts, so none depends on another test having loaded the bundles first
    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    // bisq-musig ADR-0006: the trader sees its signed custom payout until it closes, and how a lost conflict ended the
    // trade
    @Test
    void theCustomPayoutTextFollowsTheDaemonsStatus() {
        Optional<String> myTxId = Optional.of(TX_ID);

        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                Optional.empty(), Optional.empty(), Optional.empty())).isEmpty();
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.empty(), myTxId, Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.signed", TX_ID));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Custom", Optional.empty(), SendState.SENT)), myTxId, Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.closed", TX_ID));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Forced", Optional.of("ConflictingSwap"), SendState.BEATEN)), myTxId,
                Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.conflictingSwap"));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Custom", Optional.of("ConflictingCustomPayout"), SendState.SENT)),
                myTxId, Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.conflictingCustomPayout"));
    }

    // Only SENT says that the payout is published: a finalized payout which is QUEUED or REFUSED is not known to be in
    // the network, and a BEATEN one can no longer confirm
    @Test
    void theCustomPayoutTextFollowsTheSendState() {
        Map<SendState, String> keys = Map.of(
                SendState.SIGNED, "muSig.trade.pending.customPayout.signed",
                SendState.QUEUED, "muSig.trade.pending.customPayout.queued",
                SendState.SENT, "muSig.trade.pending.customPayout.sent",
                SendState.REFUSED, "muSig.trade.pending.customPayout.refused",
                SendState.BEATEN, "muSig.trade.pending.customPayout.beaten");
        assertThat(keys.keySet()).containsExactlyInAnyOrder(SendState.values());

        for (SendState sendState : SendState.values()) {
            assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                    Optional.of(status("Deposit", Optional.empty(), sendState)), Optional.empty(), Optional.empty()))
                    .as("Text of %s", sendState)
                    .contains(Res.get(keys.get(sendState), TX_ID));
        }

        // MuSigDaemonTradeStatus reads a send state of a later daemon version as QUEUED (MuSigDaemonTradeStatusTest),
        // whose text does not claim a published payout
        assertThat(Res.get("muSig.trade.pending.customPayout.queued", TX_ID))
                .isNotEqualTo(Res.get("muSig.trade.pending.customPayout.sent", TX_ID))
                .doesNotContain("published");
    }

    // The peer signed another transaction: nothing can complete the payout, so the user is told to ask the mediator.
    // The peer's PSBT of the same transaction, and a payout which musigd finalized already, show the usual texts
    @Test
    void aPeerSignatureOfAnotherTransactionIsShownAsTheMismatch() {
        String peersTxId = "cd".repeat(32);

        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.empty(), Optional.of(TX_ID), Optional.of(peersTxId)))
                .contains(Res.get("muSig.trade.pending.customPayout.mismatch", TX_ID, peersTxId));
        assertThat(Res.get("muSig.trade.pending.customPayout.mismatch", TX_ID, peersTxId))
                .contains("mediator's").contains("peer's").doesNotContain("''");
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.of(status("BuyerReadyToRelease", Optional.empty(), SendState.SIGNED)), Optional.of(TX_ID),
                Optional.of(peersTxId)))
                .contains(Res.get("muSig.trade.pending.customPayout.mismatch", TX_ID, peersTxId));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.empty(), Optional.of(TX_ID), Optional.of(TX_ID)))
                .contains(Res.get("muSig.trade.pending.customPayout.signed", TX_ID));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.of(status("BuyerReadyToRelease", Optional.empty(), SendState.SENT)), Optional.of(TX_ID),
                Optional.of(peersTxId)))
                .contains(Res.get("muSig.trade.pending.customPayout.sent", TX_ID));
    }

    // MessageFormat drops a single quote and everything up to the next one, an argument included; a text read without
    // arguments is not formatted, so it must not use the doubled quote either
    @Test
    void theCustomPayoutTextsShowTheirApostrophesAndTheTxId() {
        for (String key : List.of("signed", "queued", "sent", "refused", "beaten", "closed")) {
            String text = Res.get("muSig.trade.pending.customPayout." + key, TX_ID);
            assertThat(text).as(key).contains(TX_ID).contains("mediator's").doesNotContain("''");
        }
        for (String key : List.of("conflictingSwap", "conflictingCustomPayout")) {
            assertThat(Res.get("muSig.trade.pending.customPayout." + key)).as(key).doesNotContain("''");
        }
    }

    private static MuSigDaemonTradeStatus status(String state, Optional<String> errorState, SendState sendState) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, errorState, 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(TX_ID, 120_000, 80_000, 2,
                        sendState != SendState.SIGNED, sendState)));
    }

    // After Accept the user sees that the payout is being signed, also while the step waits for its retry or its
    // reconciliation, that the wallet cannot sign now (a kept step with the alert), or why nothing was signed
    @Test
    void theAcceptanceTextTellsSigningAndRefusal() {
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                Optional.empty(), false)).isEmpty();
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.SIGNING,
                Optional.empty(), false)).contains(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
        for (MuSigStepDecision decision : List.of(MuSigStepDecision.RETRY, MuSigStepDecision.RECONCILE)) {
            assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                    Optional.of(decision), false))
                    .as("kept with %s, also from before a restart", decision)
                    .contains(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
        }
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                Optional.of(MuSigStepDecision.ALERT), false))
                .as("kept with the alert, which runs again only at the next start")
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.alert"));
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.alert")).doesNotContain("by itself");
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.REFUSED,
                Optional.empty(), false)).contains(Res.get("muSig.trade.pending.customPayout.acceptance.refused"));
        // The trade never replaces a stored mediation result (ADR-0006 D2), so the text points to the rejection with
        // arbitration and not to a changed suggestion
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.refused"))
                .doesNotContain("adjust").contains("Reject it and request arbitration");
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(
                MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW, Optional.empty(), false))
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.refusedFeeTooLow"));
        // An alert while musigd may hold a signature of an earlier call: the rejection waits for a daemon status, and
        // the user is pointed to the log of musigd instead of the rejection
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                Optional.of(MuSigStepDecision.ALERT), true))
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.alertInDoubt"));
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.alertInDoubt"))
                .contains("log of musigd").doesNotContain("You can also reject");
        // Under a trading restriction the app does not ask the wallet, so the text names the restriction as a cause
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.alertInDoubt"))
                .contains("restricted by an alert of the Bisq security manager", "until the restriction has ended");
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                Optional.of(MuSigStepDecision.RECONCILE), true))
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
    }

    // One acceptance at a time: Accept is off while one is signed or kept
    @Test
    void acceptanceIsUnavailableWhileOneIsSignedOrKept() {
        MuSigTradeStateModel model = createEligibleModel();
        MuSigTradeStateController.updateMediationResultControls(model);
        assertThat(model.getMediationResultAcceptanceAvailable().get()).isTrue();

        model.getCustomPayoutAcceptance().set(MuSigCustomPayoutAcceptance.SIGNING);
        MuSigTradeStateController.updateMediationResultControls(model);
        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();

        model.getCustomPayoutAcceptance().set(MuSigCustomPayoutAcceptance.REFUSED);
        MuSigTradeStateController.updateMediationResultControls(model);
        assertThat(model.getMediationResultAcceptanceAvailable().get()).as("accept again after a refusal").isTrue();

        model.getCustomPayoutAcceptanceKept().set(true);
        MuSigTradeStateController.updateMediationResultControls(model);
        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();
    }

    // The confirmation names both payouts from the user's side, before the mining fee, and the agreed rate in sat/vB
    @Test
    void theAcceptConfirmationNamesThePayoutsAndTheFeeRate() {
        MuSigMediationResult result = new MuSigMediationResult(HexFormat.of().parseHex("ab".repeat(20)),
                MediationResultReason.OTHER, MediationPayoutDistributionType.CUSTOM_PAYOUT, Optional.of(120_000L),
                Optional.of(80_000L), Optional.empty(), Optional.empty());

        String buyers = MuSigTradeStateController.acceptConfirmationText(true, result, 2_500L);
        assertThat(buyers).contains("mediator's").doesNotContain("''").contains("10 sat/vB")
                .contains("before the mining fee").doesNotContain("You receive");
        assertThat(buyers.indexOf("0.0012")).isLessThan(buyers.indexOf("0.0008"));

        String sellers = MuSigTradeStateController.acceptConfirmationText(false, result, 2_501L);
        assertThat(sellers.indexOf("0.0008")).isLessThan(sellers.indexOf("0.0012"));
        assertThat(sellers).contains("10.004 sat/vB");
    }

    // A new alert without its English text would show the key itself
    @Test
    void everyTradeAlertHasAText() {
        Res.setAndApplyLanguageTag("en");

        for (MuSigTradeAlert alert : MuSigTradeAlert.values()) {
            assertThat(Res.has(MuSigTradeStateController.alertTextKey(alert))).as("Text of %s", alert).isTrue();
        }
    }

    // A setup which the wallet cannot fund names the reserve, whose amount only musigd's description holds
    @Test
    void theAlertOfAMissingFundingNamesTheRedirectReserve() {
        Res.setAndApplyLanguageTag("en");

        assertThat(Res.get(MuSigTradeStateController.alertTextKey(MuSigTradeAlert.INSUFFICIENT_FUNDS)))
                .contains("reserve", "redirect transaction", "add funds");
    }

    // The trade service writes the reason of a reclaimed deposit in English for the log; the user gets a text of its
    // own, here and at the peer. The peer's report is unverified and can reach a live trade past the commit point, so
    // its text only attributes the claim. Every other failure keeps its message
    @Test
    void aReclaimedDepositHasItsOwnFailureText() {
        Res.setAndApplyLanguageTag("en");

        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.DEPOSIT_TIMED_OUT, false))
                .hasValueSatisfying(text -> assertThat(text).contains("deadline", "No payment is due")
                        .doesNotContain("musigd"));
        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.DEPOSIT_TIMED_OUT, true))
                .hasValueSatisfying(text -> assertThat(text).startsWith("Your peer reports")
                        .doesNotContain("No payment is due", "took their deposit funds back"));
        for (TradeProtocolFailure failure : TradeProtocolFailure.values()) {
            if (failure != TradeProtocolFailure.DEPOSIT_TIMED_OUT && failure != TradeProtocolFailure.INSUFFICIENT_FUNDS
                    && failure != TradeProtocolFailure.SETUP_EXPIRED) {
                assertThat(MuSigTradeStateController.findFailureText(failure, false)).as(failure.name()).isEmpty();
            }
        }
        assertThat(MuSigTradeStateController.findFailureText(null, true)).isEmpty();
    }

    // step-failures.md rule 5 and mu-sig-pending-setups.md rules 5 to 7: an expired setup, or one whose first step a
    // restart lost, is an expected failure before the commit point with a text of its own instead of the English reason
    // for the log. The peer's report is unverified, so its text only attributes the claim
    @Test
    void anExpiredSetupHasItsOwnFailureText() {
        Res.setAndApplyLanguageTag("en");

        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.SETUP_EXPIRED, false))
                .hasValueSatisfying(text -> assertThat(text).contains("in time", "restart", "Nothing was signed")
                        .doesNotContain("SETUP_TTL"));
        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.SETUP_EXPIRED, true))
                .hasValueSatisfying(text -> assertThat(text).startsWith("Your peer reports")
                        .doesNotContain("Nothing was signed", "funds"));
    }

    // step-failures.md rule 5: a setup which the wallet could not fund before SETUP_TTL is an expected failure with a
    // text of its own instead of the English reason for the log. A failed setup is aborted in musigd, which releases
    // the coins it set aside (mu-sig-pending-setups.md rule 8), so the peer's text does not send the user to a restart.
    // The peer's report is unverified and can arrive past the commit point, so the text claims nothing about own funds
    @Test
    void anUnfundedSetupHasItsOwnFailureText() {
        Res.setAndApplyLanguageTag("en");

        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.INSUFFICIENT_FUNDS, false))
                .hasValueSatisfying(text -> assertThat(text).contains("enough funds", "reserve", "within one hour")
                        .doesNotContain("SETUP_TTL"));
        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.INSUFFICIENT_FUNDS, true))
                .hasValueSatisfying(text -> assertThat(text).startsWith("Your peer reports")
                        .contains("cannot verify")
                        .doesNotContain("restart", "No funds of yours were committed"));
    }

    @Test
    void acceptanceStartsUnavailable() {
        MuSigTradeStateModel model = new MuSigTradeStateModel();

        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();
        assertThat(model.getShowMediationResultDecisionButtons().get()).isFalse();
    }

    @Test
    void acceptanceIsAvailableOnlyInTheDepositConfirmedSigningWindow() {
        MuSigTradeStateModel model = createEligibleModel();
        Set<MuSigTradeState> signingStates = Set.of(MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                MuSigTradeState.BUYER_INITIATED_PAYMENT,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);

        for (MuSigTradeState state : MuSigTradeState.values()) {
            model.getTradeState().set(state);
            MuSigTradeStateController.updateMediationResultControls(model);

            assertThat(model.getMediationResultAcceptanceAvailable().get())
                    .as("Acceptance availability in %s", state)
                    .isEqualTo(signingStates.contains(state));
        }
    }

    @Test
    void acceptanceRequiresClosedMediation() {
        MuSigTradeStateModel model = createEligibleModel();

        for (MuSigDisputeState state : MuSigDisputeState.values()) {
            model.getDisputeState().set(state);
            MuSigTradeStateController.updateMediationResultControls(model);

            assertThat(model.getMediationResultAcceptanceAvailable().get())
                    .as("Acceptance availability in %s", state)
                    .isEqualTo(state == MuSigDisputeState.MEDIATION_CLOSED);
        }
    }

    @Test
    void acceptanceRequiresAResultOtherThanNoPayout() {
        MuSigTradeStateModel model = createEligibleModel();
        model.getMediationResult().set(null);
        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();

        model.getMediationResult().set(createResult(MediationPayoutDistributionType.NO_PAYOUT));
        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();

        model.getMediationResult().set(createResult(MediationPayoutDistributionType.CUSTOM_PAYOUT));
        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isTrue();
    }

    @Test
    void localDecisionPreventsAcceptance() {
        MuSigTradeStateModel model = createEligibleModel();
        model.getMyMediationResultDecisionMade().set(true);

        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();
    }

    @Test
    void peerRejectionPreventsAcceptance() {
        MuSigTradeStateModel model = createEligibleModel();
        model.getPeerMediationResultRejected().set(true);

        MuSigTradeStateController.updateMediationResultControls(model);

        assertThat(model.getMediationResultAcceptanceAvailable().get()).isFalse();
    }

    private static MuSigTradeStateModel createEligibleModel() {
        MuSigTradeStateModel model = new MuSigTradeStateModel();
        model.getTradeState().set(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        model.getDisputeState().set(MuSigDisputeState.MEDIATION_CLOSED);
        model.getMediationResult().set(createResult(MediationPayoutDistributionType.CUSTOM_PAYOUT));
        MuSigTradeStateController.updateMediationResultControls(model);
        assertThat(model.getMediationResultAcceptanceAvailable().get()).isTrue();
        return model;
    }

    private static MuSigMediationResult createResult(MediationPayoutDistributionType distributionType) {
        boolean noPayout = distributionType == MediationPayoutDistributionType.NO_PAYOUT;
        return new MuSigMediationResult(HexFormat.of().parseHex("ab".repeat(20)), MediationResultReason.OTHER,
                distributionType, noPayout ? Optional.empty() : Optional.of(90_000L),
                noPayout ? Optional.empty() : Optional.of(60_000L), Optional.empty(), Optional.empty());
    }

    // deposit-confirmation.md rules 8 and 13: from its publish on, the taker sees the deposit wait with the txid, the
    // confirmations and the deadline, as it no longer waits for the maker's account data; the setup states before
    // the DepositTx is on the network show the setup screen
    @Test
    void theTakersPublishedDepositTxShowsTheDepositWait() {
        assertThat(MuSigTradeStateController.isDepositWait(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX))
                .isTrue();
        assertThat(MuSigTradeStateController.isDepositWait(MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD)).isTrue();
        assertThat(MuSigTradeStateController.isDepositWait(
                MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX)).isTrue();
        assertThat(Set.of(MuSigTradeState.TAKER_INITIALIZED_TRADE,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX))
                .noneMatch(MuSigTradeStateController::isDepositWait);
    }

    // deposit-confirmation.md rule 9: only the buyer's payment step and the seller's receipt step read the peer's
    // account data when they are built, so only these are built again when the data arrives later. A screen which does
    // not read it, such as the deposit wait of an early payload, is not built a second time
    @Test
    void onlyThePaymentStepsAreBuiltAgainForLateAccountData() {
        List<String> readers = new ArrayList<>();
        for (boolean isBuyer : List.of(true, false)) {
            for (MuSigTradeState state : MuSigTradeState.values()) {
                if (MuSigTradeStateController.readsPeersAccountData(state, isBuyer)) {
                    readers.add((isBuyer ? "buyer " : "seller ") + state.name());
                }
            }
        }
        assertThat(readers).containsExactlyInAnyOrder("buyer DEPOSIT_TX_CONFIRMED",
                "seller DEPOSIT_TX_CONFIRMED",
                "seller SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE");
    }

    // A setup state can hold a confirmed DepositTx: a maker whose signing step has not completed keeps its
    // confirmation queued (deposit-confirmation.md rule 8). Its screen tells that the deposit is confirmed and never
    // that the deposit transaction is still set up
    @Test
    void aSetupStateWithAConfirmedDepositShowsTheDepositWait() {
        MuSigDepositTxStatus confirmed = new MuSigDepositTxStatus(TX_ID, 1, 100);
        MuSigDepositTxStatus unconfirmed = new MuSigDepositTxStatus(TX_ID, 0, 100);
        for (MuSigTradeState state : List.of(MuSigTradeState.TAKER_INITIALIZED_TRADE,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX)) {
            assertThat(MuSigTradeStateController.showsDepositWait(state, confirmed)).as(state.name()).isTrue();
            assertThat(MuSigTradeStateController.showsDepositWait(state, unconfirmed)).as(state.name()).isFalse();
            assertThat(MuSigTradeStateController.showsDepositWait(state, null)).as(state.name()).isFalse();
        }
        assertThat(MuSigTradeStateController.showsDepositWait(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                null)).isTrue();
    }

    // trade-restrictions.md rule 1c: the line names what the trade service reports as holding the message of the peer,
    // and a held payment report of the buyer, which the seller's step does not know yet
    @Test
    void aHeldMessageOfThePeerIsNamedWithItsCause() {
        Set<Class<? extends TradeMessage>> other = Set.of(PaymentReceivedMessage_F.class);
        Set<Class<? extends TradeMessage>> paymentReport = Set.of(PaymentInitiatedMessage_E.class,
                PaymentReceivedMessage_F.class);
        assertThat(heldText(MuSigHeldPeerMessageCause.RESTRICTION, other))
                .isEqualTo(Res.get("muSig.trade.pending.heldPeerMessage.restriction"));
        assertThat(heldText(MuSigHeldPeerMessageCause.BAN, other))
                .isEqualTo(Res.get("muSig.trade.pending.heldPeerMessage.ban"));
        assertThat(heldText(MuSigHeldPeerMessageCause.RESTRICTION, paymentReport))
                .isEqualTo(Res.get("muSig.trade.pending.heldPeerMessage.restriction.paymentReport"));
        assertThat(heldText(MuSigHeldPeerMessageCause.BAN, paymentReport))
                .isEqualTo(Res.get("muSig.trade.pending.heldPeerMessage.ban.paymentReport"));
    }

    // trade-restrictions.md rule 1c: whether a message of the banned peer happened to be held before the ban or not,
    // the line gives the same advice, as a payment, a confirmation or an acceptance does not reach the peer. The lines
    // which a buyer can see name the payment only if it is not sent yet; the held payment report reaches only the
    // seller, who sends no payment
    @Test
    void aHeldMessageUnderABanOfThePeerGivesTheAdviceOfThePeerBanLine() {
        Set<Class<? extends TradeMessage>> other = Set.of(PaymentReceivedMessage_F.class);
        Set<Class<? extends TradeMessage>> paymentReport = Set.of(PaymentInitiatedMessage_E.class);
        String heldPaymentReport = heldText(MuSigHeldPeerMessageCause.BAN, paymentReport);
        for (String line : List.of(heldText(MuSigHeldPeerMessageCause.BAN, other), heldPaymentReport,
                Res.get("muSig.trade.pending.peerBanned"))) {
            assertThat(line)
                    .containsIgnoringCase("do not confirm or accept anything in this trade while the ban lasts.")
                    .contains("Request mediation and follow the advice of the mediator.")
                    .contains("your chat messages do not reach your trade peer")
                    .doesNotContain("Do not send a payment");
        }
        for (String line : List.of(heldText(MuSigHeldPeerMessageCause.BAN, other),
                Res.get("muSig.trade.pending.peerBanned"))) {
            assertThat(line).contains("If you have not paid yet, do not send a payment, and do not confirm or accept");
        }
        assertThat(heldPaymentReport).doesNotContain("send a payment")
                .contains("Do not confirm or accept anything in this trade while the ban lasts.");
    }

    // trade-restrictions.md rule 1c, own ban: a buyer who already paid reads the line too. A payment outside of Bisq
    // reaches the peer under a ban; only the report and the confirmations of the trade do not
    @Test
    void theOwnBanLineNamesThePaymentOnlyIfItIsNotSentYetAndLosesOnlyTheReport() {
        assertThat(Res.get("muSig.trade.pending.myProfileBanned"))
                .contains("If you have not paid yet, do not send a payment, and do not confirm or accept anything in "
                        + "this trade meanwhile")
                .contains("your trade peer would not receive your payment report or your confirmation")
                .doesNotContain("Do not send a payment")
                .doesNotContain("would not receive it");
    }

    private static String heldText(MuSigHeldPeerMessageCause cause, Set<Class<? extends TradeMessage>> types) {
        return MuSigTradeStateController.heldPeerMessageText(new MuSigHeldPeerMessages(cause, types));
    }

    // warning-path.md rule 9: the alert of the Warning path tells that the trade has not followed the daemon's report
    @Test
    void onlyATradeWhichDidNotFollowIsBehindTheWarningPath() {
        MuSigDaemonTradeStatus warning = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.DEGRADED,
                "BuyersWarning", Optional.empty(), 6, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
        MuSigDaemonTradeStatus redirected = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "TradeClosed:SellersRedirect", Optional.empty(), 8, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);

        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.DEPOSIT_TX_CONFIRMED, warning))).isTrue();
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.SELLER_CLOSED_TRADE, redirected))).isTrue();
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.OWN_WARNING_TX_POSTED, warning))).isFalse();
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, redirected))).isFalse();
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.DEPOSIT_TX_CONFIRMED, null))).isFalse();

        // A closure which the daemon's Redirect closure replaced follows it, as for the trade service
        MuSigTrade replaced = inState(MuSigTradeState.SELLER_CLOSED_TRADE, redirected);
        replaced.setWarningPathClosure(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE);
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(replaced)).isFalse();
        // The own Warning Tx lost to the peer's (ConflictingWarning): the trade has to follow to the peer's state
        MuSigDaemonTradeStatus peersWarning = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "SellersWarning", Optional.empty(), 6, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
        assertThat(MuSigTradeStateController.isBehindTheWarningPath(
                inState(MuSigTradeState.OWN_WARNING_TX_POSTED, peersWarning))).isTrue();
    }

    private static MuSigTrade inState(MuSigTradeState state, @Nullable MuSigDaemonTradeStatus status) {
        MuSigTrade trade = spy(MuSigDesktopTestTrades.takersTrade("offer-behind-" + state.ordinal()));
        doReturn(state).when(trade).getTradeState();
        if (status != null) {
            trade.setDaemonTradeStatus(status);
        }
        return trade;
    }

    // warning-path.md rule 20: the box is shown only where musigd moves to the own Warning state, also before the lock
    // ends with the first block, and the button is enabled only when the trade service would take the request
    @Test
    void theOwnWarningTxBoxShowsTheFirstBlockAndEnablesOnlyAnEligibleRequest() {
        MuSigOwnWarningTxEligibility.Eligibility beforeTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 103);
        Optional<MuSigTradeStateController.OwnWarningTxBox> before = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, beforeTheLock, MuSigOwnWarningTxOutcome.NONE, NO_BAN);
        assertThat(before).isPresent();
        assertThat(before.get().actionEnabled()).isFalse();
        assertThat(before.get().text()).contains("block 104").contains("blocks left: 1");

        MuSigOwnWarningTxEligibility.Eligibility atTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 104);
        MuSigTradeStateController.OwnWarningTxBox at = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, atTheLock, MuSigOwnWarningTxOutcome.NONE, NO_BAN).orElseThrow();
        assertThat(at.actionEnabled()).isTrue();
        assertThat(at.text()).isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.available"));

        // A request in flight is not sent twice; an uncertain one can be repeated
        assertThat(MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.BUYER_INITIATED_PAYMENT, true, atTheLock,
                MuSigOwnWarningTxOutcome.PUBLISHING, NO_BAN).orElseThrow().actionEnabled()).isFalse();
        MuSigTradeStateController.OwnWarningTxBox maybe = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, atTheLock,
                new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED, Optional.empty()), NO_BAN)
                .orElseThrow();
        assertThat(maybe.actionEnabled()).isTrue();
        assertThat(maybe.text()).isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.maybePosted"));
    }

    // ADR-0002 D4: a seller who confirmed the receipt never posts it, and a Warning state has its own step
    @Test
    void theOwnWarningTxBoxIsHiddenWhereMusigdHasNoMoveToTheOwnWarningState() {
        for (MuSigTradeState state : List.of(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT,
                MuSigTradeState.OWN_WARNING_TX_POSTED, MuSigTradeState.PEERS_WARNING_TX_SEEN,
                MuSigTradeState.TAKER_INITIALIZED_TRADE, MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE)) {
            assertThat(MuSigTradeStateController.ownWarningTxBox(state, false, eligibility(state, 200),
                    MuSigOwnWarningTxOutcome.NONE, NO_BAN)).as(state.name()).isEmpty();
        }
        assertThat(MuSigTradeStateController.ownWarningTxBox(null, true,
                eligibility(MuSigTradeState.DEPOSIT_TX_CONFIRMED, 200), MuSigOwnWarningTxOutcome.NONE, NO_BAN)).isEmpty();
    }

    // Every refusal tells that nothing was published; the reasons with a next step of their own have their own text
    @Test
    void everyRefusalOfTheOwnWarningTxHasAText() {
        MuSigOwnWarningTxEligibility.Eligibility eligible = eligibility(MuSigTradeState.DEPOSIT_TX_CONFIRMED, 200);
        for (MusigdReason reason : MusigdReason.values()) {
            String text = MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true,
                            eligible, new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.REFUSED,
                                    Optional.of(reason)), NO_BAN)
                    .orElseThrow().text();
            assertThat(text).as(reason.name()).startsWith("Your Bisq wallet did not publish your Warning transaction")
                    .doesNotContain("muSig.");
        }
        assertThat(MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true, eligible,
                        new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.REFUSED,
                                Optional.of(MusigdReason.INSUFFICIENT_FUNDS)), NO_BAN)
                .orElseThrow().text()).contains("Add funds");
    }

    // warning-path.md rule 26: a refusal which only a block could lift is not shown after the next block; a refusal
    // which needs an action of the trader stays
    @Test
    void aRefusalBeforeTheValidBlockGivesWayToTheNextBlock() {
        MuSigOwnWarningTxOutcome notYetValid = MuSigOwnWarningTxOutcome.refused(
                Optional.of(MusigdReason.TX_NOT_YET_VALID), Optional.of(104));
        MuSigOwnWarningTxOutcome noFunds = MuSigOwnWarningTxOutcome.refused(
                Optional.of(MusigdReason.INSUFFICIENT_FUNDS), Optional.of(104));

        assertThat(MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.BUYER_INITIATED_PAYMENT, true,
                eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 104), notYetValid, NO_BAN).orElseThrow().text())
                .isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.refused.TX_NOT_YET_VALID"));
        MuSigTradeStateController.OwnWarningTxBox nextBlock = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true,
                eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 105), notYetValid, NO_BAN).orElseThrow();
        assertThat(nextBlock.text()).isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.available"));
        assertThat(nextBlock.actionEnabled()).isTrue();
        assertThat(MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.BUYER_INITIATED_PAYMENT, true,
                eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 105), noFunds, NO_BAN).orElseThrow().text())
                .isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.refused.INSUFFICIENT_FUNDS"));
    }

    // warning-path.md rule 25: the popup names the Redirect to the Burningman receivers without a return path in this
    // build, the Claim lock of the network and the fees
    @Test
    void theOwnWarningTxConfirmationNamesTheRedirectTheClaimLockAndTheFees() {
        String text = MuSigTradeStateController.ownWarningTxConfirmationText(MuSigTimelocks.of(BitcoinNetwork.MAINNET),
                false, NO_BAN);
        assertThat(text).contains("cannot take it back")
                .contains("Redirect transaction")
                .contains("not available in this version")
                .contains("within 1440 blocks")
                .contains("block times vary")
                .contains("mining fees")
                .doesNotContain("mediator suggested")
                .doesNotContain("{");
        // The worst outcome comes before the list of what happens
        assertThat(text.indexOf("Redirect transaction")).isLessThan(text.indexOf("What happens"));
    }

    // A trader in mediation or with a signed payout of the mediator learns that the Warning Tx
    // spends the same funds as that payout
    @Test
    void theOwnWarningTxConfirmationNamesARunningMediation() {
        assertThat(MuSigTradeStateController.hasMediationPayout(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                MuSigDisputeState.NO_DISPUTE)).isTrue();
        for (MuSigDisputeState disputeState : MuSigDisputeState.values()) {
            assertThat(MuSigTradeStateController.hasMediationPayout(MuSigTradeState.BUYER_INITIATED_PAYMENT,
                    disputeState)).as(disputeState.name()).isEqualTo(disputeState.name().startsWith("MEDIATION_"));
        }
        assertThat(MuSigTradeStateController.hasMediationPayout(null, null)).isFalse();
        assertThat(MuSigTradeStateController.ownWarningTxConfirmationText(MuSigTimelocks.of(BitcoinNetwork.MAINNET),
                true, NO_BAN)).endsWith(Res.get("muSig.trade.pending.ownWarningTx.confirm.mediation"));
    }

    // A banned profile can still publish its own Warning Tx, but cannot use the trade chat or request mediation first
    // (trade-restrictions.md rule 1c, own ban). The button keeps its state, as the request still works
    @Test
    void theOwnWarningTxBoxOfABannedProfileNamesNoTradeChatOrMediationBeforeIt() {
        MuSigOwnWarningTxEligibility.Eligibility beforeTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 103);
        MuSigTradeStateController.OwnWarningTxBox before = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, beforeTheLock, MuSigOwnWarningTxOutcome.NONE, OWN_BAN)
                .orElseThrow();
        assertThat(before.actionEnabled()).isFalse();
        assertThat(before.text()).contains("block 104").contains("blocks left: 1")
                .contains("As your profile is banned").doesNotContain("Until then");
        assertNoSilenceCriterion(before.text());

        MuSigOwnWarningTxEligibility.Eligibility atTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 104);
        MuSigTradeStateController.OwnWarningTxBox at = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, atTheLock, MuSigOwnWarningTxOutcome.NONE, OWN_BAN)
                .orElseThrow();
        assertThat(at.actionEnabled()).isTrue();
        assertThat(at.text()).isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.available.myProfileBanned"))
                .doesNotContain("mediation did not help");
        assertNoSilenceCriterion(at.text());
    }

    // Under a ban of the peer no message passes and the trade chat works in neither direction, so the box and the popup
    // name mediation only and no silence of the peer, which the user cannot see (trade-restrictions.md rule 1c)
    @Test
    void theOwnWarningTxTextsUnderABanOfThePeerNameMediationOnly() {
        MuSigOwnWarningTxEligibility.Eligibility beforeTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 103);
        String before = MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.BUYER_INITIATED_PAYMENT, true,
                beforeTheLock, MuSigOwnWarningTxOutcome.NONE, PEER_BAN).orElseThrow().text();
        assertThat(before).contains("block 104").contains("blocks left: 1").contains("request mediation");
        assertNoChatOrSilenceUnderAPeerBan(before);

        MuSigOwnWarningTxEligibility.Eligibility atTheLock = eligibility(MuSigTradeState.BUYER_INITIATED_PAYMENT, 104);
        MuSigTradeStateController.OwnWarningTxBox at = MuSigTradeStateController.ownWarningTxBox(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, atTheLock, MuSigOwnWarningTxOutcome.NONE, PEER_BAN)
                .orElseThrow();
        assertThat(at.actionEnabled()).isTrue();
        assertThat(at.text()).contains("Request mediation first");
        assertNoChatOrSilenceUnderAPeerBan(at.text());

        String popup = MuSigTradeStateController.ownWarningTxConfirmationText(MuSigTimelocks.of(BitcoinNetwork.MAINNET),
                false, PEER_BAN);
        assertThat(popup).startsWith("Your trade peer is banned").contains("only if mediation did not help")
                .doesNotContain("stopped answering").contains("within 1440 blocks");
    }

    private static void assertNoChatOrSilenceUnderAPeerBan(String text) {
        assertThat(text).contains("As your trade peer is banned").contains("cannot show whether your trade peer")
                .doesNotContain("use the trade chat").doesNotContain("stops answering")
                .doesNotContain("stopped answering");
    }

    // Under an own ban the node of the peer sends nothing to the own node, so the peer always seems to have stopped
    // answering. That is no criterion for the Warning Tx; the texts ask to contact Bisq support first
    private static void assertNoSilenceCriterion(String text) {
        assertThat(text).doesNotContain("stopped answering").doesNotContain("stops answering")
                .contains("cannot show whether your trade peer").contains("Contact Bisq support");
    }

    // The popup covers the line of the own ban, so it says itself that mediation is not possible first
    @Test
    void theOwnWarningTxConfirmationOfABannedProfileDoesNotAskForMediationFirst() {
        String text = MuSigTradeStateController.ownWarningTxConfirmationText(MuSigTimelocks.of(BitcoinNetwork.MAINNET),
                false, OWN_BAN);
        assertThat(text).startsWith("Your profile is banned")
                .doesNotContain("mediation did not help")
                .doesNotContain("stopped answering")
                .contains("cannot show whether your trade peer")
                .contains("Contact Bisq support")
                .contains("cannot take it back")
                .contains("Redirect transaction")
                .contains("within 1440 blocks")
                .doesNotContain("{");
        assertThat(MuSigTradeStateController.ownWarningTxConfirmationText(MuSigTimelocks.of(BitcoinNetwork.MAINNET),
                true, OWN_BAN)).endsWith(Res.get("muSig.trade.pending.ownWarningTx.confirm.mediation"));
        assertThat(Res.get("muSig.trade.pending.myProfileBanned")).doesNotContain("may still be online")
                .contains("cannot show whether your trade peer");
    }

    // Only the first paragraph depends on the ban, so a change of the worst case, the Claim lock or the fees reaches
    // both texts
    @Test
    void theOwnWarningTxConfirmationOfABannedProfileDiffersOnlyInItsFirstParagraph() {
        MuSigTimelocks timelocks = MuSigTimelocks.of(BitcoinNetwork.MAINNET);
        String normal = MuSigTradeStateController.ownWarningTxConfirmationText(timelocks, true, NO_BAN);
        String banned = MuSigTradeStateController.ownWarningTxConfirmationText(timelocks, true, OWN_BAN);

        assertThat(banned.substring(banned.indexOf("\n\n"))).isEqualTo(normal.substring(normal.indexOf("\n\n")));
        assertThat(banned.substring(0, banned.indexOf("\n\n")))
                .isNotEqualTo(normal.substring(0, normal.indexOf("\n\n")));
    }

    // An unknown network of musigd is not an unconfirmed deposit
    @Test
    void anUnknownNetworkHasItsOwnText() {
        MuSigOwnWarningTxEligibility.Eligibility noNetwork = MuSigOwnWarningTxEligibility.check(
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, true, new MuSigDepositTxStatus("ab".repeat(32), 5, 104),
                Optional.empty(), Optional.empty());

        assertThat(noNetwork.blocker()).contains(MuSigOwnWarningTxEligibility.Blocker.NETWORK_UNKNOWN);
        assertThat(MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true, noNetwork,
                MuSigOwnWarningTxOutcome.NONE, NO_BAN).orElseThrow().text())
                .isEqualTo(Res.get("muSig.trade.pending.ownWarningTx.networkUnknown"));
    }

    // The forms before the deposit or the network of musigd is known follow the ban as the other forms before the
    // publication do: a banned user cannot see the silence of the peer, and a banned profile cannot request mediation
    @Test
    void theOwnWarningTxFormsBeforeTheDepositAndTheNetworkAreKnownFollowTheBan() {
        MuSigOwnWarningTxEligibility.Eligibility noDeposit = MuSigOwnWarningTxEligibility.check(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, null, Optional.empty(),
                Optional.of(BitcoinNetwork.REGTEST));
        MuSigOwnWarningTxEligibility.Eligibility noNetwork = MuSigOwnWarningTxEligibility.check(
                MuSigTradeState.BUYER_INITIATED_PAYMENT, true, new MuSigDepositTxStatus("ab".repeat(32), 5, 104),
                Optional.empty(), Optional.empty());
        assertThat(noDeposit.blocker()).contains(MuSigOwnWarningTxEligibility.Blocker.DEPOSIT_NOT_CONFIRMED);
        assertThat(noNetwork.blocker()).contains(MuSigOwnWarningTxEligibility.Blocker.NETWORK_UNKNOWN);

        for (MuSigOwnWarningTxEligibility.Eligibility eligibility : List.of(noDeposit, noNetwork)) {
            String own = ownWarningTxBoxText(eligibility, OWN_BAN);
            assertThat(own).contains("As your profile is banned");
            assertNoSilenceCriterion(own);

            String peer = ownWarningTxBoxText(eligibility, PEER_BAN);
            assertThat(peer).contains("request mediation and follow the advice of the mediator");
            assertNoChatOrSilenceUnderAPeerBan(peer);

            assertThat(ownWarningTxBoxText(eligibility, NO_BAN)).startsWith("If your trade peer stops answering");
        }
    }

    private static String ownWarningTxBoxText(MuSigOwnWarningTxEligibility.Eligibility eligibility,
                                              MuSigTradeStateController.TradeBan ban) {
        return MuSigTradeStateController.ownWarningTxBox(MuSigTradeState.BUYER_INITIATED_PAYMENT, true, eligibility,
                MuSigOwnWarningTxOutcome.NONE, ban).orElseThrow().text();
    }

    // A regtest deposit at height 100 (W 5): the first tip of the Warning Tx is 104
    private static MuSigOwnWarningTxEligibility.Eligibility eligibility(MuSigTradeState state, int tip) {
        return MuSigOwnWarningTxEligibility.check(state, state != MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT
                        && state != MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                new MuSigDepositTxStatus("ab".repeat(32), tip - 99, tip), Optional.empty(),
                Optional.of(BitcoinNetwork.REGTEST));
    }
}
