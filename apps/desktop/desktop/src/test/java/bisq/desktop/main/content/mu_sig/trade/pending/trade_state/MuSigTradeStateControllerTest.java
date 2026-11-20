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

import bisq.i18n.Res;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeStateControllerTest {
    private static final String TX_ID = "ab".repeat(32);

    // ADR-0006: the trader sees its signed custom payout until it closes, and how a lost conflict ended the trade
    @Test
    void theCustomPayoutTextFollowsTheDaemonsStatus() {
        Optional<String> myTxId = Optional.of(TX_ID);

        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                Optional.empty(), Optional.empty())).isEmpty();
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.empty(), myTxId))
                .contains(Res.get("muSig.trade.pending.customPayout.signed", TX_ID))
                // MessageFormat drops a single quote and everything up to the next one, the argument included
                .hasValueSatisfying(text -> assertThat(text).contains(TX_ID).contains("mediator's"));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
                Optional.of(status("Deposit", Optional.empty(), true)), Optional.empty()))
                .contains(Res.get("muSig.trade.pending.customPayout.sent", TX_ID));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Custom", Optional.empty(), false)), myTxId))
                .contains(Res.get("muSig.trade.pending.customPayout.closed", TX_ID));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Forced", Optional.of("ConflictingSwap"), false)), myTxId))
                .contains(Res.get("muSig.trade.pending.customPayout.conflictingSwap"));
        assertThat(MuSigTradeStateController.customPayoutBannerText(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
                Optional.of(status("TradeClosed:Custom", Optional.of("ConflictingCustomPayout"), false)), myTxId))
                .contains(Res.get("muSig.trade.pending.customPayout.conflictingCustomPayout"));
    }

    private static MuSigDaemonTradeStatus status(String state, Optional<String> errorState, boolean finalized) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, errorState, 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(TX_ID, 120_000, 80_000, 2, finalized,
                        MuSigDaemonTradeStatus.SendState.SIGNED)));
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
}
