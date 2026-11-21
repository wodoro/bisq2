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
import bisq.i18n.Res;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus.SendState;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class MuSigTradeStateControllerTest {
    private static final String TX_ID = "ab".repeat(32);

    // Every test reads texts, so none depends on another test having loaded the bundles first
    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    // ADR-0006: the trader sees its signed custom payout until it closes, and how a lost conflict ended the trade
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
                Optional.empty())).isEmpty();
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.SIGNING,
                Optional.empty())).contains(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
        for (MuSigStepDecision decision : List.of(MuSigStepDecision.RETRY, MuSigStepDecision.RECONCILE)) {
            assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                    Optional.of(decision)))
                    .as("kept with %s, also from before a restart", decision)
                    .contains(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
        }
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.NONE,
                Optional.of(MuSigStepDecision.ALERT)))
                .as("kept with the alert, which runs again only at the next start")
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.alert"));
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.alert")).doesNotContain("by itself");
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(MuSigCustomPayoutAcceptance.REFUSED,
                Optional.empty())).contains(Res.get("muSig.trade.pending.customPayout.acceptance.refused"));
        // The trade never replaces a stored mediation result (ADR-0006 D2), so the text points to the rejection with
        // arbitration and not to a changed suggestion (WP-14 S2-5)
        assertThat(Res.get("muSig.trade.pending.customPayout.acceptance.refused"))
                .doesNotContain("adjust").contains("Reject it and request arbitration");
        assertThat(MuSigTradeStateController.customPayoutAcceptanceText(
                MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW, Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.acceptance.refusedFeeTooLow"));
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
            if (failure != TradeProtocolFailure.DEPOSIT_TIMED_OUT && failure != TradeProtocolFailure.INSUFFICIENT_FUNDS) {
                assertThat(MuSigTradeStateController.findFailureText(failure, false)).as(failure.name()).isEmpty();
            }
        }
        assertThat(MuSigTradeStateController.findFailureText(null, true)).isEmpty();
    }

    // step-failures.md rule 5: a setup which the wallet could not fund before SETUP_TTL is an expected failure with a
    // text of its own instead of the English reason for the log
    @Test
    void anUnfundedSetupHasItsOwnFailureText() {
        Res.setAndApplyLanguageTag("en");

        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.INSUFFICIENT_FUNDS, false))
                .hasValueSatisfying(text -> assertThat(text).contains("enough funds", "reserve", "expired")
                        .doesNotContain("SETUP_TTL"));
        assertThat(MuSigTradeStateController.findFailureText(TradeProtocolFailure.INSUFFICIENT_FUNDS, true))
                .hasValueSatisfying(text -> assertThat(text).startsWith("Your peer reports"));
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
}
