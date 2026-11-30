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

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradePhaseBoxTest {
    @AfterEach
    void resetTransitions() {
        Transitions.setSettingsService(null);
    }

    // Every state, so that a new state needs a decision here and in the phase box
    private static final Map<MuSigTradeState, Optional<Integer>> EXPECTED_PHASE = Map.ofEntries(
            Map.entry(MuSigTradeState.UNSPECIFIED, Optional.empty()),
            Map.entry(MuSigTradeState.INIT, Optional.of(0)),
            Map.entry(MuSigTradeState.TAKER_INITIALIZED_TRADE, Optional.of(0)),
            Map.entry(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, Optional.of(0)),
            Map.entry(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES, Optional.of(0)),
            Map.entry(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX, Optional.of(0)),
            Map.entry(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX, Optional.of(0)),
            Map.entry(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, Optional.of(0)),
            Map.entry(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX, Optional.of(0)),
            Map.entry(MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD, Optional.of(0)),
            Map.entry(MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.of(1)),
            Map.entry(MuSigTradeState.BUYER_INITIATED_PAYMENT, Optional.of(2)),
            Map.entry(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, Optional.of(2)),
            Map.entry(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT, Optional.of(2)),
            Map.entry(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, Optional.empty()),
            // The Warning path keeps the phase which the trade showed (warning-path.md)
            Map.entry(MuSigTradeState.OWN_WARNING_TX_POSTED, Optional.empty()),
            Map.entry(MuSigTradeState.PEERS_WARNING_TX_SEEN, Optional.empty()),
            Map.entry(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.SELLER_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.OWN_CLAIM_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.PENALTY_CLOSED_TRADE, Optional.of(3)),
            Map.entry(MuSigTradeState.FAILED, Optional.empty()),
            Map.entry(MuSigTradeState.FAILED_AT_PEER, Optional.empty()));

    @Test
    void everyStateHasAPhaseOrKeepsTheShownOne() {
        assertThat(EXPECTED_PHASE.keySet()).containsExactlyInAnyOrder(MuSigTradeState.values());

        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(MuSigTradePhaseBox.findPhaseIndex(state)).as("Phase of %s", state)
                    .isEqualTo(EXPECTED_PHASE.get(state));
        }
    }

    // The node refuses a mediation request of a banned profile (trade-restrictions.md rule 1c, own ban)
    @Test
    void theMediationRequestIsDisabledWhileTheOwnProfileIsBanned() {
        AtomicReference<MuSigTradePhaseBox> phaseBox = new AtomicReference<>();
        // The view reads the animation setting
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = new MuSigTradePhaseBox(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
            phaseBox.set(box);
            assertThat(box.isRequestMediationDisabled()).isFalse();
            box.setMyProfileBanned(true);
            assertThat(box.isRequestMediationDisabled()).isTrue();
            box.setMyProfileBanned(false);
            assertThat(box.isRequestMediationDisabled()).isFalse();
            box.setMyProfileBanned(true);
            box.reset();
            assertThat(box.isRequestMediationDisabled()).isFalse();
        });
        assertThat(phaseBox.get()).isNotNull();
    }

    // A disabled button shows no tooltip, so a screen reader names the reason of the ban
    @Test
    void theButtonOfTheMediationRequestIsDisabledWithItsReasonWhileTheOwnProfileIsBanned() {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        AtomicReference<Button> checkedButton = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = new MuSigTradePhaseBox(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
            // The view binds its controls when its scene has a window
            Stage stage = new Stage();
            stage.setScene(new Scene(box.getRoot()));
            Button button = box.getRequestMediationButton();
            checkedButton.set(button);
            assertThat(button.isDisabled()).isFalse();
            assertThat(button.getAccessibleHelp()).isNull();

            box.setMyProfileBanned(true);
            assertThat(button.isDisabled()).isTrue();
            assertThat(button.getAccessibleHelp())
                    .isEqualTo(Res.get("muSig.trade.requestMediation.myProfileBanned"));

            box.setMyProfileBanned(false);
            assertThat(button.isDisabled()).isFalse();
            assertThat(button.getAccessibleHelp()).isNull();
        });
        assertThat(checkedButton.get()).isNotNull();
    }

    // MuSigTradeDisputeService sends no mediation request before the contract signature of the peer arrived (the
    // maker gets it with message A, the taker with message B), as the mediator needs both. The button says so instead
    // of a click which does nothing.
    @Test
    void theMediationRequestIsDisabledWithItsReasonUntilThePeerSignedTheContract() {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Observable<MuSigTradeState> state = new Observable<>(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigTrade trade = spy(MuSigDesktopTestTrades.takersTrade("phase-box-setup"));
        doReturn(state).when(trade).tradeStateObservable();
        AtomicReference<MuSigTradePhaseBox> phaseBox = new AtomicReference<>();
        String reason = Res.get("muSig.trade.requestMediation.peersContractSignatureMissing");

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = new MuSigTradePhaseBox(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
            phaseBox.set(box);
            Stage stage = new Stage();
            stage.setScene(new Scene(box.getRoot()));
            box.setMuSigTrade(trade);
        });
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = phaseBox.get();
            assertThat(box.isRequestMediationDisabled()).isTrue();
            assertThat(box.getRequestMediationButton().getAccessibleHelp()).isEqualTo(reason);
            assertThat(box.getRequestMediationReasonLabel().getText()).isEqualTo(reason);
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isTrue();
        });

        state.set(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = phaseBox.get();
            assertThat(box.isRequestMediationDisabled()).isFalse();
            assertThat(box.getRequestMediationButton().getAccessibleHelp()).isNull();
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isFalse();
            box.reset();
            assertThat(box.isRequestMediationDisabled()).isFalse();
        });
    }

    // The maker gets the contract signature of the taker with message A, so its first state has none either
    @Test
    void theMakersMediationRequestIsDisabledWithItsReasonBeforeMessageA() {
        MuSigTradePhaseBox box = showTradeIn(MuSigDesktopTestTrades.makersTrade("phase-box-maker-init", false),
                MuSigTradeState.INIT);
        String reason = Res.get("muSig.trade.requestMediation.peersContractSignatureMissing");

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(box.isRequestMediationDisabled()).isTrue();
            assertThat(box.getRequestMediationButton().getAccessibleHelp()).isEqualTo(reason);
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isTrue();
        });
    }

    // The own ban line explains the disabled button, so the line about the missing signature gives way
    @Test
    void theOwnBanTakesThePlaceOfTheMissingSignatureAsTheReason() {
        MuSigTradePhaseBox box = showTradeIn(MuSigDesktopTestTrades.takersTrade("phase-box-setup-own-ban"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            box.setMyProfileBanned(true);
            assertThat(box.isRequestMediationDisabled()).isTrue();
            assertThat(box.getRequestMediationButton().getAccessibleHelp())
                    .isEqualTo(Res.get("muSig.trade.requestMediation.myProfileBanned"));
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isFalse();
        });
    }

    // In a setup state the ban line of the trade peer says that mediation is not available for the trade, as the peer
    // cannot sign the contract while the ban lasts. A line which says that mediation comes once the peer signed would
    // contradict it.
    @Test
    void thePeerBanTakesThePlaceOfTheMissingSignatureAsTheReason() {
        MuSigTradePhaseBox box = showTradeIn(MuSigDesktopTestTrades.takersTrade("phase-box-setup-peer-ban"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            box.setPeerBanned(true);
            assertThat(box.isRequestMediationDisabled()).isTrue();
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isFalse();
            assertThat(box.getRequestMediationButton().getAccessibleHelp())
                    .isEqualTo(Res.get("muSig.trade.requestMediation.peerBannedSetup"));

            box.setPeerBanned(false);
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isTrue();
            assertThat(box.getRequestMediationButton().getAccessibleHelp())
                    .isEqualTo(Res.get("muSig.trade.requestMediation.peersContractSignatureMissing"));

            box.setPeerBanned(true);
            box.reset();
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isFalse();
        });
    }

    // The node refuses the mediation request of a banned profile in every state, so the own ban names the reason also
    // while the peer is banned in a setup state
    @Test
    void theOwnBanOutranksThePeerBanAsTheReasonInASetupState() {
        MuSigTradePhaseBox box = showTradeIn(MuSigDesktopTestTrades.takersTrade("phase-box-setup-both-bans"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            box.setPeerBanned(true);
            box.setMyProfileBanned(true);
            assertThat(box.isRequestMediationDisabled()).isTrue();
            assertThat(box.getRequestMediationReasonLabel().isVisible()).isFalse();
            assertThat(box.getRequestMediationButton().getAccessibleHelp())
                    .isEqualTo(Res.get("muSig.trade.requestMediation.myProfileBanned"));
        });
    }

    // A box in a window, showing the trade in the given state
    private static MuSigTradePhaseBox showTradeIn(MuSigTrade muSigTrade, MuSigTradeState tradeState) {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        MuSigTrade trade = spy(muSigTrade);
        doReturn(new Observable<>(tradeState)).when(trade).tradeStateObservable();
        AtomicReference<MuSigTradePhaseBox> phaseBox = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = new MuSigTradePhaseBox(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
            phaseBox.set(box);
            Stage stage = new Stage();
            stage.setScene(new Scene(box.getRoot()));
            box.setMuSigTrade(trade);
        });
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(phaseBox.get()).isNotNull();
        return phaseBox.get();
    }

    // The remaining time of a trade which ended means nothing, so its clock stops. The states are listed, so that a
    // change of isFinalState shows here.
    // warning-path.md: the regular phases end with the Warning Tx, so the box shows none of them
    @Test
    void theWarningPathShowsNoPhase() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            boolean onTheWarningPath = state == MuSigTradeState.OWN_WARNING_TX_POSTED
                    || state == MuSigTradeState.PEERS_WARNING_TX_SEEN;
            assertThat(MuSigTradePhaseBox.showsPhases(state)).as(state.name()).isEqualTo(!onTheWarningPath);
            // Its deadlines are blocks, which the Warning path step shows, so the trade period is hidden too
            assertThat(MuSigTradePhaseBox.showsTradePeriod(state)).as(state.name()).isEqualTo(!onTheWarningPath);
        }
    }

    // The trade period also stops on the Warning path (warning-path.md rule 17), where it would run out while the
    // block deadlines of the step still hold
    @Test
    void theClockRunsUntilTheTradeEnded() {
        Set<MuSigTradeState> clockStopped = EnumSet.of(MuSigTradeState.BUYER_CLOSED_TRADE,
                MuSigTradeState.SELLER_CLOSED_TRADE,
                MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
                MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
                MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
                MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
                MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
                MuSigTradeState.PENALTY_CLOSED_TRADE,
                MuSigTradeState.FAILED,
                MuSigTradeState.FAILED_AT_PEER,
                MuSigTradeState.OWN_WARNING_TX_POSTED,
                MuSigTradeState.PEERS_WARNING_TX_SEEN);
        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(MuSigTradePhaseBox.isTradePeriodRunning(state)).as("Clock in %s", state)
                    .isEqualTo(!clockStopped.contains(state));
        }
    }

    // BU-42: the update of a state change is queued for the UI thread. If the user selected another trade meanwhile,
    // the queued update must not move the phase of the trade which is shown now.
    @Test
    void aStateChangeOfATradeWhichIsNoLongerShownKeepsThePhaseOfTheShownTrade() {
        Observable<MuSigTradeState> stateOfFirst = new Observable<>(MuSigTradeState.INIT);
        MuSigTrade first = spy(MuSigDesktopTestTrades.takersTrade("phase-box-first"));
        doReturn(stateOfFirst).when(first).tradeStateObservable();
        MuSigTrade shown = MuSigDesktopTestTrades.takersTrade("phase-box-shown");
        AtomicReference<MuSigTradePhaseBox> phaseBox = new AtomicReference<>();
        // The phase change animates and reads the animation setting
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradePhaseBox box = new MuSigTradePhaseBox(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
            phaseBox.set(box);
            box.setMuSigTrade(first);
            // A state change from another thread queues its update
            Thread stateChange = new Thread(() -> stateOfFirst.set(MuSigTradeState.DEPOSIT_TX_CONFIRMED));
            stateChange.start();
            try {
                stateChange.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            // Otherwise the state did not change and the test would not exercise the queued update
            assertThat(stateChange.isAlive()).isFalse();
            box.setMuSigTrade(shown);
        });
        WaitForAsyncUtils.waitForFxEvents();

        int phaseOfShown = MuSigTradePhaseBox.findPhaseIndex(shown.getTradeState()).orElseThrow();
        assertThat(phaseOfShown).isNotEqualTo(MuSigTradePhaseBox.findPhaseIndex(MuSigTradeState.DEPOSIT_TX_CONFIRMED)
                .orElseThrow());
        assertThat(phaseBox.get().getPhaseIndex()).isEqualTo(phaseOfShown);
    }
}
