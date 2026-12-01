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

import java.util.Optional;

/**
 * The rules that decide whether MuSig runs on this node (bisq-musig ADR-0008 D5 and D6,
 * docs/specifications/trade/mu-sig/activation.md). All rules are pure functions of their inputs. The overloads without
 * inputs read dev mode, the clock and the shipped constants. No other MuSig code path decides activation, the dispute
 * agent services or the dev shortcuts on dev mode; activation.md lists the remaining readers of dev mode.
 */
public final class MuSigActivation {
    /**
     * The time (ms since epoch) from which a BETA or GA release may activate MuSig outside dev mode. Not set: the
     * maintainers set it with the release that enters BETA (ADR-0008 D5 criterion 6). While it is empty, no
     * phase activates MuSig outside dev mode.
     * <p>
     * Setting it also starts the dispute agent services outside dev mode. The code does not check these preconditions
     * of the activation decision (activation.md): the DepositTx confirmation from the chain (ADR-0005, criterion 2),
     * the complete arbitrator checks (criterion 3), musigd GetInfo in place of {@link MuSigDaemonInfo#untilReported}
     * (criteria 4 and 8), and the daemon launcher with the committed marker (criterion 9). Nor does it check criterion
     * 13: the own Warning Tx button (MuSigOwnWarningTxEligibility) is offered in every phase, and while the Redirect
     * has no return path one confirmed click can lead to a Redirect of the whole escrow (activation.md criterion 13, a
     * maintainer decision). Nor does it check criterion 15: the seller's warning before a late release
     * (seller-release-cutoff.md) still needs the ratification of its specification.
     */
    public static final Optional<Long> ACTIVATION_DATE = Optional.empty();

    /**
     * The first unmet criterion, in the order in which they are checked.
     */
    public enum Blocker {
        // The daemon is not reachable or cannot report its network.
        DAEMON_UNKNOWN,
        // The daemon does not support this client's trade protocol version.
        PROTOCOL_VERSION_NOT_SUPPORTED,
        // The daemon reports that it cannot run trades: no trade wallet, or a network on which it refuses trades.
        DAEMON_NOT_READY,
        // Dev mode trusts published dev keys for bonded roles, so it never trades on mainnet.
        MAINNET_IN_DEV_MODE,
        // Dev mode: the user has not switched MuSig on.
        NOT_ACTIVATED_IN_DEV_MODE,
        // Outside dev mode the phase is DEV. The shipped build never passes DEV outside dev mode
        // (MuSigReleasePhase.RELEASE is BETA); the reason keeps the policy complete for every phase.
        DEV_PHASE,
        ACTIVATION_DATE_NOT_SET,
        BEFORE_ACTIVATION_DATE,
        // A release trades on mainnet only; test networks are for dev mode.
        NETWORK_NOT_MAINNET,
        // The user has not accepted the risk notice of this phase. Consent of another phase does not count.
        NO_CONSENT_FOR_PHASE
    }

    /**
     * What MuSig does on this node, from the availability and the open trades.
     */
    public enum RunMode {
        // New offers and takes are allowed.
        RUN,
        // No new offers or takes; open trades run until they are closed (ADR-0008 D6).
        WIND_DOWN,
        STOP
    }

    /**
     * What the node does to reach a run mode.
     *
     * @param newTradesAllowed new offers, takes and take requests are accepted; from the start of the services on
     * @param muSigRuns        the MuSig services run or keep running, and the MuSig UI is shown
     * @param activate         start the MuSig services
     * @param deactivate       stop the MuSig services
     * @param withdrawOffers   remove the own activated offers from the network and stop republishing them
     * @param restoreOffers    publish the withdrawn own offers again and restart republishing
     */
    public record Actions(boolean newTradesAllowed,
                          boolean muSigRuns,
                          boolean activate,
                          boolean deactivate,
                          boolean withdrawOffers,
                          boolean restoreOffers) {
    }

    /**
     * @param activatedInDevMode the stored legacy activation flag; it counts only in dev mode
     * @param consentPhase       the phase in which the user accepted the risk notice, if any
     */
    public record Inputs(boolean devMode,
                         MuSigReleasePhase releasePhase,
                         Optional<Long> activationDate,
                         long now,
                         Optional<MuSigDaemonInfo> daemonInfo,
                         String protocolVersion,
                         boolean activatedInDevMode,
                         Optional<MuSigReleasePhase> consentPhase) {
    }

    private MuSigActivation() {
    }

    public static Inputs currentInputs(Optional<MuSigDaemonInfo> daemonInfo,
                                       String protocolVersion,
                                       boolean activatedInDevMode,
                                       Optional<MuSigReleasePhase> consentPhase) {
        return new Inputs(DevMode.isDevMode(),
                MuSigReleasePhase.RELEASE,
                ACTIVATION_DATE,
                System.currentTimeMillis(),
                daemonInfo,
                protocolVersion,
                activatedInDevMode,
                consentPhase);
    }

    public static boolean isMuSigAvailable(Inputs inputs) {
        return findBlocker(inputs).isEmpty();
    }

    public static Optional<Blocker> findBlocker(Inputs inputs) {
        if (inputs.daemonInfo().isEmpty()) {
            return Optional.of(Blocker.DAEMON_UNKNOWN);
        }
        MuSigDaemonInfo daemonInfo = inputs.daemonInfo().get();
        if (!daemonInfo.supports(inputs.protocolVersion())) {
            return Optional.of(Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
        }
        if (!daemonInfo.isReadyForTrades()) {
            return Optional.of(Blocker.DAEMON_NOT_READY);
        }
        boolean mainnet = daemonInfo.getNetwork() == BitcoinNetwork.MAINNET;
        if (inputs.devMode()) {
            if (mainnet) {
                return Optional.of(Blocker.MAINNET_IN_DEV_MODE);
            }
            return inputs.activatedInDevMode() ? Optional.empty() : Optional.of(Blocker.NOT_ACTIVATED_IN_DEV_MODE);
        }
        if (inputs.releasePhase() == MuSigReleasePhase.DEV) {
            return Optional.of(Blocker.DEV_PHASE);
        }
        if (inputs.activationDate().isEmpty()) {
            return Optional.of(Blocker.ACTIVATION_DATE_NOT_SET);
        }
        if (inputs.now() < inputs.activationDate().get()) {
            return Optional.of(Blocker.BEFORE_ACTIVATION_DATE);
        }
        if (!mainnet) {
            return Optional.of(Blocker.NETWORK_NOT_MAINNET);
        }
        if (!inputs.consentPhase().equals(Optional.of(inputs.releasePhase()))) {
            return Optional.of(Blocker.NO_CONSENT_FOR_PHASE);
        }
        return Optional.empty();
    }

    /**
     * Trades without mediator or arbitrator, test network addresses and the other dev shortcuts are allowed only in
     * dev mode with a daemon that is known to run on a test network.
     */
    public static boolean devShortcutsAllowed(Optional<MuSigDaemonInfo> daemonInfo) {
        return devShortcutsAllowed(DevMode.isDevMode(), daemonInfo);
    }

    public static boolean devShortcutsAllowed(boolean devMode, Optional<MuSigDaemonInfo> daemonInfo) {
        return devMode && daemonInfo.map(info -> info.getNetwork() != BitcoinNetwork.MAINNET).orElse(false);
    }

    /**
     * Dispute agent nodes run no trading daemon, so their services depend on dev mode, phase and date only.
     */
    public static boolean disputeAgentServicesEnabled() {
        return disputeAgentServicesEnabled(DevMode.isDevMode(),
                MuSigReleasePhase.RELEASE,
                ACTIVATION_DATE,
                System.currentTimeMillis());
    }

    public static boolean disputeAgentServicesEnabled(boolean devMode,
                                                      MuSigReleasePhase releasePhase,
                                                      Optional<Long> activationDate,
                                                      long now) {
        return devMode || (releasePhase != MuSigReleasePhase.DEV
                && activationDate.map(date -> now >= date).orElse(false));
    }

    /**
     * Whether MuSig can become available on this node in this run, so that the node asks musigd for its info: in dev
     * mode, or in a BETA or GA release with an activation date, also before the date, so that the info is known when
     * the date is reached. A release without a date does no daemon work at all.
     */
    public static boolean daemonInfoNeeded() {
        return daemonInfoNeeded(DevMode.isDevMode(), MuSigReleasePhase.RELEASE, ACTIVATION_DATE);
    }

    public static boolean daemonInfoNeeded(boolean devMode,
                                           MuSigReleasePhase releasePhase,
                                           Optional<Long> activationDate) {
        return devMode || (releasePhase != MuSigReleasePhase.DEV && activationDate.isPresent());
    }

    /**
     * A failed start of the services allows no new trades: some services may not run. The node keeps them as they are
     * and does not start them again by itself, because a start that keeps failing would otherwise repeat without end.
     * The user retries by switching MuSig off and on.
     *
     * @param running       whether the MuSig services of this node run, also after a failed start
     * @param startFailed   whether the last start of the services failed
     * @param hasOpenTrades whether this node has a MuSig trade that is not closed
     */
    public static RunMode decideRunMode(boolean available, boolean running, boolean startFailed, boolean hasOpenTrades) {
        if (available) {
            return startFailed ? RunMode.WIND_DOWN : RunMode.RUN;
        }
        // Starting MuSig for stored trades alone is the rule of the daemon launcher (ADR-0009 D7), not of this gate.
        return running && hasOpenTrades ? RunMode.WIND_DOWN : RunMode.STOP;
    }

    /**
     * Own offers are on the network only while MuSig runs (ADR-0008 D6): a running node that leaves RUN withdraws
     * them. A wind-down that returns to RUN restores them. After a stop, the next start of the offer service publishes
     * them, so the caller passes offersWithdrawn false once it stopped the services. A node whose services do not run
     * changes nothing.
     * <p>
     * RUN allows new trades already when it starts the services: the trade service replays at its start the take
     * requests it received earlier in this run, for example from the mailbox, and must accept them. The offer and take
     * calls of the UI need started services anyway.
     *
     * @param running         whether the MuSig services of this node run
     * @param offersWithdrawn whether an earlier action withdrew the own offers while the services kept running, and no
     *                        action restored them
     */
    public static Actions decideActions(RunMode mode, boolean running, boolean offersWithdrawn) {
        return switch (mode) {
            case RUN -> new Actions(true, true, !running, false, false, running && offersWithdrawn);
            case WIND_DOWN -> new Actions(false, true, false, false, running && !offersWithdrawn, false);
            case STOP -> new Actions(false, false, false, running, running && !offersWithdrawn, false);
        };
    }
}
