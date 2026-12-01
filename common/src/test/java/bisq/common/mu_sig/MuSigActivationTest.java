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

package bisq.common.mu_sig;

import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigActivation.Actions;
import bisq.common.mu_sig.MuSigActivation.Blocker;
import bisq.common.mu_sig.MuSigActivation.Inputs;
import bisq.common.mu_sig.MuSigActivation.RunMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static bisq.common.mu_sig.MuSigReleasePhase.BETA;
import static bisq.common.mu_sig.MuSigReleasePhase.DEV;
import static bisq.common.mu_sig.MuSigReleasePhase.GA;
import static org.assertj.core.api.Assertions.assertThat;

class MuSigActivationTest {
    private static final String VERSION = "2.0.0";
    private static final long DATE = 1_800_000_000_000L;
    private static final long BEFORE = DATE - 1;

    // Daemon network values of the truth table; empty is a daemon that is unreachable or cannot report.
    private static final List<Optional<BitcoinNetwork>> NETWORKS = List.of(
            Optional.of(BitcoinNetwork.REGTEST),
            Optional.of(BitcoinNetwork.TESTNET),
            Optional.of(BitcoinNetwork.MAINNET),
            Optional.empty());
    private static final List<Optional<MuSigReleasePhase>> CONSENTS = List.of(Optional.empty(), Optional.of(BETA), Optional.of(GA));

    /* --------------------------------------------------------------------- */
    // INV-0008-10: truth table of isMuSigAvailable
    /* --------------------------------------------------------------------- */

    @Test
    void availabilityIsTrueOnlyInTheRowsOfTheDecision() {
        int rows = 0;
        int availableRows = 0;
        for (Inputs inputs : allRows()) {
            boolean expected = expectedByTheDecision(inputs);
            assertThat(MuSigActivation.isMuSigAvailable(inputs)).as(inputs.toString()).isEqualTo(expected);
            assertThat(MuSigActivation.findBlocker(inputs).isEmpty()).as(inputs.toString()).isEqualTo(expected);
            rows++;
            if (expected) {
                availableRows++;
            }
        }
        // 3 phases x 2 dev mode x 4 networks x 3 dates x 2 legacy x 3 consents x 2 support
        assertThat(rows).isEqualTo(864);
        assertThat(availableRows).isPositive();
    }

    // The rule as bisq-musig ADR-0008 D5 states it, written independently of the implementation's order of checks.
    private static boolean expectedByTheDecision(Inputs in) {
        if (in.daemonInfo().isEmpty() || !in.daemonInfo().get().supports(in.protocolVersion())) {
            return false;
        }
        BitcoinNetwork network = in.daemonInfo().get().getNetwork();
        boolean devBranch = in.devMode() && network != BitcoinNetwork.MAINNET && in.activatedInDevMode();
        boolean releaseBranch = !in.devMode()
                && (in.releasePhase() == BETA || in.releasePhase() == GA)
                && in.activationDate().isPresent() && in.now() >= in.activationDate().get()
                && network == BitcoinNetwork.MAINNET
                && in.consentPhase().equals(Optional.of(in.releasePhase()));
        return devBranch || releaseBranch;
    }

    @Test
    void devModeWithAMainnetDaemonIsNeverAvailable() {
        allRows().stream()
                .filter(Inputs::devMode)
                .filter(in -> network(in).equals(Optional.of(BitcoinNetwork.MAINNET)))
                .forEach(in -> assertThat(MuSigActivation.isMuSigAvailable(in)).as(in.toString()).isFalse());
    }

    @Test
    void devModeWithARegtestDaemonAndTheLegacyFlagIsAvailableInEveryPhaseAndAtEveryDate() {
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            for (Optional<Long> date : List.of(Optional.<Long>empty(), Optional.of(DATE))) {
                Inputs inputs = new Inputs(true, phase, date, BEFORE, daemon(BitcoinNetwork.REGTEST, VERSION), VERSION,
                        true, Optional.empty());
                assertThat(MuSigActivation.isMuSigAvailable(inputs)).as(inputs.toString()).isTrue();
            }
        }
    }

    @Test
    void anUnknownDaemonIsNeverAvailable() {
        allRows().stream()
                .filter(in -> in.daemonInfo().isEmpty())
                .forEach(in -> assertThat(MuSigActivation.findBlocker(in)).as(in.toString())
                        .contains(Blocker.DAEMON_UNKNOWN));
    }

    /* --------------------------------------------------------------------- */
    // Each criterion fails closed with its own reason
    /* --------------------------------------------------------------------- */

    @Test
    void releaseRowWithEveryCriterionMetIsAvailable() {
        assertThat(MuSigActivation.findBlocker(releaseRow())).isEmpty();
    }

    @Test
    void eachReleaseCriterionFailsClosedWithItsReason() {
        Inputs ok = releaseRow();
        assertThat(blocker(withDaemon(ok, Optional.empty()))).contains(Blocker.DAEMON_UNKNOWN);
        assertThat(blocker(withDaemon(ok, daemon(BitcoinNetwork.MAINNET, "1.0.0")))).contains(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
        assertThat(blocker(withPhase(ok, DEV))).contains(Blocker.DEV_PHASE);
        assertThat(blocker(withDate(ok, Optional.empty()))).contains(Blocker.ACTIVATION_DATE_NOT_SET);
        assertThat(blocker(withNow(ok, BEFORE))).contains(Blocker.BEFORE_ACTIVATION_DATE);
        assertThat(blocker(withDaemon(ok, daemon(BitcoinNetwork.REGTEST, VERSION)))).contains(Blocker.NETWORK_NOT_MAINNET);
        assertThat(blocker(withDaemon(ok, daemon(BitcoinNetwork.TESTNET, VERSION)))).contains(Blocker.NETWORK_NOT_MAINNET);
        assertThat(blocker(withConsent(ok, Optional.empty()))).contains(Blocker.NO_CONSENT_FOR_PHASE);
    }

    @Test
    void eachDevModeCriterionFailsClosedWithItsReason() {
        Inputs ok = new Inputs(true, BETA, Optional.empty(), DATE, daemon(BitcoinNetwork.REGTEST, VERSION), VERSION,
                true, Optional.empty());
        assertThat(blocker(ok)).isEmpty();
        assertThat(blocker(withDaemon(ok, Optional.empty()))).contains(Blocker.DAEMON_UNKNOWN);
        assertThat(blocker(withDaemon(ok, daemon(BitcoinNetwork.REGTEST, "1.0.0")))).contains(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
        assertThat(blocker(withDaemon(ok, daemon(BitcoinNetwork.MAINNET, VERSION)))).contains(Blocker.MAINNET_IN_DEV_MODE);
        assertThat(blocker(withLegacyFlag(ok, false))).contains(Blocker.NOT_ACTIVATED_IN_DEV_MODE);
    }

    // musigd GetInfo readiness: no trade wallet, or a network on which the daemon refuses trades (ADR-0009 D5)
    @Test
    void aDaemonWhichCannotRunTradesBlocksInBothModesAfterTheVersionCheck() {
        Optional<MuSigDaemonInfo> notReadyRegtest = Optional.of(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of(VERSION), false));
        Optional<MuSigDaemonInfo> notReadyMainnet = Optional.of(new MuSigDaemonInfo(BitcoinNetwork.MAINNET, Set.of(VERSION), false));
        Inputs devOk = new Inputs(true, BETA, Optional.empty(), DATE, daemon(BitcoinNetwork.REGTEST, VERSION), VERSION,
                true, Optional.empty());

        assertThat(blocker(withDaemon(devOk, notReadyRegtest))).contains(Blocker.DAEMON_NOT_READY);
        assertThat(blocker(withDaemon(releaseRow(), notReadyMainnet))).contains(Blocker.DAEMON_NOT_READY);
        assertThat(blocker(withDaemon(devOk, Optional.of(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of("1.0.0"), false)))))
                .contains(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
    }

    // When several criteria fail, the reason is the first of them in the order of the Blocker enum.
    @Test
    void findBlockerReportsTheFirstUnmetCriterionInOrder() {
        Inputs ok = releaseRow();
        Optional<MuSigDaemonInfo> regtest = daemon(BitcoinNetwork.REGTEST, VERSION);
        assertThat(blocker(withConsent(withDate(withPhase(withDaemon(ok, Optional.empty()), DEV), Optional.empty()),
                Optional.empty()))).contains(Blocker.DAEMON_UNKNOWN);
        assertThat(blocker(withPhase(withDaemon(ok, daemon(BitcoinNetwork.MAINNET, "1.0.0")), DEV)))
                .contains(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
        assertThat(blocker(withDate(withPhase(ok, DEV), Optional.empty()))).contains(Blocker.DEV_PHASE);
        assertThat(blocker(withDaemon(withDate(ok, Optional.empty()), regtest))).contains(Blocker.ACTIVATION_DATE_NOT_SET);
        assertThat(blocker(withNow(withDaemon(ok, regtest), BEFORE))).contains(Blocker.BEFORE_ACTIVATION_DATE);
        assertThat(blocker(withConsent(withDaemon(ok, regtest), Optional.empty()))).contains(Blocker.NETWORK_NOT_MAINNET);

        Inputs devOk = new Inputs(true, BETA, Optional.empty(), DATE, regtest, VERSION, true, Optional.empty());
        assertThat(blocker(withDaemon(devOk, daemon(BitcoinNetwork.MAINNET, "1.0.0"))))
                .contains(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
        assertThat(blocker(withLegacyFlag(withDaemon(devOk, daemon(BitcoinNetwork.MAINNET, VERSION)), false)))
                .contains(Blocker.MAINNET_IN_DEV_MODE);
    }

    @Test
    void aDaemonThatSupportsSeveralVersionsIsAvailableIfOneIsThisVersion() {
        Optional<MuSigDaemonInfo> daemon = Optional.of(new MuSigDaemonInfo(BitcoinNetwork.MAINNET, Set.of("1.0.0", VERSION), true));
        assertThat(blocker(withDaemon(releaseRow(), daemon))).isEmpty();
    }

    @Test
    void theShippedActivationDateIsNotSet() {
        // Maintainers set the date with the release that enters BETA (ADR-0008 D5 criterion 6). Update this test
        // together with the ratification of the activation decision in activation.md.
        assertThat(MuSigActivation.ACTIVATION_DATE)
                .as("Setting the activation date opens MuSig trading and the dispute agent services outside dev mode."
                        + " The code does not check these preconditions of the activation decision in activation.md:"
                        + " DepositTx confirmation from the chain (ADR-0005, criterion 2), complete arbitrator checks"
                        + " (criterion 3), musigd GetInfo in place of MuSigDaemonInfo.untilReported (criteria 4 and 8),"
                        + " daemon launcher and committed marker (criterion 9).")
                .isEmpty();
    }

    @Test
    void outsideDevModeTheShippedBuildIsNotAvailableWhateverTheDaemonReports() {
        boolean wasDevMode = DevMode.isDevMode();
        try {
            DevMode.setDevMode(false);
            for (Optional<BitcoinNetwork> network : NETWORKS) {
                for (Optional<MuSigReleasePhase> consent : CONSENTS) {
                    Inputs inputs = MuSigActivation.currentInputs(network.flatMap(n -> daemon(n, VERSION)), VERSION,
                            true, consent);
                    assertThat(inputs.devMode()).isFalse();
                    assertThat(inputs.releasePhase()).isEqualTo(MuSigReleasePhase.RELEASE);
                    assertThat(MuSigActivation.isMuSigAvailable(inputs)).as(inputs.toString()).isFalse();
                }
            }
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    /* --------------------------------------------------------------------- */
    // INV-0008-18 (policy part): the legacy flag and the consent of another phase do not count
    /* --------------------------------------------------------------------- */

    @Test
    void theLegacyFlagWithoutConsentDoesNotActivateARelease() {
        Inputs legacyOnly = withConsent(releaseRow(), Optional.empty());
        assertThat(legacyOnly.activatedInDevMode()).isTrue();
        assertThat(MuSigActivation.isMuSigAvailable(legacyOnly)).isFalse();
    }

    @Test
    void consentGivenInBetaCountsInBetaButNotInGa() {
        Inputs beta = withConsent(withPhase(releaseRow(), BETA), Optional.of(BETA));
        assertThat(MuSigActivation.isMuSigAvailable(beta)).isTrue();
        Inputs ga = withPhase(beta, GA);
        assertThat(MuSigActivation.findBlocker(ga)).contains(Blocker.NO_CONSENT_FOR_PHASE);
        assertThat(MuSigActivation.isMuSigAvailable(withConsent(ga, Optional.of(GA)))).isTrue();
    }

    @Test
    void consentDoesNotCountInDevMode() {
        Inputs devModeWithConsentOnly = new Inputs(true, BETA, Optional.of(DATE), DATE,
                daemon(BitcoinNetwork.REGTEST, VERSION), VERSION, false, Optional.of(BETA));
        assertThat(MuSigActivation.findBlocker(devModeWithConsentOnly)).contains(Blocker.NOT_ACTIVATED_IN_DEV_MODE);
    }

    /* --------------------------------------------------------------------- */
    // Phase transitions
    /* --------------------------------------------------------------------- */

    @Test
    void phaseTransitionsOfAReleaseFollowTheDate() {
        Inputs beforeDate = withNow(releaseRow(), BEFORE);
        assertThat(MuSigActivation.isMuSigAvailable(beforeDate)).isFalse();
        assertThat(MuSigActivation.isMuSigAvailable(withNow(beforeDate, DATE))).isTrue();
        // A rollback release ships an earlier phase: DEV never runs outside dev mode.
        assertThat(MuSigActivation.findBlocker(withPhase(releaseRow(), DEV))).contains(Blocker.DEV_PHASE);
    }

    /* --------------------------------------------------------------------- */
    // INV-0008-11 (policy part): dev shortcuts
    /* --------------------------------------------------------------------- */

    @Test
    void devShortcutsNeedDevModeAndAKnownTestNetworkDaemon() {
        assertThat(MuSigActivation.devShortcutsAllowed(true, daemon(BitcoinNetwork.REGTEST, VERSION))).isTrue();
        assertThat(MuSigActivation.devShortcutsAllowed(true, daemon(BitcoinNetwork.TESTNET, VERSION))).isTrue();
        assertThat(MuSigActivation.devShortcutsAllowed(true, daemon(BitcoinNetwork.MAINNET, VERSION))).isFalse();
        assertThat(MuSigActivation.devShortcutsAllowed(true, Optional.empty())).isFalse();
        for (Optional<BitcoinNetwork> network : NETWORKS) {
            assertThat(MuSigActivation.devShortcutsAllowed(false, network.flatMap(n -> daemon(n, VERSION)))).isFalse();
        }
    }

    @Test
    void disputeAgentServicesRunInDevModeOrInAReleasePhaseAfterTheDate() {
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(MuSigActivation.disputeAgentServicesEnabled(true, phase, Optional.empty(), BEFORE)).isTrue();
        }
        assertThat(MuSigActivation.disputeAgentServicesEnabled(false, DEV, Optional.of(DATE), DATE)).isFalse();
        assertThat(MuSigActivation.disputeAgentServicesEnabled(false, BETA, Optional.empty(), DATE)).isFalse();
        assertThat(MuSigActivation.disputeAgentServicesEnabled(false, BETA, Optional.of(DATE), BEFORE)).isFalse();
        assertThat(MuSigActivation.disputeAgentServicesEnabled(false, BETA, Optional.of(DATE), DATE)).isTrue();
        assertThat(MuSigActivation.disputeAgentServicesEnabled(false, GA, Optional.of(DATE), DATE)).isTrue();
    }

    // The daemon info is needed wherever findBlocker can return no blocker: dev mode, or the release branch with a date
    @Test
    void theDaemonInfoIsNeededOnlyWhereMuSigCanBecomeAvailable() {
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(MuSigActivation.daemonInfoNeeded(true, phase, Optional.empty())).isTrue();
            assertThat(MuSigActivation.daemonInfoNeeded(false, phase, Optional.empty())).isFalse();
        }
        assertThat(MuSigActivation.daemonInfoNeeded(false, DEV, Optional.of(DATE))).isFalse();
        assertThat(MuSigActivation.daemonInfoNeeded(false, BETA, Optional.of(DATE))).isTrue();
        assertThat(MuSigActivation.daemonInfoNeeded(false, GA, Optional.of(DATE))).isTrue();
    }

    @Test
    void theShippedBuildAsksNoDaemonOutsideDevMode() {
        boolean wasDevMode = DevMode.isDevMode();
        try {
            DevMode.setDevMode(false);
            assertThat(MuSigActivation.daemonInfoNeeded()).isFalse();
            DevMode.setDevMode(true);
            assertThat(MuSigActivation.daemonInfoNeeded()).isTrue();
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    @Test
    void theShippedBuildRunsNoDisputeAgentServiceOutsideDevMode() {
        boolean wasDevMode = DevMode.isDevMode();
        try {
            DevMode.setDevMode(false);
            assertThat(MuSigActivation.disputeAgentServicesEnabled()).isFalse();
            DevMode.setDevMode(true);
            assertThat(MuSigActivation.disputeAgentServicesEnabled()).isTrue();
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    /* --------------------------------------------------------------------- */
    // Wind-down (ADR-0008 D6, INV-0008-13 policy part)
    /* --------------------------------------------------------------------- */

    @Test
    void everyRunModeIsReachable() {
        Set<RunMode> reached = new HashSet<>();
        for (boolean available : new boolean[]{true, false}) {
            for (boolean running : new boolean[]{true, false}) {
                for (boolean hasOpenTrades : new boolean[]{true, false}) {
                    reached.add(MuSigActivation.decideRunMode(available, running, false, hasOpenTrades));
                }
            }
        }
        assertThat(reached).containsExactlyInAnyOrder(RunMode.values());
    }

    @Test
    void availableAlwaysRunsUnlessTheStartFailed() {
        assertThat(MuSigActivation.decideRunMode(true, true, false, true)).isEqualTo(RunMode.RUN);
        assertThat(MuSigActivation.decideRunMode(true, true, false, false)).isEqualTo(RunMode.RUN);
        assertThat(MuSigActivation.decideRunMode(true, false, false, true)).isEqualTo(RunMode.RUN);
        assertThat(MuSigActivation.decideRunMode(true, false, false, false)).isEqualTo(RunMode.RUN);
    }

    @Test
    void losingAvailabilityWithOpenTradesWindsDownAndWithoutStops() {
        assertThat(MuSigActivation.decideRunMode(false, true, false, true)).isEqualTo(RunMode.WIND_DOWN);
        assertThat(MuSigActivation.decideRunMode(false, true, false, false)).isEqualTo(RunMode.STOP);
    }

    @Test
    void storedTradesAloneDoNotStartMuSig() {
        // Starting for stored trades is the launcher's rule (ADR-0009 D7); the gate never starts a stopped node.
        assertThat(MuSigActivation.decideRunMode(false, false, false, true)).isEqualTo(RunMode.STOP);
        assertThat(MuSigActivation.decideRunMode(false, false, false, false)).isEqualTo(RunMode.STOP);
    }

    // A failed start allows no new trades and is not retried while MuSig stays available, so that a start that keeps
    // failing does not repeat without end. Switching MuSig off stops the services, so that the next switch on retries.
    @Test
    void aFailedStartWindsDownWhileAvailableAndStopsWhenSwitchedOff() {
        assertThat(MuSigActivation.decideRunMode(true, true, true, false)).isEqualTo(RunMode.WIND_DOWN);
        assertThat(MuSigActivation.decideRunMode(true, true, true, true)).isEqualTo(RunMode.WIND_DOWN);
        assertThat(MuSigActivation.decideRunMode(false, true, true, false)).isEqualTo(RunMode.STOP);
        assertThat(MuSigActivation.decideRunMode(false, true, true, true)).isEqualTo(RunMode.WIND_DOWN);

        Actions failed = MuSigActivation.decideActions(RunMode.WIND_DOWN, true, false);
        assertThat(failed.newTradesAllowed()).isFalse();
        assertThat(failed.activate()).isFalse();
        assertThat(failed.deactivate()).isFalse();
    }

    // The node toggles MuSig off without open trades and on again. The stop withdraws the offers; the start of the
    // offer service publishes them again, so the gate passes offersWithdrawn false after a stop and restores nothing.
    @Test
    void aStopWithdrawsTheOffersAndTheNextStartLeavesThemToTheOfferService() {
        Actions stop = MuSigActivation.decideActions(RunMode.STOP, true, false);
        assertThat(stop.withdrawOffers()).isTrue();
        assertThat(stop.deactivate()).isTrue();
        assertThat(stop.newTradesAllowed()).isFalse();
        assertThat(stop.muSigRuns()).isFalse();

        Actions start = MuSigActivation.decideActions(RunMode.RUN, false, false);
        assertThat(start.activate()).isTrue();
        assertThat(start.restoreOffers()).isFalse();
        // Before the services start, so that the trade service accepts the take requests it replays at its start
        assertThat(start.newTradesAllowed()).isTrue();

        Actions activated = MuSigActivation.decideActions(RunMode.RUN, true, false);
        assertThat(activated.restoreOffers()).isFalse();
        assertThat(activated.activate()).isFalse();
        assertThat(activated.newTradesAllowed()).isTrue();
    }

    @Test
    void windDownWithdrawsTheOffersOnceAndKeepsTheServicesRunning() {
        Actions first = MuSigActivation.decideActions(RunMode.WIND_DOWN, true, false);
        assertThat(first.withdrawOffers()).isTrue();
        assertThat(first.newTradesAllowed()).isFalse();
        assertThat(first.muSigRuns()).isTrue();
        assertThat(first.activate()).isFalse();
        assertThat(first.deactivate()).isFalse();

        Actions again = MuSigActivation.decideActions(RunMode.WIND_DOWN, true, true);
        assertThat(again.withdrawOffers()).isFalse();
        assertThat(again.restoreOffers()).isFalse();

        // The last open trade is closed
        Actions stop = MuSigActivation.decideActions(RunMode.STOP, true, true);
        assertThat(stop.withdrawOffers()).isFalse();
        assertThat(stop.deactivate()).isTrue();
    }

    @Test
    void windDownThatBecomesAvailableAgainRestoresTheOffers() {
        Actions run = MuSigActivation.decideActions(RunMode.RUN, true, true);
        assertThat(run.restoreOffers()).isTrue();
        assertThat(run.newTradesAllowed()).isTrue();
        assertThat(run.activate()).isFalse();
    }

    // A node whose services do not run changes nothing; the offer service publishes the own offers when it starts.
    @Test
    void aStoppedNodeChangesNothing() {
        assertThat(MuSigActivation.decideActions(RunMode.STOP, false, false))
                .isEqualTo(new Actions(false, false, false, false, false, false));
        assertThat(MuSigActivation.decideActions(RunMode.STOP, false, true))
                .isEqualTo(new Actions(false, false, false, false, false, false));
    }

    @Test
    void aRunningNodeWithOffersOnTheNetworkOnlyAllowsNewTrades() {
        assertThat(MuSigActivation.decideActions(RunMode.RUN, true, false))
                .isEqualTo(new Actions(true, true, false, false, false, false));
    }

    @Test
    void offersAreNeverWithdrawnAndRestoredInOneStepAndNewTradesNeedRun() {
        for (RunMode mode : RunMode.values()) {
            for (boolean running : new boolean[]{false, true}) {
                for (boolean withdrawn : new boolean[]{false, true}) {
                    Actions actions = MuSigActivation.decideActions(mode, running, withdrawn);
                    assertThat(actions.withdrawOffers() && actions.restoreOffers()).isFalse();
                    assertThat(actions.activate() && actions.deactivate()).isFalse();
                    assertThat(actions.newTradesAllowed()).isEqualTo(mode == RunMode.RUN);
                    assertThat(actions.withdrawOffers()).isEqualTo(mode != RunMode.RUN && running && !withdrawn);
                    assertThat(actions.restoreOffers()).isEqualTo(mode == RunMode.RUN && running && withdrawn);
                }
            }
        }
    }

    /* --------------------------------------------------------------------- */
    // Helpers
    /* --------------------------------------------------------------------- */

    private static List<Inputs> allRows() {
        List<Inputs> rows = new ArrayList<>();
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            for (boolean devMode : new boolean[]{true, false}) {
                for (Optional<BitcoinNetwork> network : NETWORKS) {
                    // date not set, set and not reached, set and reached
                    for (int date = 0; date < 3; date++) {
                        Optional<Long> activationDate = date == 0 ? Optional.empty() : Optional.of(DATE);
                        long now = date == 1 ? BEFORE : DATE;
                        for (boolean legacy : new boolean[]{true, false}) {
                            for (Optional<MuSigReleasePhase> consent : CONSENTS) {
                                for (boolean supported : new boolean[]{true, false}) {
                                    String daemonVersion = supported ? VERSION : "1.0.0";
                                    rows.add(new Inputs(devMode, phase, activationDate, now,
                                            network.flatMap(n -> daemon(n, daemonVersion)), VERSION, legacy, consent));
                                }
                            }
                        }
                    }
                }
            }
        }
        return rows;
    }

    private static Inputs releaseRow() {
        return new Inputs(false, BETA, Optional.of(DATE), DATE, daemon(BitcoinNetwork.MAINNET, VERSION), VERSION,
                true, Optional.of(BETA));
    }

    private static Optional<MuSigDaemonInfo> daemon(BitcoinNetwork network, String version) {
        return Optional.of(new MuSigDaemonInfo(network, Set.of(version), true));
    }

    private static Optional<BitcoinNetwork> network(Inputs in) {
        return in.daemonInfo().map(MuSigDaemonInfo::getNetwork);
    }

    private static Optional<Blocker> blocker(Inputs in) {
        return MuSigActivation.findBlocker(in);
    }

    private static Inputs withDaemon(Inputs in, Optional<MuSigDaemonInfo> daemonInfo) {
        return new Inputs(in.devMode(), in.releasePhase(), in.activationDate(), in.now(), daemonInfo,
                in.protocolVersion(), in.activatedInDevMode(), in.consentPhase());
    }

    private static Inputs withPhase(Inputs in, MuSigReleasePhase phase) {
        return new Inputs(in.devMode(), phase, in.activationDate(), in.now(), in.daemonInfo(),
                in.protocolVersion(), in.activatedInDevMode(), in.consentPhase());
    }

    private static Inputs withDate(Inputs in, Optional<Long> activationDate) {
        return new Inputs(in.devMode(), in.releasePhase(), activationDate, in.now(), in.daemonInfo(),
                in.protocolVersion(), in.activatedInDevMode(), in.consentPhase());
    }

    private static Inputs withNow(Inputs in, long now) {
        return new Inputs(in.devMode(), in.releasePhase(), in.activationDate(), now, in.daemonInfo(),
                in.protocolVersion(), in.activatedInDevMode(), in.consentPhase());
    }

    private static Inputs withLegacyFlag(Inputs in, boolean activatedInDevMode) {
        return new Inputs(in.devMode(), in.releasePhase(), in.activationDate(), in.now(), in.daemonInfo(),
                in.protocolVersion(), activatedInDevMode, in.consentPhase());
    }

    private static Inputs withConsent(Inputs in, Optional<MuSigReleasePhase> consentPhase) {
        return new Inputs(in.devMode(), in.releasePhase(), in.activationDate(), in.now(), in.daemonInfo(),
                in.protocolVersion(), in.activatedInDevMode(), consentPhase);
    }
}
