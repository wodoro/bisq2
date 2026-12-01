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

package bisq.trade.mu_sig.protocol;

import bisq.common.mu_sig.MusigdReason;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigTrade;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * The end of a MuSig setup which has not reached the commit point within {@link MuSigStepFailurePolicy#SETUP_TTL}
 * (mu-sig-pending-setups.md rule 5, step-failures.md rule 5). Before the commit point nothing is signed, so an end is
 * safe for both traders.
 */
@Slf4j
public final class MuSigSetupExpiry {
    private MuSigSetupExpiry() {
    }

    /**
     * The start of the setup for its expiry. A taker counts from its take offer date. A maker counts from its own
     * admission date, as the taker chooses the take offer date: a date dated back would end the maker's setup sooner
     * and so free the bound of pending setups (mu-sig-pending-setups.md rule 4) for a new setup, and a later date, up
     * to two hours after the maker's clock (Contract.verify), would keep it open longer. The admission date is kept in
     * memory only, so a setup stored before the start of the trade service counts from the earlier of the take offer
     * date and that start: a setup whose node was off for a day does not get another SETUP_TTL.
     */
    public static long expiryStart(MuSigTrade trade, Optional<Long> makerAdmissionDate, long serviceStartDate) {
        long takeOfferDate = trade.getTakeOfferDate();
        if (trade.isTaker()) {
            return takeOfferDate;
        }
        return makerAdmissionDate.orElseGet(() -> Math.min(takeOfferDate, serviceStartDate));
    }

    /**
     * Whether the trade is to be checked by {@link #endIfExpired}. Read without the monitor of the protocol: a stale
     * read only selects a trade whose check runs again under the monitor, or skips a trade until the next check.
     */
    public static boolean isCandidate(MuSigTrade trade, long expiryStart, long now) {
        MuSigTradeState state = trade.getTradeState();
        return state != null
                && !state.isFinalState()
                && !trade.isCommitted()
                && MuSigStepFailurePolicy.isSetupExpired(expiryStart, now);
    }

    /**
     * Ends the setup when it is still before the commit point and has expired, and reports the failure to the peer.
     * The check runs under the monitor of the protocol after the step in flight: a step which signs sets the marker
     * under that monitor before its daemon call (step-failures.md rules 22 to 24), so either the step has set it and
     * the setup stays, or the trade fails first and the step is not started from the final state. A step whose retry
     * waits for wallet funds also ends at {@link MuSigStepFailurePolicy#UNFUNDED_SETUP_GRACE}.
     *
     * @return whether it ended the setup
     */
    public static boolean endIfExpired(MuSigProtocol protocol, long expiryStart, long now) {
        MuSigTrade trade = protocol.getTrade();
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (trade.isCommitted() || trade.getTradeState().isFinalState()) {
                return false;
            }
            Optional<MuSigDaemonProblem> problem = trade.findDaemonProblem();
            Optional<MusigdReason> keptFor = problem.map(MuSigDaemonProblem::getReason);
            Optional<Long> unfundedSince = problem.flatMap(kept ->
                    MuSigStepFailurePolicy.findUnfundedSince(problem, kept.getStep(), keptFor, now));
            if (!MuSigStepFailurePolicy.isSetupExpired(expiryStart, unfundedSince, now)) {
                return false;
            }
            String reason = problem
                    .map(kept -> "The setup expired while its step " + kept.getStep() + " was kept")
                    .orElse("The setup did not reach the commit point within the setup time limit");
            log.info("{} (trade {}, kept for {}). We end it.", reason, trade.getId(),
                    keptFor.map(Enum::name).orElse("nothing"));
            protocol.failAfterReconciliation(reason, toFailure(reason, keptFor));
            return true;
        }
    }

    /**
     * Whether a stored trade lost the first step of its setup (mu-sig-pending-setups.md rule 7): it is in INIT without
     * a queued message and without a kept step. A maker's protocol never handled the take offer request, and nothing
     * passes the request to it again after a restart. A taker's take offer step stored no problem, as the node stopped
     * before it ran or during its daemon call, so nothing fires it again (a kept step is fired again). For the
     * start of the trade service only: in a running service a new trade waits in INIT for its step.
     */
    public static boolean hasLostItsFirstSetupStep(MuSigTrade trade) {
        return trade.getTradeState() == MuSigTradeState.INIT
                && !trade.isCommitted()
                && trade.findDaemonProblem().isEmpty()
                && trade.getEventQueue().isEmpty();
    }

    /**
     * Ends the setup of a stored trade which lost the first step of its setup, with SETUP_EXPIRED and a report to the
     * peer. The check runs again under the monitor of the protocol after the step in flight.
     *
     * @return whether it ended the setup
     */
    public static boolean endIfFirstSetupStepLost(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (!hasLostItsFirstSetupStep(trade)) {
                return false;
            }
            String reason = trade.isTaker()
                    ? "The taker's node restarted before its take offer step completed"
                    : "The maker's node restarted before its protocol handled the take offer request";
            log.info("{} (trade {}). We end the setup.", reason, trade.getId());
            protocol.failAfterReconciliation(reason, new TradeProtocolException(reason,
                    TradeProtocolFailure.SETUP_EXPIRED));
            return true;
        }
    }

    // bisq-musig ADR-0003 D1: without a fresh fee estimate the traders could not agree the fee rates in time. A wallet
    // which could not fund the deposit, its fee and the Redirect reserve is a known user situation (step-failures.md
    // rule 5). Every other end is an expired setup, an expected failure as well
    private static TradeProtocolException toFailure(String reason, Optional<MusigdReason> keptFor) {
        MusigdReason daemonReason = keptFor.orElse(MusigdReason.UNSPECIFIED);
        if (daemonReason == MusigdReason.FEE_ESTIMATE_STALE) {
            return new TradeProtocolException(reason + " for a fresh fee estimate",
                    TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        }
        if (daemonReason == MusigdReason.INSUFFICIENT_FUNDS) {
            return new TradeProtocolException(reason + " for wallet funds", TradeProtocolFailure.INSUFFICIENT_FUNDS);
        }
        return new TradeProtocolException(reason, TradeProtocolFailure.SETUP_EXPIRED);
    }
}
