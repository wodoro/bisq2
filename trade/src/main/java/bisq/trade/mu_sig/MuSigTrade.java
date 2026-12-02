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

import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.common.fsm.Event;
import bisq.common.fsm.State;
import bisq.common.market.Market;
import bisq.common.observable.Observable;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.Trade;
import bisq.trade.TradeLifecycleState;
import bisq.trade.TradeParty;
import bisq.trade.TradeRole;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.messages.grpc.ContractualTxIds;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;

@Slf4j
@ToString(callSuper = true)
// Equal by the trade ID of Trade
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
public final class MuSigTrade extends Trade<MuSigOffer, MuSigContract, MuSigTradeParty> {
    // Wrapper for stateObservable which is not handled as generic in Fsm
    private final transient Observable<MuSigTradeState> tradeState = new Observable<>();

    // The DepositTx as the daemon's chain watch sees it; not persisted, the daemon sends a snapshot on every new stream
    private final transient Observable<MuSigDepositTxStatus> depositTxStatus = new Observable<>();
    // False while the daemon cannot deliver the chain status, for example without chain watch
    private final transient Observable<Boolean> depositTxObservationAvailable = new Observable<>(true);
    // True while the daemon's trade status at the last resume needs the attention of the user (step-failures.md rule 13)
    private final transient Observable<Boolean> daemonStatusAlert = new Observable<>(false);
    // True while the buyer's close timeout passed and the daemon has not closed the trade from the seller's SwapTx
    private final transient Observable<Boolean> closeTradeDelayed = new Observable<>(false);
    // True while the DepositTx of a committed trade has no confirmation long after the marker (deposit-confirmation.md)
    private final transient Observable<Boolean> depositTxConfirmationOverdue = new Observable<>(false);
    // The latest GetTradeStatus of a chain snapshot (deposit timeout, Swap Tx due); set again after a restart
    private final transient Observable<MuSigDaemonTradeStatus> daemonTradeStatus = new Observable<>();
    // The user's request of the own Warning Tx in this run (MuSigOwnWarningTxOutcome)
    private final transient Observable<MuSigOwnWarningTxOutcome> ownWarningTxOutcome =
            new Observable<>(MuSigOwnWarningTxOutcome.NONE);
    // The trader's acceptance of the mediation result in this run: signing, or refused and dropped
    private final transient Observable<MuSigCustomPayoutAcceptance> customPayoutAcceptance =
            new Observable<>(MuSigCustomPayoutAcceptance.NONE);

    // The own daemon's txid of the DepositTx (ContractualTxIds of GetPartialSignatures); null until it is known
    private final Observable<String> depositTxId = new Observable<>();
    // Written by the FSM thread at the completing transition, read by the persistence and UI threads
    @Getter
    private volatile Optional<Long> tradeCompletedDate = Optional.empty();
    private MuSigTradeDispute tradeDispute = new MuSigTradeDispute();
    // The snapshot named in the contract, fixed at take time and kept for the whole trade
    // (bisq-musig ADR-0007 D5), so that a newer oracle list never changes the trade's receivers.
    private volatile Optional<BurningmanSnapshot> burningmanSnapshot = Optional.empty();
    // The write-ahead marker of ADR-0009 R1, written to disk before the first SignDepositTx call
    private volatile Optional<Long> depositSigningStartedDate = Optional.empty();
    // The start of the close timeout
    private volatile Optional<Long> closeTradeTimeoutStartDate = Optional.empty();
    // The fee rates agreed in messages A and B (ADR-0003 D2); empty before the agreement and for a trade stored before
    // the agreement existed
    private volatile Optional<Rates> agreedFeeRates = Optional.empty();
    // A store with one agreed rate only, or with a rate which is not positive, as it was stored. It is set only when the
    // trade loads and is written back unchanged, so that the damage stays visible after the next write
    private volatile Optional<DamagedFeeRates> damagedFeeRates = Optional.empty();
    // A failed step which the trade keeps (ADR-0009 R2); null if there is none
    private final Observable<MuSigDaemonProblem> daemonProblem = new Observable<>();
    // The closure of the Warning path which replaced the closure of the closed trade in the daemon (ADR-0004 D6); null
    // if none did. Written under the protocol monitor at the resume, read by the UI and the trade history
    private final Observable<MuSigTradeState> warningPathClosure = new Observable<>();
    // The FSM writes the state under the protocol monitor; the maker's admission decision reads
    // it under the trade creation lock on another thread, so it needs its own safe publication.
    private volatile MuSigTradeState latestTradeState;

    public MuSigTrade(MuSigContract contract,
                      boolean isBuyer,
                      boolean isTaker,
                      Identity myIdentity,
                      MuSigOffer offer,
                      NetworkId takerNetworkId,
                      NetworkId makerNetworkId) {
        super(contract,
                MuSigTradeState.INIT,
                isBuyer,
                isTaker,
                myIdentity,
                offer,
                new MuSigTradeParty(takerNetworkId),
                new MuSigTradeParty(makerNetworkId),
                TradeLifecycleState.ACTIVE);

        stateObservable().addObserver(this::onStateChanged);
    }

    private MuSigTrade(MuSigContract contract,
                       MuSigTradeState state,
                       String id,
                       TradeRole tradeRole,
                       Identity myIdentity,
                       MuSigTradeParty taker,
                       MuSigTradeParty maker,
                       TradeLifecycleState lifecycleState,
                       Set<Event> queuedEvents,
                       Set<String> processedEventTypes) {
        super(contract, state, id, tradeRole, myIdentity, taker, maker, lifecycleState, queuedEvents,
                processedEventTypes);

        stateObservable().addObserver(this::onStateChanged);
    }

    private void onStateChanged(State state) {
        applyStateChange((MuSigTradeState) state, System.currentTimeMillis());
    }

    // The completed date is the time of the transition into a completed state. The observer also reports the
    // state which a stored trade is created with; that is no transition, and the stored date is read after it.
    void applyStateChange(MuSigTradeState muSigTradeState, long now) {
        MuSigTradeState previous = latestTradeState;
        latestTradeState = muSigTradeState;
        if (previous != null && !previous.isFinalState() && isCompleted(muSigTradeState)) {
            setTradeCompletedDate(now);
        }
        tradeState.set(muSigTradeState);
    }

    /**
     * Whether a payout tx of the trade spent the deposit: a cooperative or forced close, a custom payout after
     * mediation, or a closure of the Warning path (a Redirect Tx, a Claim Tx or a Penalty Tx). A failed
     * trade did not complete. Wider than the completed states of closed-trades.md rule 7, which the completed trade
     * count with a peer uses (MuSigCompletedTradeCount).
     */
    public static boolean isCompleted(MuSigTradeState state) {
        return switch (state) {
            case BUYER_CLOSED_TRADE,
                 SELLER_CLOSED_TRADE,
                 BUYER_FORCE_CLOSED_TRADE,
                 SELLER_FORCE_CLOSED_TRADE,
                 CUSTOM_PAYOUT_CLOSED_TRADE,
                 OWN_REDIRECT_CLOSED_TRADE,
                 PEERS_REDIRECT_CLOSED_TRADE,
                 OWN_CLAIM_CLOSED_TRADE,
                 PEERS_CLAIM_CLOSED_TRADE,
                 PENALTY_CLOSED_TRADE -> true;
            default -> false;
        };
    }


    @Override
    public bisq.trade.protobuf.Trade.Builder getBuilder(boolean serializeForHash) {
        return getTradeBuilder(serializeForHash).setMuSigTrade(toMuSigTradeProto(serializeForHash));
    }

    @Override
    public bisq.trade.protobuf.Trade toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    private bisq.trade.protobuf.MuSigTrade toMuSigTradeProto(boolean serializeForHash) {
        return resolveBuilder(getMuSigTradeBuilder(serializeForHash), serializeForHash).build();
    }

    private bisq.trade.protobuf.MuSigTrade.Builder getMuSigTradeBuilder(boolean serializeForHash) {
        var builder = bisq.trade.protobuf.MuSigTrade.newBuilder();
        Optional.ofNullable(depositTxId.get()).ifPresent(builder::setDepositTxId);
        tradeCompletedDate.ifPresent(builder::setTradeCompletedDate);
        builder.setTradeDispute(tradeDispute.toProto(serializeForHash));
        burningmanSnapshot.ifPresent(snapshot -> builder.setBurningmanSnapshot(snapshot.toProto(serializeForHash)));
        depositSigningStartedDate.ifPresent(builder::setDepositSigningStartedDate);
        closeTradeTimeoutStartDate.ifPresent(builder::setCloseTradeTimeoutStartDate);
        agreedFeeRates.ifPresent(rates -> builder.setAgreedDepositTxFeeRate(rates.depositTxFeeRate())
                .setAgreedPreparedTxFeeRate(rates.preparedTxFeeRate()));
        damagedFeeRates.ifPresent(damaged -> {
            damaged.depositTxFeeRate().ifPresent(builder::setAgreedDepositTxFeeRate);
            damaged.preparedTxFeeRate().ifPresent(builder::setAgreedPreparedTxFeeRate);
        });
        findDaemonProblem().ifPresent(problem -> builder.setDaemonProblem(problem.toProto(serializeForHash)));
        findWarningPathClosure().ifPresent(closure -> builder.setWarningPathClosure(closure.name()));
        return builder;
    }

    public static MuSigTrade fromProto(bisq.trade.protobuf.Trade proto) throws UnresolvableProtobufException {
        try {
            bisq.trade.protobuf.MuSigTrade muSigTradeProto = proto.getMuSigTrade();
            MuSigTradeState state = ProtobufUtils.enumFromProto(MuSigTradeState.class, proto.getState(), MuSigTradeState.UNSPECIFIED);
            MuSigTrade trade = new MuSigTrade(MuSigContract.fromProto(proto.getContract()),
                    state,
                    proto.getId(),
                    TradeRole.fromProto(proto.getTradeRole()),
                    Identity.fromProto(proto.getMyIdentity()),
                    TradeParty.protoToMuSigTradeParty(proto.getTaker()),
                    TradeParty.protoToMuSigTradeParty(proto.getMaker()),
                    TradeLifecycleState.fromProto(proto.getLifecycleState()),
                    queuedTradeMessagesFromProto(proto),
                    processedEventTypesFromProto(proto));
            if (proto.hasErrorMessage()) {
                trade.setErrorMessage(proto.getErrorMessage());
            }
            if (proto.hasErrorStackTrace()) {
                trade.setErrorStackTrace(proto.getErrorStackTrace());
            }
            if (proto.hasPeersErrorMessage()) {
                trade.setPeersErrorMessage(proto.getPeersErrorMessage());
            }
            if (proto.hasPeersErrorStackTrace()) {
                trade.setPeersErrorStackTrace(proto.getPeersErrorStackTrace());
            }
            if (proto.hasTradeProtocolFailure()) {
                trade.setTradeProtocolFailure(TradeProtocolFailure.fromProto(proto.getTradeProtocolFailure()));
            }
            if (proto.hasPeersTradeProtocolFailure()) {
                trade.setPeersTradeProtocolFailure(TradeProtocolFailure.fromProto(proto.getPeersTradeProtocolFailure()));
            }

            if (muSigTradeProto.hasTradeCompletedDate()) {
                trade.setTradeCompletedDate(muSigTradeProto.getTradeCompletedDate());
            }

            // Builds before the txid of the own daemon stored a placeholder, which is no txid
            if (muSigTradeProto.hasDepositTxId() && MuSigDepositTxStatus.isTxId(muSigTradeProto.getDepositTxId())) {
                trade.setDepositTxId(muSigTradeProto.getDepositTxId());
            }

            if (muSigTradeProto.hasTradeDispute()) {
                trade.setTradeDispute(MuSigTradeDispute.fromProto(muSigTradeProto.getTradeDispute()));
            }

            if (muSigTradeProto.hasBurningmanSnapshot()) {
                trade.setBurningmanSnapshot(BurningmanSnapshot.fromProto(muSigTradeProto.getBurningmanSnapshot()));
            }

            if (muSigTradeProto.hasDepositSigningStartedDate()) {
                trade.depositSigningStartedDate = Optional.of(muSigTradeProto.getDepositSigningStartedDate());
            }

            if (muSigTradeProto.hasCloseTradeTimeoutStartDate()) {
                trade.closeTradeTimeoutStartDate = Optional.of(muSigTradeProto.getCloseTradeTimeoutStartDate());
            }

            // The bounds of this release are not applied, so that a trade agreed under other bounds still loads. A
            // store with one rate only, or a rate which is not positive, is damaged: the trade loads, so that it stays
            // visible, but no step reads rates from it (getFeeRates)
            if (muSigTradeProto.hasAgreedDepositTxFeeRate() && muSigTradeProto.hasAgreedPreparedTxFeeRate()
                    && muSigTradeProto.getAgreedDepositTxFeeRate() > 0
                    && muSigTradeProto.getAgreedPreparedTxFeeRate() > 0) {
                trade.agreedFeeRates = Optional.of(new Rates(muSigTradeProto.getAgreedDepositTxFeeRate(),
                        muSigTradeProto.getAgreedPreparedTxFeeRate()));
            } else if (muSigTradeProto.hasAgreedDepositTxFeeRate() || muSigTradeProto.hasAgreedPreparedTxFeeRate()) {
                log.warn("The stored agreed fee rates of trade {} are incomplete or not positive. No step uses them",
                        trade.getShortId());
                trade.damagedFeeRates = Optional.of(new DamagedFeeRates(
                        muSigTradeProto.hasAgreedDepositTxFeeRate()
                                ? Optional.of(muSigTradeProto.getAgreedDepositTxFeeRate())
                                : Optional.empty(),
                        muSigTradeProto.hasAgreedPreparedTxFeeRate()
                                ? Optional.of(muSigTradeProto.getAgreedPreparedTxFeeRate())
                                : Optional.empty()));
            }

            if (muSigTradeProto.hasDaemonProblem()) {
                trade.daemonProblem.set(MuSigDaemonProblem.fromProto(muSigTradeProto.getDaemonProblem()));
            }

            // Only a closure of the Warning path can replace a closure, and only that of a closed trade; any other value
            // is not used, and the next resume reads the daemon's closure again
            if (muSigTradeProto.hasWarningPathClosure()) {
                MuSigTradeState closure = ProtobufUtils.enumFromProto(MuSigTradeState.class,
                        muSigTradeProto.getWarningPathClosure(), MuSigTradeState.UNSPECIFIED);
                if (closure.isWarningPathClosure() && MuSigDaemonClosure.mayChangeClosure(state)) {
                    trade.warningPathClosure.set(closure);
                } else {
                    log.warn("The stored Warning path closure of trade {} does not fit its state {}. It is not used",
                            trade.getShortId(), state);
                }
            }

            return trade;
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    public Optional<BurningmanSnapshot> getBurningmanSnapshot() {
        return burningmanSnapshot;
    }

    /**
     * @throws IllegalArgumentException if the snapshot is not the one the contract names
     * @throws IllegalStateException    if the trade already holds another snapshot
     */
    public synchronized void setBurningmanSnapshot(BurningmanSnapshot snapshot) {
        MuSigContract contract = getContract();
        checkArgument(snapshot.hasReference(contract.getBurningmanSnapshotHeight(), contract.getBurningmanSnapshotHash()),
                "The burningman snapshot is not the one named in the contract");
        checkState(burningmanSnapshot.isEmpty() || burningmanSnapshot.get().equals(snapshot),
                "The trade's burningman snapshot is fixed already");
        burningmanSnapshot = Optional.of(snapshot);
    }

    public MuSigTradeState getTradeState() {
        return latestTradeState;
    }

    /**
     * Sets the write-ahead marker of ADR-0009 R1 once. From then on the trade counts as committed, as the daemon may
     * have signed the DepositTx.
     *
     * @return whether this call set it
     */
    public boolean markDepositSigningStarted(long date) {
        if (depositSigningStartedDate.isEmpty()) {
            depositSigningStartedDate = Optional.of(date);
            return true;
        }
        return false;
    }

    // Only for a marker whose completed write failed: the daemon was not called, so the trade is not committed
    void clearDepositSigningMarker() {
        depositSigningStartedDate = Optional.empty();
    }

    public Optional<Long> getDepositSigningStartedDate() {
        return depositSigningStartedDate;
    }

    /**
     * Sets the start of the close timeout once, so that a repeated step does not move the deadline.
     */
    public void markCloseTradeTimeoutStarted(long date) {
        if (closeTradeTimeoutStartDate.isEmpty()) {
            closeTradeTimeoutStartDate = Optional.of(date);
        }
    }

    public Optional<Long> getCloseTradeTimeoutStartDate() {
        return closeTradeTimeoutStartDate;
    }

    /**
     * Stores the fee rates of messages A and B once. A retried step stores the same rates again.
     *
     * @throws IllegalArgumentException if a rate lies outside [floor, cap]
     * @throws IllegalStateException    if the trade holds other rates already
     */
    public synchronized void setAgreedFeeRates(Rates rates) {
        checkArgument(MuSigFeeRateNegotiation.isWithinBounds(rates.depositTxFeeRate())
                        && MuSigFeeRateNegotiation.isWithinBounds(rates.preparedTxFeeRate()),
                "The agreed fee rates must lie within the floor and the cap");
        checkState(damagedFeeRates.isEmpty(), "The trade's stored agreed fee rates are damaged");
        checkState(agreedFeeRates.isEmpty() || agreedFeeRates.get().equals(rates),
                "The trade's agreed fee rates are fixed already");
        agreedFeeRates = Optional.of(rates);
    }

    public Optional<Rates> getAgreedFeeRates() {
        return agreedFeeRates;
    }

    /**
     * The fee rates of every step after the agreement: the agreed ones, or for a trade set up before the agreement
     * existed the constant rates which its setup used.
     *
     * @throws IllegalStateException if the stored agreed rates are damaged: neither the constants nor one stored rate
     *                               are known to be the rates of the trade's presigned txs, so the step fails
     *                               visibly instead
     */
    public Rates getFeeRates() {
        checkState(damagedFeeRates.isEmpty(), "The stored agreed fee rates of trade %s are damaged: %s",
                getShortId(), damagedFeeRates);
        return agreedFeeRates.orElseGet(() -> new Rates(MuSigFeeRateProvider.getDepositTxFeeRate(),
                MuSigFeeRateProvider.getPreparedTxFeeRate()));
    }

    private record DamagedFeeRates(Optional<Long> depositTxFeeRate, Optional<Long> preparedTxFeeRate) {
    }

    public MuSigCommitPosition getCommitPosition() {
        if (getTradeState().isPastCommitPoint()) {
            return MuSigCommitPosition.PAST_COMMIT_POINT;
        }
        return depositSigningStartedDate.isPresent()
                ? MuSigCommitPosition.MARKER_WRITTEN
                : MuSigCommitPosition.BEFORE_COMMIT_POINT;
    }

    /**
     * Whether the trade counts as committed: its state is past the commit point, or the write-ahead marker was written
     * (ADR-0009 R1). Unlike {@link MuSigTradeState#isPastCommitPoint()}, which only knows the state.
     */
    public boolean isCommitted() {
        return getCommitPosition() != MuSigCommitPosition.BEFORE_COMMIT_POINT;
    }

    public Optional<MuSigDaemonProblem> findDaemonProblem() {
        return Optional.ofNullable(daemonProblem.get());
    }

    public ReadOnlyObservable<MuSigDaemonProblem> daemonProblemObservable() {
        return daemonProblem;
    }

    public void setDaemonProblem(MuSigDaemonProblem problem) {
        daemonProblem.set(problem);
    }

    public void clearDaemonProblem() {
        daemonProblem.set(null);
    }

    public ReadOnlyObservable<MuSigTradeState> tradeStateObservable() {
        return tradeState;
    }

    public void setDepositTxStatus(MuSigDepositTxStatus status) {
        depositTxStatus.set(status);
    }

    public ReadOnlyObservable<MuSigDepositTxStatus> depositTxStatusObservable() {
        return depositTxStatus;
    }

    public void setDepositTxObservationAvailable(boolean available) {
        depositTxObservationAvailable.set(available);
    }

    public ReadOnlyObservable<Boolean> depositTxObservationAvailableObservable() {
        return depositTxObservationAvailable;
    }

    public void setDaemonStatusAlert(boolean alert) {
        daemonStatusAlert.set(alert);
    }

    public ReadOnlyObservable<Boolean> daemonStatusAlertObservable() {
        return daemonStatusAlert;
    }

    public void setCloseTradeDelayed(boolean delayed) {
        closeTradeDelayed.set(delayed);
    }

    public ReadOnlyObservable<Boolean> closeTradeDelayedObservable() {
        return closeTradeDelayed;
    }

    public void setDaemonTradeStatus(MuSigDaemonTradeStatus status) {
        daemonTradeStatus.set(status);
    }

    public ReadOnlyObservable<MuSigDaemonTradeStatus> daemonTradeStatusObservable() {
        return daemonTradeStatus;
    }

    public void setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome outcome) {
        ownWarningTxOutcome.set(outcome);
    }

    public ReadOnlyObservable<MuSigOwnWarningTxOutcome> ownWarningTxOutcomeObservable() {
        return ownWarningTxOutcome;
    }

    /**
     * The txid of the trader's own Warning Tx, from the own daemon's ContractualTxIds of the setup. Empty for a trade
     * which never stored them.
     */
    public Optional<String> findOwnWarningTxId() {
        return getMyself().getMyPartialSignaturesMessage()
                .flatMap(PartialSignaturesMessage::getContractualTxIds)
                .map(txIds -> isBuyer() ? txIds.getBuyersWarningTxId() : txIds.getSellersWarningTxId())
                .filter(MuSigDepositTxStatus::isTxId);
    }

    /**
     * Records the closure of the Warning path which replaced the closure of this closed trade in the daemon (ADR-0004
     * D6). Under the monitor of the protocol.
     *
     * @throws IllegalArgumentException if the closure is not one of the Warning path
     * @throws IllegalStateException    if the trade is not in a closure which the daemon can replace
     */
    public void setWarningPathClosure(MuSigTradeState closure) {
        checkArgument(closure.isWarningPathClosure(), "Not a closure of the Warning path: %s", closure);
        checkState(MuSigDaemonClosure.mayChangeClosure(getTradeState()), "The closure %s of trade %s cannot change",
                getTradeState(), getShortId());
        warningPathClosure.set(closure);
    }

    public Optional<MuSigTradeState> findWarningPathClosure() {
        return Optional.ofNullable(warningPathClosure.get());
    }

    public ReadOnlyObservable<MuSigTradeState> warningPathClosureObservable() {
        return warningPathClosure;
    }

    /**
     * How the trade ended: the closure of the Warning path which replaced the trade's own closure in the daemon, or
     * else the trade state.
     */
    public MuSigTradeState getClosureState() {
        return findWarningPathClosure().orElseGet(this::getTradeState);
    }

    /**
     * Whether a closure of the Warning path can still replace the closure (MuSigDaemonClosure.mayChangeClosure). It
     * cannot once the daemon's last trade status of this run reports that no Warning Tx of the trade can confirm any
     * more (MuSigDaemonClosure.isFinalClosureReport).
     */
    public boolean mayClosureStillChange() {
        return MuSigDaemonClosure.mayChangeClosure(getClosureState())
                && Optional.ofNullable(daemonTradeStatus.get())
                .filter(MuSigDaemonClosure::isFinalClosureReport)
                .isEmpty();
    }

    /**
     * Whether the trade is in a Warning state, or the daemon's last trade status shows a Warning Tx of either trader or
     * a closure of the Warning path (MuSigDaemonTradeStatus.isOnTheWarningPath). The payment steps are refused then
     * (step-failures.md rule 13b). A missing status counts as not on the Warning path: the status is not persisted, so
     * before the first status read of a run a trade in a payment state is let through, and the step reaches musigd,
     * whose state check refuses it once its own state is on the Warning path. musigd moves to the peer's Warning state
     * only when the peer's Warning Tx confirms, so a Warning Tx in the mempool is seen by neither check.
     */
    public boolean isOnTheWarningPath() {
        MuSigTradeState state = getTradeState();
        return (state != null && state.isWarningState()) || Optional.ofNullable(daemonTradeStatus.get())
                .filter(MuSigDaemonTradeStatus::isOnTheWarningPath)
                .isPresent();
    }

    public void setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance acceptance) {
        customPayoutAcceptance.set(acceptance);
    }

    public ReadOnlyObservable<MuSigCustomPayoutAcceptance> customPayoutAcceptanceObservable() {
        return customPayoutAcceptance;
    }

    public void setDepositTxConfirmationOverdue(boolean overdue) {
        depositTxConfirmationOverdue.set(overdue);
    }

    public ReadOnlyObservable<Boolean> depositTxConfirmationOverdueObservable() {
        return depositTxConfirmationOverdue;
    }

    /**
     * Whether the daemon's chain watch shows the DepositTx without a confirmation although the trade moved on after its
     * confirmation: a reorg took it back (INV-0005-28). Without a snapshot of this run it is false.
     */
    public boolean isDepositTxReorgedBack() {
        MuSigDepositTxStatus status = depositTxStatus.get();
        MuSigTradeState state = getTradeState();
        return status != null && !status.isConfirmed() && state != null && state.isAfterDepositConfirmation();
    }

    /**
     * Why the buyer cannot confirm the payment now, if anything. The chain watch of this run must show the DepositTx
     * confirmed and without a conflicted input, so that the check fails closed after a restart before the first
     * snapshot and while the daemon cannot watch the chain (INV-0005-28).
     */
    public Optional<MuSigDepositTxNotConfirmedException.Reason> findDepositPaymentBlocker() {
        return findDepositPaymentBlocker(depositTxStatus.get());
    }

    /**
     * {@link #findDepositPaymentBlocker()} on the given snapshot, so that a caller which reads more of the snapshot
     * checks all of it on one snapshot: the stream thread can replace the snapshot between two reads.
     */
    public Optional<MuSigDepositTxNotConfirmedException.Reason> findDepositPaymentBlocker(
            @Nullable MuSigDepositTxStatus status) {
        if (status == null || !Boolean.TRUE.equals(depositTxObservationAvailable.get())) {
            return Optional.of(MuSigDepositTxNotConfirmedException.Reason.NOT_KNOWN);
        }
        if (status.depositConflicted()) {
            return Optional.of(MuSigDepositTxNotConfirmedException.Reason.CONFLICTED);
        }
        if (!status.isConfirmed()) {
            return Optional.of(MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK);
        }
        return Optional.empty();
    }

    /**
     * Takes the txid of the DepositTx from the own daemon's ContractualTxIds. Each trader learns it before it
     * signs the DepositTx, so the trader can show it and compare the chain status with it. A txid in another format
     * is not taken.
     */
    public void setDepositTxIdOfContractualTxIds(Optional<ContractualTxIds> contractualTxIds) {
        contractualTxIds.map(ContractualTxIds::getDepositTxId).ifPresentOrElse(txId -> {
            if (MuSigDepositTxStatus.isTxId(txId)) {
                setDepositTxId(txId);
            } else {
                log.warn("musigd returned a deposit txid in an unknown format for trade {}", getId());
            }
        }, () -> log.warn("musigd returned no ContractualTxIds for trade {}", getId()));
    }


    public void setDepositTxId(String value) {
        depositTxId.set(value);
    }

    public ReadOnlyObservable<String> depositTxId() {
        return depositTxId;
    }

    public String getDepositTxId() {
        return depositTxId.get();
    }

    public synchronized void setTradeCompletedDate(long tradeCompletedDate) {
        if (this.tradeCompletedDate.isEmpty()) {
            this.tradeCompletedDate = Optional.of(tradeCompletedDate);
        } else {
            log.warn("Trade completed date already set");
        }
    }

    public long getTakeOfferDate() {
        return getContract().getTakeOfferDate();
    }

    public Market getMarket() {
        return getOffer().getMarket();
    }

    public MuSigTradeDispute getTradeDispute() {
        return tradeDispute;
    }

    private void setTradeDispute(MuSigTradeDispute tradeDispute) {
        this.tradeDispute = tradeDispute;
    }
}
