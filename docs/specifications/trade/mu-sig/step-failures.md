# Failed steps of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0009 D3 (FSM rules R1 to R3), D4 (bisq2 durability)
and INV-0009-13, -31 and -32 of bisq-musig `concept/decisions`.

A step is the handler of one trade event or message. Most steps call musigd. This specification defines what a failed
step does to the trade. The rules for a peer's error report are in `peer-error-reports.md`, the decoding of daemon
errors in `musigd-client.md` (rules 18 to 20).

## Commit point

1. Before the first `SignDepositTx` call of a trade, the maker in the handler of message C and the taker in the handler
   of message D write the write-ahead marker: the date in `MuSigTrade.depositSigningStartedDate` (field 5). They wait
   until the trade store is on disk (a completed write, not `persist()`, which returns at once), and only then call
   the daemon. The wait is at most 10 s. If the write fails or times out, the daemon is not called (INV-0009-31). A
   marker which this attempt set is taken back in memory after a failed write, so the trade stays before the commit
   point and `SETUP_TTL` (rule 5) can still end it. After a timeout or an interrupt of the wait the queued write may
   still reach the disk, so the marker stays in memory: memory and disk then agree that the trade may be committed,
   and the retry writes it again. A marker of an earlier attempt, whose write completed, stays. The write runs outside
   of the monitor of the trade (rule 24). The write of the maker also holds message C and the maker's own partial
   signatures, so that a restart runs the step again (rule 24a).
2. A trade has one of three commit positions (`MuSigTrade.getCommitPosition()`):
   - before the commit point: no marker, and the state is before the commit point;
   - marker written: the marker exists, and the state is still before the commit point;
   - past the commit point: the state is past it (`MuSigTradeState.isPastCommitPoint()`).
   From the marker on the trade counts as committed, as the daemon may have signed the DepositTx.
3. The taker signs on message D (state `TAKER_SIGNED_DEPOSIT_TX`) and publishes in a step of its own
   (`PublishDepositTxEvent`, state `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX`). The protocol fires the publish itself
   after the signing step, and again when the trade service continues a restored trade, as the event is not stored.
   The publish handler reads the first message or the terminal status of the `PublishDepositTx` stream before it
   commits (INV-0009-32).
   Proposed (needs maintainer ratification): before its first daemon call, each run of the publish step (the first run,
   a retry, a resume) writes the trade store and waits for the end of the write, for at most 10 s, as rule 1 does for the
   marker (`MuSigTradeService.persistBeforeDepositPublish`). So the store holds the state `TAKER_SIGNED_DEPOSIT_TX`, both
   deposit PSBTs and the peer's partial signatures before musigd can publish. The process may end at any time after it:
   the next start has the signed trade and publishes again. The write runs outside of the monitor and the lane of the
   trade. After a failed write, a timeout or an interrupt of the wait, the daemon is not called, the state stays, the
   peer gets no report, and the step is kept with RETRY (rule 4). A step which is not current anymore after the write
   (rule 23) calls no daemon either. A write which timed out may still reach the disk, which is harmless, as its data
   was set before the step started and does not go back. The daemon problem of a failed write describes the last run
   only (`NOT_SENT`, `NOT_APPLIED_RETRYABLE`) and replaces the record of an earlier run which did reach musigd, for
   example one in doubt, one refused with `DEPOSIT_TIMED_OUT` or one refused for good (the decision ALERT). So it does
   not say that nothing was published. The alert of the earlier record (`DEPOSIT_TIMED_OUT` of the refused publish,
   `STEP_REFUSED`) ends, and the step runs again with the short delays of rule 9, also after an ALERT, which has no
   timer. The alert and the delay return when the disk works and musigd answers the same again.

## Decision

4. `MuSigStepFailurePolicy.decide` maps a failure to one of FAIL, RETRY, RECONCILE, ALERT or DROP:

   | Failure | Before the commit point | Marker written | Past the commit point |
   |---|---|---|---|
   | the step failed its checks (rule 6) | FAIL | DROP | DROP |
   | the daemon's state made the step obsolete (rule 6a) | FAIL | DROP | DROP |
   | `NOT_APPLIED_PERMANENT` | FAIL | RECONCILE | ALERT |
   | `NOT_APPLIED_RETRYABLE` | RETRY | RETRY | RETRY |
   | `MAYBE_APPLIED` | RECONCILE | RECONCILE | RECONCILE |
   | reason `SETUP_ABORTED` | FAIL | FAIL | by its outcome |
   | reason `DEPOSIT_TIMED_OUT` | by its outcome | RETRY | RETRY |
   | failed completed write before the call | RETRY | RETRY | RETRY |
   | any other local failure | FAIL | ALERT | ALERT |

5. Before the commit point, a step that would be retried or reconciled fails instead once the trade is older than `SETUP_TTL` (24 h after the take offer date, ADR-0002 D2). The policy decides it when a step fails. The trade service also checks it before it runs a kept step of a setup again (at the retry timer and at a resume), so a step which does not fail again, for example one held by rule 16, ends its setup there instead of running. The setup expiry sweep (`mu-sig-pending-setups.md` rule 5) ends a setup also without a kept step, for example one which waits for a message of the peer, at the start of the trade service and then every 10 minutes. The trade service, at the retry, the resume and the sweep, counts a maker's setup from the maker's own admission date, a stored setup of the maker, which has none after a restart, from the earlier of the take offer date and the start of the trade service, and a taker's setup from its take offer date (the expiry start). The taker chooses the take offer date, but the contract does not parse with a date more than two hours after the clock of the receiver (`Contract.verify`, `NetworkDataValidation.validateDate`). So the policy, which counts from the take offer date, ends a setup of the maker at most 26 h after the maker received the request, and sooner for a take offer date dated back. The trade service ends it 24 h after the admission, plus at most the 10 minutes of the sweep; after a restart, which loses the admission date, at most 26 h after it. A setup which ends so while its step waits for a fresh fee estimate (the reason `FEE_ESTIMATE_STALE`, at the failing call or in the kept daemon problem) fails with `FEE_RATE_NOT_AGREED`, an expected failure (`fee-rate-agreement.md` rule 9). A step which the daemon refuses for wallet funds (the reason `INSUFFICIENT_FUNDS`, at the failing call or in the kept daemon problem) ends its setup earlier: `UNFUNDED_SETUP_GRACE` (1 h) after the first failure of that step for wallet funds, for both roles (BT-56). The daemon problem keeps that date (`reasonFirstDate`, `trade.proto`), which restarts when the reason of the step changes, so a step kept for another reason first, for example a stale fee estimate, still gets the full hour. A step whose reason alternates between wallet funds and another reason restarts the hour at each change, so it ends at `SETUP_TTL` at the latest, not after one hour. A node which was offline past the hour ends the setup at its resume, without one more try, as at `SETUP_TTL`. The peer's daemon holds the coins which it reserved for the setup until the setup ends, and nothing tells the peer of the missing funds before the end, so the peer must not wait 24 h. The hour lets the user send funds and wait for one confirmation. A setup which ends so, or at `SETUP_TTL` while its step waits for wallet funds, fails with `INSUFFICIENT_FUNDS` (`trade.proto` 13), an expected failure: the user gets the failure popup and a text of its own (`muSig.trade.pending.failed.INSUFFICIENT_FUNDS`), not the error popup with the stack trace. The peer's report of it shows an attributed text ("Your peer reports ..."). A setup which the trade service ends for another reason, or without a kept step, fails with `SETUP_EXPIRED` (`trade.proto` 14), an expected failure: nothing was signed. A setup which the policy ends when its step fails takes the failure of that step's error, so another reason than the two above ends with `UNKNOWN` there.
6. A step fails its checks when the verification of a peer message (`verify` and the trade ID and sender checks) or
   the preconditions of a local event (`verifyIntegrity`) throw. The handler has then changed nothing and called no
   daemon; the MuSig handler bases mark it with `MuSigStepRefusedException`. Before the commit point such a step fails
   the trade as before. From the marker on the peer may hold a DepositTx it can publish, so a malformed or replayed
   message must not end the trade (ADR-0009 R2, Open point 13): the trade drops the message or event (DROP), keeps its
   state, records no daemon problem and reports nothing to the peer. The peer can still send a valid message. Any
   other local failure, for example an unreadable daemon response after `SignDepositTx`, may follow a daemon call
   whose effect is unknown: from the marker on it raises the ALERT, with the reason `UNKNOWN` and the outcome
   `MAYBE_APPLIED` in the daemon problem. A peer message whose type no state of the role takes does not reach a step:
   from the marker on the protocol drops it before the state machine, with no daemon problem and no report
   (`queued-trade-messages.md` rule 9). Before the marker it fails the trade.
6b. The signing step of a custom payout previews the payout (`PreviewCustomPayoutTx`, which signs and stores nothing)
    before it signs. A preview which the daemon refuses for good for the payout's values (the outcome
    `NOT_APPLIED_PERMANENT` with `FEE_TOO_LOW`, `PAYOUT_NOT_BUILDABLE` or `INVALID_REQUEST`, the refusals of the split
    and the rate in `rpc.proto`), or one which fails the Java checks, is a refusal of rule 6 although the handler called
    the daemon, as nothing in the daemon changed: the trade drops the acceptance and keeps nothing which would sign
    later without the user. The trade never replaces a stored mediation result (ADR-0006 D2), so the trader answers
    the refusal with the rejection and arbitration. A permanent refusal for another reason concerns the trade itself
    (for example `ILLEGAL_STATE`, `TRADE_DEGRADED`, `TRADE_QUARANTINED`, `TRADE_NOT_FOUND`), which no rejection of the
    payout's values answers: it is a failed daemon call of rule 4, which raises the ALERT. Any other failure of the
    preview may succeed later, for example `CHAIN_BACKEND_UNAVAILABLE`, `DAEMON_NOT_READY`, a transport failure or a
    status without an `ErrorDetail` (decoded as not applied, as the preview stores nothing). It is a failed daemon call
    of rule 4: the step is kept and runs again with the same request.
6a. A step is obsolete when the handler called musigd and the daemon's own state made the step unnecessary, so the
    refusal changed nothing which the trade relies on. The only case is a message G after the daemon's own forced
    close (`close-timeouts.md` rule 11), which the handler marks with `MuSigStepObsoleteException` only after
    `GetTradeStatus` confirmed `TradeClosed:Forced`. It is not a refusal of rule 6, as the handler called the daemon,
    but it is decided the same way: DROP from the marker on, with no daemon problem and no report.
6c. The step of the own Warning Tx (`PublishWarningTx`) is a user's request which never runs again by itself
    (`warning-path.md` rule 22). Every failure of its daemon call, and an answer whose tx is not the own Warning Tx of
    the setup, is a refusal of rule 6 although the handler called the daemon: DROP, with no daemon problem, so it never
    replaces the record of another kept step. A failure which may have applied, which includes that answer with
    another tx, asks for the daemon's status, and the trade follows the daemon's state.
7. FAIL moves the trade to `FAILED` and reports the error to the peer (`peer-error-reports.md` rules 7 and 8). Before the commit point the trade service then asks musigd to abort the setup and to unlock its coins (`mu-sig-pending-setups.md` rule 8).
8. RETRY, RECONCILE and ALERT keep the state, put the event back into the event queue and fire no error event, so the
   peer gets no report (`Fsm.decideFailedEvent` returns KEEP). DROP keeps the state too, but discards the event. The trade records the daemon problem
   (`MuSigTrade.daemonProblem`, field 6): the step, the reason, the outcome, the decision, the number of attempts of
   the step, the first and the last date, and a txid that the daemon names. The record holds no daemon description.
   It is removed when the step completes. A new event is not kept while another event of its type is queued: the
   protocol drops it and leaves the daemon problem record and the timer of the trade as they are
   (`queued-trade-messages.md` rule 6).

## Retry and reconciliation

9. The trade service runs a kept step again outside of `Fsm.handle`, in a task of the trade executor. The delay is
   1 s for the first attempt and doubles up to 60 s. A step kept for `DEPOSIT_TIMED_OUT` (rule 4,
   `deposit-confirmation.md` rule 13) or `DEPOSIT_RECLAIMING` (rule 24a, a custom payout signature) waits 10 min instead: its answer changes with a block at most, and `RECLAIMING`
   can last until the reclaim is final, so a retry per minute would only repeat the refusal and its log line. A trade
   which reaches a final state cancels its retry timer (`MuSigTradeService.onTradeStateChanged`). An ALERT schedules
   no retry: the step runs again only when the trade service resumes the open trades (rule 14).
10. While trading is halted or the version is below the minimum, the retry waits 60 s and checks again.
11. RECONCILE asks the daemon for the trade status (`GetTradeStatus`, with the call deadline) before the step runs
    again. `MuSigStepFailurePolicy.decideAfterStatus` decides:
    - The daemon does not know the trade (`TRADE_NOT_FOUND`) or cannot load it (`unloadable`): FAIL before the commit
      point, ALERT from the marker on (lost keys, ADR-0009 R2).
    - `aborted`: FAIL before the commit point and with the marker, as the daemon never committed `SignDepositTx`;
      ALERT past the commit point.
    - `setup` with a permanently refused step and the marker: the status is no word of the daemon, as another call of
      the step, for example the one of a dropped copy of message D or an earlier one of the queued message C, can still wait
      in musigd and commit `SignDepositTx` after the status was read. The trade service asks for the word (rule 11a).
    - Any other status, also one unknown to bisq2 or of a daemon without `GetTradeStatus`: a refused step past the
      marker raises the ALERT, any other step runs again.
    - If `GetTradeStatus` fails, the reconciliation waits for the next retry.
    - A trade which ended while the status was read or while the reconciliation waited for the step in flight is left as it is: no attempt is counted, no timer is armed and no abort is asked for (rule 9).
11a. A read of the status `setup` never fails a trade at the marker. Only musigd's word that nothing was committed and nothing will be does: the answer OK of `AbortTradeSetup`, the status `aborted`, or `SETUP_ABORTED` (rule 4). The abort takes the same locks in musigd as `SignDepositTx` (the wallet lock and the lock of the trade), so either the step committed before, which musigd answers with `TRADE_COMMITTED`, or no call of the trade commits any more (bisq-musig ADR-0004 D7). This reading of D7 and of ADR-0009 R1 with INV-0009-13, that a status `setup` is no word, is proposed and needs the maintainers' ratification. `RECLAIMED` with `DEPOSIT_TIMED_OUT` stays: it concerns a committed trade (`deposit-confirmation.md` rule 13). A reconciliation which reads `setup` for a refused step at the marker does the following under the monitor of the trade (`MuSigTradeService.reconcileKeptStep`), and the step does not run:
    - It counts one more attempt in the daemon problem record and sets its last date, so that a trade which waits for the word shows the delay (`STEP_DELAYED`) as a step which fails again does, and it arms the timer of rule 9. Both come before the call and do not depend on its answer, so no lost answer leaves the trade without a timer.
    - If no abort of the trade runs or waits, it calls `AbortTradeSetup` on the executor of the releases (`mu-sig-pending-setups.md` rule 8) with a deadline of 10 s, as a call which waits for musigd's wallet lock holds that one thread. The wait holds no worker of the trade tasks. A failure of the call is no word.
    - OK, also with pending coins (musigd aborted the setup and unlocks the rest itself): a task in the lane of the trade waits for the step in flight and fails the trade if it is still at the marker and not final. Past the commit point the trade keeps its state, also if musigd reports the setup as aborted, as the trade is the authority on what left the node; an error is logged and the transient alert of rule 13 is raised at once, as the resume raises it for the status `aborted`.
    - Every other answer decides nothing by itself and is only logged, also `TRADE_COMMITTED`: musigd can have committed in memory only, with the status still `setup`, after a write of the commit which reported an error. The next step of the trade stores the commit, or a restart of musigd aborts the setup or, if that write reached the disk all the same, loads the trade as `live` (read from bisq-musig, `rpc/src/durable_trades.rs`). The next reconciliation reads the status: `aborted` fails the trade, `setup` asks for the abort again, and any other status raises the ALERT (rule 11), for example `live`, `degraded` or one which bisq2 does not know, such as `unsettled` of a newer musigd, which reports it only for a trade whose commit it stored. A daemon without the call answers UNIMPLEMENTED, so the trade waits until musigd aborts the setup at its `SETUP_TTL` or at its restart.
    - No abort is called before the marker (the status `setup` fails a refused step there), for a step in doubt (`MAYBE_APPLIED`, which runs again), for a step kept with RETRY (such as a message C which is held for a reclaim, rule 24a), while trading is halted or the version is below the minimum (rule 10), or while musigd is not ready (rule 15). The call can wait on the one thread behind releases and the aborts of other trades, so all this is checked in the reconciliation and again right before the call, with the state, the commit position and the refused step in the record; a call which is not made leaves the timer as it is. A call which began before can still end the trade then, as the end of an expired setup can.
12. A step runs again with a request built from stored trade data and the stored event only. musigd answers a repeated
    request of a completed step from its stored response (ADR-0009 D4). The stored responses live as long as the daemon
    runs (residual risks).
13. After a start, the trade service continues every open trade once: it reconciles or retries a kept step and fires
    the automatic step of the stored state. A trade without a kept step first asks the daemon for its trade status
    (`GetTradeStatus`, outside of the monitor of the trade), and `MuSigStepFailurePolicy.decideOnResume` decides.
    If the state or the commit position of the trade changed while the call waited, for example because a step
    wrote the marker meanwhile (rule 22), the status belongs to an older state and decides nothing; the trade goes on:
    - Before the commit point: `aborted` fails the trade (the daemon ended the setup); any other answer, also
      `TRADE_NOT_FOUND`, lets it go on, and the next step decides by rule 4.
    - From the marker on: as rule 11 for a step that was not refused. A trade which the daemon does not know, cannot
      load or reports as `aborted` past the commit point, a trade reported as `degraded` or with an error state
      such as `Reorged` or `StaleStore`, raises the alert.
      The alert is not persisted: it is the transient `MuSigTrade.daemonStatusAlertObservable()` and a log line, and
      the next resume sets it again or clears it. The trade keeps its state and goes on. The user must know of a
      degraded trade because musigd still sends its stored txs and answers the peer's moves, but refuses every own
      step which signs or releases a key share (rule 13a). A daemon state on the Warning path
      (`MuSigDaemonTradeStatus.isOnTheWarningPath`: `BuyersWarning`, `SellersWarning`, and the closures
      `TradeClosed:Penalty`, `:BuyersRedirect`, `:SellersRedirect`, `:BuyersClaim`, `:SellersClaim`) raises no alert
      by this rule: the trade follows it into a state which shows it (`warning-path.md`), and the trade service raises
      the alert only while the trade cannot follow (`warning-path.md` rule 9). The closures which a bisq2 step makes
      (`TradeClosed:Cooperative`, `:Forced`, `:Custom`) raise no alert: the kept step of the trade replays them.
    - The resume then follows a closure which the daemon reached while the trade was not running, as the snapshots
      do (`close-timeouts.md` rule 10, `warning-path.md` rule 6). A closed trade which the user has not moved to the
      history yet reads its closure again (`warning-path.md` rule 11).
    - If `GetTradeStatus` fails, the trade goes on without it.
13b. While the daemon's last trade status is on the Warning path, or the trade is in a Warning state
    (`MuSigTrade.isOnTheWarningPath`), the trade ends on the chain and not with the payment steps, so a payment sent or
    confirmed then could not be settled by the trade. The trade service refuses both payment steps
    (`paymentInitiated`, `paymentReceiptConfirmed`) with `MuSigWarningPathException`, and the desktop disables the
    buttons of both steps for a Warning Tx of either trader (BU-91). The status decides on the payment screen: a trade
    which follows the daemon leaves the payment states for a state of the Warning path (`warning-path.md`), but a
    trade which a trading restriction holds in its state stays on the payment screen, and a status which a snapshot, a
    close timeout or the resume read disables the buttons then. The trade state covers a call in a Warning state
    before the first status read of a run (an API call, for example), which would otherwise wait unseen in the event
    queue, as a Warning state has no payment transition. A refusal while the question was shown says why
    (`muSig.trade.state.paymentStep.warningPath`). Limits: a missing status counts as not on the Warning path, and
    musigd moves to the peer's Warning state only when the peer's Warning Tx confirms (`TradeChainStatus.spends` lists
    confirmed spends only). Before the first status read of a run, and while the peer's Warning Tx is in the mempool,
    neither the buttons nor the trade service refuse the step; musigd's state check refuses it once its state is on
    the Warning path, and a release of the seller's key share during the mempool window races the Warning Tx, which
    musigd answers with the Redirect Tx if the Warning Tx wins. The payment steps run on the UI thread, so they read
    no status from musigd themselves.
    A receipt confirmation from the cutoff block on is not refused for its lateness: it needs the seller's acknowledgement of its stage, which the trade service checks after this rule (`seller-release-cutoff.md` rules 8 and 9).
13a. musigd refuses each step of a degraded trade which signs or releases a key share with `TRADE_DEGRADED`
    (FAILED_PRECONDITION, NOT_APPLIED_PERMANENT). At bisq-musig 13ed411 the gate is on ten handlers of
    `rpc/src/server.rs`: `GetNonceShares`, `GetPartialSignatures`, `SignDepositTx`, `PublishDepositTx`, `SignSwapTx`,
    `CloseTrade`, `PublishWarningTx`, `BumpFee`, `SignCustomPayoutTx` and `CustomCloseTrade`; a completed step is
    answered from the store before the gate. The seller's `CloseTrade` without a key share (the forced close of `close-timeouts.md`) is
    exempt, as it only queues the stored Swap Tx. A setup is never degraded, so the refusal reaches a committed trade:
    from the marker on it is reconciled (rule 11) and raises the ALERT, past the commit point it raises the ALERT at
    once. It never fails a committed trade. A degraded buyer that cannot close after message F is closed by musigd
    from the seller's Swap Tx (`close-timeouts.md`).

## Daemon not ready (BI-24)

14. musigd is ready for trades when its `GetInfo` report exists and its readiness says that it has a trade wallet and
    allows trades (`MuSigDaemonInfo.readyForTrades`). The trade service resumes the open trades
    (`MuSigTradeService.resumeTrades`): at its start if musigd is ready, on each change from not ready to ready, when
    a ready daemon reports a new instance ID (`GetInfo` `instanceId`, so a daemon restart which kept it ready), when
    the wallet opens, when the open wallet completes its sync (rule 16), and when a trade restriction (an emergency halt or a minimum version) is lifted. Resuming opens
    the chain status stream of each committed trade (`deposit-confirmation.md` rule 4), also while trading is
    restricted, and then runs rule 13 unless trading is restricted. A resume can follow another one
    closely, for example at start and when the wallet opens; a repeated step gets the stored response of musigd
    (rule 12).
15. While musigd is not ready, the trade service calls no trade RPC on its own: it does not resume, a kept step does
    not run, no chain status stream is opened, and the release of an ended setup waits (`mu-sig-pending-setups.md`
    rule 8). The kept problem stays recorded. A step that the user or a peer
    message starts still runs, and a daemon error keeps it by rule 8.
16. A step which needs the open wallet fails with `WALLET_NOT_OPEN`, a retryable error. It is kept by rule 8 and runs
    again when the wallet opens. The trade service does not ask for the wallet state itself; the application passes
    the open wallet and whether the wallet reported its sync as complete (`getWalletSynced`, `wallet-state.md` rule 9)
    to it. Until the application passed it, the trade service counts the wallet as not synced, so an application
    which misses the wiring holds the trades instead of funding from an unknown wallet. An application without a
    wallet service passes "synced" itself, as musigd then refuses an unfunded deposit on its own. While the open wallet syncs, the wallet may still count a coin which a block that it has not scanned yet
    spent, and a step which funds or signs from it could use that coin. So until the wallet reports the completed sync
    (BI-24), also while the sync state is unknown, for example after a failed `IsWalletReady` call:
    - the resume of rule 14 runs no step of a trade before the commit point (a setup); it resumes the committed
      trades. For a new ready daemon instance the trade service counts the wallet as not synced and then runs the
      handler which the application set (`MuSigTradeService.setNewDaemonInstanceHandler`), so the resume for a
      restarted musigd holds the setups whenever the handler resets the wallet report. The desktop application resets
      the report with it and asks the new daemon (`wallet-state.md` rule 9); the first synced report of the new daemon
      resumes the setups. A handler which fails before the wallet reset its report leaves them held until the report
      changes to synced. So the handler resets first: `WalletService.onDaemonInstanceChanged` resets the report
      before it asks, and the observers of the report cannot make the reset fail, as `Observable` logs their
      exceptions. A failure after the reset leaves the report at "not synced", and the next answer resumes the
      setups. An application which sets no handler keeps the report which it passed;
    - a kept step of a setup does not run when its retry timer fires (rule 8); the resume at the end of the sync runs
      it;
    - the maker rejects a take offer request with `OFFER_NOT_AVAILABLE` before it creates the trade. It checks the
      sync after the protocol version, the identity and contract signature of the taker and that it knows the
      taker's user profile, so only the taker of the signed contract learns that the maker's wallet syncs. The other
      checks come after it. Unlike the short drop of rule 19, a sync can take long, so the taker gets the answer:
      its trade ends, and it can take the offer again later;
    - the taker cannot confirm a take (`take-offer.md`, wallet affordability check);
    - the setup steps of message A (maker), message B (taker) and message C (maker) call no daemon RPC
      (`MuSigTradeService.verifyWalletSyncedForSetup`, `MuSigWalletNotSyncedException`). musigd selects the inputs
      of the own half deposit at `GetNonceShares` (A and B), and `SignDepositTx` later signs exactly these inputs,
      so a later gate cannot keep a spent input out. These steps start with a peer message, so no other gate of
      this rule covers them. The step is kept by rule 8 like a failed write of the marker;
    - a step which would sign the DepositTx of a trade before the commit point does not write the marker of rule 24
      and does not call `SignDepositTx` (`MuSigWalletNotSyncedException`). This second check covers a wallet which
      stopped reporting the sync after the start of the step (message C) and message D of the taker, whose first
      call is the signing. A call before it (`GetPartialSignatures` of the maker) musigd answers again from its
      stored response (rule 12). It is kept by rule 8 like a failed write of the marker, so it runs again, or ends
      with its setup at `SETUP_TTL` (rule 5). The retry timer of a held step stays armed at the longest delay of
      rule 8 for this check.
    Message C of a maker with the marker (a retry, the replay of rule 24a, a copy from the network) passes the check of
    its handler like any message C, so it waits for the sync without a daemon call. It may be the run which signs first.
    No other gate of this rule holds a committed trade. Its steps (`SignDepositTx` after the marker, `PublishDepositTx`,
    `GetPartialSignatures` and `SignSwapTx` for the release, `CloseTrade`) sign or publish what the trade committed to,
    and musigd selects no wallet coin for them (`CloseTrade` imports the payout key into the wallet). A step of a
    committed trade which needs the open wallet fails and runs again as the first sentence of this rule says.
    The report of the completed sync of the open wallet resumes the open trades. Other steps which a peer message or
    the user starts still run. The open trade view (by the hint of `wallet-state.md` rule 8) says that the steps which need the wallet wait for the sync, unless it shows an
    alert of rule 20.

## Rejected tasks (BT-08)

17. The trade service runs every step in a task of its bounded trade executor. A user action whose task the executor
    rejects gets the `RejectedExecutionException`, so the UI can tell the user.
18. A task which nobody waits for (a peer message, the deposit confirmation, a close timeout, a retry, a resume, the
    dispute message processing) is not lost when the executor rejects it or does not exist yet: the trade service
    submits it again after 1 s, doubling up to 60 s. At most 1000 such tasks wait; a task above the bound is dropped and
    logged, so that a peer cannot fill the memory. After shutdown nothing is submitted again.
19. A take offer request creates and persists a trade. The maker drops the request before it creates the trade if its
    task could not run now: no executor, a shut down executor or a full queue. Tasks of other trades which wait for a
    new submission (rule 18) do not count, so the backlog of one trade does not drop every new taker. The taker gets no
    report; its take times out, and the taker can take again. The check and the later submit are not atomic: a task
    which is rejected in between is submitted again by rule 18.

## Alert to the user

20. The open trade view shows one alert for a problem which the trade state does not show (`MuSigTradeAlert.find`),
    the most severe one first:
    - `STEP_REFUSED`: a daemon problem with the decision ALERT (rule 4 and 11). The user is asked to report the trade
      to the mediator.
    - `DEPOSIT_TIMED_OUT`: before `DEPOSIT_TX_CONFIRMED`, the daemon reports the deposit timeout `RECLAIMING` or
      `RECLAIMED` (not an unknown value), or a kept `PublishDepositTx` was refused with `DEPOSIT_TIMED_OUT`
      (`deposit-confirmation.md` rule 13). Shown at once, and above `DAEMON_STATUS`, as its "do not send any payment"
      is the more urgent message.
    - `DAEMON_STATUS`: the daemon's trade status at the last resume raised the alert (rule 13), or the status check of
      a chain snapshot or a close timeout found the trade on the Warning path (`close-timeouts.md` rules 7, 8 and 10),
      or the status check of a snapshot found `RECLAIMED` for a trade past `DEPOSIT_TX_CONFIRMED`
      (`deposit-confirmation.md` rule 13), or musigd answered OK to the abort of rule 11a for a trade past its commit
      point.
      The user is asked to report the trade to the mediator if the problem stays after a restart of the wallet. While
      the daemon's last trade status is on the Warning path and the trade has not followed it to a state of
      `warning-path.md` rule 1, the banner has a text of its own
      (`muSig.trade.pending.alert.DAEMON_STATUS.warningPath`): the trade follows once it can (for example after a
      halt of trading), and a restart does not help, so the user is asked to keep Bisq running and online, and to
      report the trade to the mediator if the message stays. The text also tells both roles not to send or confirm a
      payment, as the payment screen below it stays usable. A trade which followed shows the Warning path in its own
      step, so an alert there (a degraded trade) has the general text. Every path that raises the alert from a daemon
      status (the resume, the status check of a snapshot, the close timeouts) keeps that status on the trade.
    - `DEPOSIT_REORGED`: the trade moved on after the confirmation, and the daemon's chain watch shows the DepositTx
      without a confirmation (`deposit-confirmation.md` rule 9). The buyer cannot confirm the payment meanwhile:
      `MuSigTradeService.paymentInitiated` throws `MuSigDepositTxNotConfirmedException` with its reason, and the view
      shows a warning. The same happens without a snapshot of this run and with a conflicted input.
    - `CHAIN_ALERT`: the chain watch reports an alert or a conflicted deposit (`deposit-confirmation.md` rule 5).
    - `DEPOSIT_NOT_CONFIRMED`: the DepositTx of a trade with the marker has no confirmation 2 h after the marker date
      (`deposit-confirmation.md` rule 12).
    - `CLOSE_DELAYED`: the buyer's close timeout passed and the daemon has not closed the trade from the seller's
      SwapTx (`MuSigTrade.closeTradeDelayedObservable()`); the trade service logs it as a warning at every check.
    - `INSUFFICIENT_FUNDS`: before the commit point (`MuSigTrade.isCommitted`), a kept step (decision RETRY) whose
      daemon problem has the reason `INSUFFICIENT_FUNDS`, at once. `GetNonceShares` answers it (NOT_APPLIED_RETRYABLE)
      when the wallet cannot fund the deposit, its fee and, with a chain engine, the Redirect reserve (ADR-0003 D4
      (e)). The setup waits for funds until `SETUP_TTL` (rule 5) and then fails with `INSUFFICIENT_FUNDS`. The text
      names the setup expiry, which a committed trade does not have, so a committed step with that reason (a fee bump
      child, which no bisq2 step calls yet) shows `STEP_DELAYED` after its time. musigd names the reserve R and what
      one new confirmed coin must hold (`ErrorDetail.reserveShortfall`, RP-30); the daemon problem stores both
      (`MuSigDaemonProblem.reserveShortfall`, the latest answer, as a change of the wallet's coins changes it) and the
      text names both amounts (`muSig.trade.pending.alert.INSUFFICIENT_FUNDS.amounts`). Without them, from a daemon
      without a chain engine, the text names the reserve without its amount. The take offer check
      (`MuSigTakerFunding`) does not count the reserve; its warning says that the reserve comes on top.
    - `FEE_ESTIMATE_STALE`: a kept step (decision RETRY) whose daemon problem has the reason `FEE_ESTIMATE_STALE`, at
      once: the daemon has no fresh fee estimate (`fee-rate-agreement.md` rule 9), for example at the taker's
      `InitTrade`.
    - `FEES_TOO_HIGH`: a kept step (decision RETRY) whose daemon problem has the reason `FEES_TOO_HIGH`, at once: the
      needed fee passes the spend cap. Only `PublishWarningTx` answers it, and its step keeps no daemon problem
      (`warning-path.md` rule 22), so it does not occur today.
    - `STEP_DELAYED`: a kept step which is retried or reconciled has failed for 5 min or more (the first and the last
      date of the daemon problem), so a short outage of the daemon stays quiet.
    A final trade shows no alert. The view recomputes it when the daemon problem, the daemon status alert, the
    daemon trade status of the last snapshot, the deposit status, the overdue deposit confirmation, the close delay or the trade state changes.

## Daemon calls (BI-22)

21. The trade service runs the tasks of one trade one after the other, in the order in which it submitted them (the
    lane of the trade, `MuSigTradeTaskLanes`). The lanes of all trades share 8 workers. A task which waits for musigd
    holds its worker, but not the tasks of other trades. A task of the same trade which waits for that step (rule 25)
    holds one more worker, so one trade holds at most two workers while its call waits. The tasks of other trades run
    while a worker is free. A daemon which does not answer at all holds the calls of all trades until their deadline;
    once all 8 workers wait, the tasks of every trade wait for a free worker. The wait of a step for its completed write
    (rules 1 and 3), at most 10 s in each run, counts like a wait for musigd. One persistence thread writes all stores,
    so a disk which hangs holds each trade which is in such a step. At most 100 tasks wait in the lanes. A task
    above that bound is rejected as by rule 17 or 18, and a take offer request is dropped by rule 19. A step releases
    the lane of its trade for its daemon calls (rule 22): the next tasks of the trade then run on other workers, and
    the rest of the releasing task runs at the same time as them. Each of them changes the trade only under the
    monitor of the protocol.
22. A step whose handler calls musigd (`MuSigDaemonStep`: the take offer, the setup messages A to D, the publish of
    the DepositTx, the payment, the payment receipt, the close timeout and the closing messages) runs in three parts:
    1. Under the monitor of the protocol, the protocol finds the transition of the event and runs the checks of the
       handler. A failed check goes to the failure policy (rule 4), as before.
    2. The protocol releases the monitor and the lane of the trade, and the handler calls musigd. In this part the
       handler changes the trade only through the guard of the step (rule 24).
    3. Under the monitor again, the protocol commits the step and sends its messages, but only if the trade is still
       in the state in which the step started and the trade service has not removed the trade. A failure of the
       calls goes to the failure policy here, as before.
23. If the state changed or the trade service removed the trade during the calls, the protocol discards their result
    and sends nothing. It handles the event again from the new state: the event may have another transition, wait in
    the event queue, or be dropped, for example in a final state. For a removed trade no step starts. musigd keeps
    what it did, and a repeated call gets its stored response (rule 12).
24. The write-ahead marker of rule 1 is set in memory under the monitor, and only while the step is current. The write
    of the store and its wait run outside of the monitor; the copy of the store which is written is taken under the
    monitor, so it does not mix fields of the trade from before and after a concurrent change. The copy is submitted
    to the persistence thread under the monitor as well, as an ordered write of the store client
    (`store-write-results.md` rule 5), which takes the lock of the client inside the monitor. A marker which a failed
    write takes back is taken back under the monitor. After the write the deposit observation starts under the
    monitor, again only while the step is current. A step which is not current anymore after the write does not
    sign. Its marker stays on disk and in memory, so the trade counts as committed, which is the safe side. As the
    marker is set before the write, a peer's error report which arrives during the write or the signing finds it and
    does not end the trade (`peer-error-reports.md`). The end of an expired setup (rule 5) checks the marker under the
    monitor after it waited for the step in flight (rule 25). So either the step set the marker first, and the end
    leaves the committed trade alone, or the end failed the trade first, and the step does not start from the final
    state (rule 23). The end never runs between the marker and `SignDepositTx`.
24a. Proposed (needs maintainer ratification). The maker's handler of message C writes ahead what a restart needs to
    run the step again: its own `GetPartialSignatures` answer with the contractual txids, and message C in the event
    queue. Without it, a crash between the marker write and the write of the new state leaves a committed maker whose
    taker may hold message D and publish the DepositTx, while the stored trade has neither message C, which the taker
    does not send again, nor the txids which its own Warning Tx needs.
    - The handler changes both in the guarded action which sets the marker (rule 24), before the marker: first the own
      answer, then the queue, then the marker. So the completed write of rule 1 holds all three. A step which is not
      current anymore, and one which waits for the wallet sync (rule 16), change nothing.
    - A write of the store which another trade starts meanwhile can hold a part of it. Without the marker, message C is
      one which waits and the own answer is one which stays (below). It can also hold the marker without message C, or
      with an earlier one, as a write copies the queue of a trade before it reads the marker. Nothing is signed then:
      the completed write of rule 1 comes after it and before `SignDepositTx`. A crash between the two leaves such a
      trade on disk. If the queue holds none, a new copy of message C completes it. An earlier message C completes it if
      musigd accepts it. Otherwise the trade ends, as the daemon never committed `SignDepositTx`: musigd refuses that
      message for good and then aborts the setup for the trader (rule 11a), or it reports the setup as aborted (rules 11 and 13).
    - Message C replaces the other queued messages of its type (`Fsm.replaceQueuedEvents`, `queued-trade-messages.md`
      rule 6). An earlier message C with other content can wait in the queue, for example one which was kept during
      the wallet sync. musigd refuses its `SignDepositTx` once it signed for the later one.
    - A message C is refused while the trade has the marker and its queue holds another message C: the marker belongs
      to the queued one. The same message, which the network can deliver again, is not refused.
    - When the step completes, its message leaves the queue as after every change of the state. A restart before that
      applies message C from the queue (rule 13) and sends the same requests (rule 12). Message D leaves again with the
      same signatures. A taker which applied the first one drops the copy by its type; a taker which did not, for
      example as the answer of its `SignDepositTx` was lost, runs it, and its daemon answers the equal request from its
      stored response. A failed replay keeps message C, as a kept step does (rule 8).
    - The own answer is written once. The first one which the write-ahead stored stays, and the stored answer, the
      deposit txid and the signatures of message D come from it in every run of message C: a retry, a replay after a
      restart and a copy of the message from the network. musigd gives another answer to a repeated
      `GetPartialSignatures` once it holds the trade in `Deposit` and restarted: it leaves the contractual txids out,
      and the answer of a buyer has the `swapTxInputSighash` of the seller's message C. A message D from that answer
      would have one field more, which the daemon of a taker that signed for the first one refuses in the same run
      (CONFLICTING_REPLAY).
    - A repeated answer is compared with the kept one before the write-ahead and before `SignDepositTx`: the four
      signatures on the peer's txs and `swapTxOutputsHash`, for a seller also `swapTxInputPartialSignature` and
      `swapTxInputSighash`, and the contractual txids if both have them. These two Swap Tx fields of a buyer's repeated
      answer are ignored. A difference is a local failure of the step: past the marker it raises the ALERT and keeps
      message C, and before it, where nothing is signed, it ends the setup. It is not a refusal of message C, which
      would drop it.
    - A trade with the marker and no own answer, as a development build stored it, takes the answer of the daemon. After
      a restart of the daemon that one has no contractual txids, so such a trade has no own Warning Tx.
    - The messages C and D of a buyer carry none of the three Swap Tx fields, whatever the answer of its daemon holds.
    - The `depositPsbt` of message D is the answer of `SignDepositTx` after the marker, so it cannot be written ahead. A
      repeated one has the same bytes while the daemon holds the trade in `Deposit` and did not publish the DepositTx,
      which the daemon of a maker never does.
    - A maker with the marker does not sign for and answer with a DepositTx whose inputs its daemon reports as given up (what the daemon cannot report is in the known limitations). Before
      the first daemon call of each run of message C (a retry, a replay after a restart, a copy of the message from the
      network) the handler asks for the trade status (`MuSigTradeService.verifyDepositNotReclaimed`) and the trade keeps
      the answer. While it reports `RECLAIMING` or `RECLAIMED` (`deposit-confirmation.md` rule 13), the step is kept with
      RETRY and runs again after a block interval (rule 9), or at a confirmed snapshot without a conflict. It shows the alert `DEPOSIT_TIMED_OUT`. If the daemon does
      not answer, the step is kept by rule 8. A refusal of the question for good (`TRADE_QUARANTINED`) is recorded as one of the step, so with the status `setup` only the word of rule 11a ends the trade. A daemon without `GetTradeStatus` reports no reclaim.
    - After a definite failure of the marker write the marker is taken back (rule 1). Message C and the own answer stay,
      and the retry of the kept step writes all three again. The own answer is right for another message C of the taker
      too: the nonces are used once, so musigd gives the same signatures or refuses the call.
25. One step of a trade has its daemon calls in flight at a time. A step which arrives meanwhile waits and runs after
    it, from the state then, in the order of arrival. So does a step which arrives while a caller holds the monitor,
    such as a queued message after a transition or the publish of rule 3. At most one step of an event type waits or
    is in flight; a further one is dropped when it arrives. One exception: a queued event also waits beside a step of
    its type which is not queued (a copy of a kept message under another message ID). From its marker step on a message C in flight is queued itself
    (rule 24a), so no further one starts to wait beside it. A copy which fails is dropped
    and arms no retry (rule 8), so the run of the queued event must not be skipped for it. A message C which another one
    replaced in the queue at the marker while it waited is refused when it runs, before a daemon call (rule 24a). If that
    marker was taken back, it runs as before the marker: with other nonce shares musigd refuses it, which ends the setup
    before the commit point. Most daemon steps change the
    state, so a further one of their type would run from the new state and be dropped there. The late key share on the
    Warning path (`PaymentReceivedMessage_F` of the buyer, `CooperativeClosureMessage_G` of the seller) is a daemon
    step which keeps the state; the first one hands the key share of the peer to musigd, which is one value for each
    trade (`queued-trade-messages.md` rule 6). This bounds what copies of a peer message with other message IDs can
    defer, as the one-event-per-type rule of the `Fsm` event queue does. A deferred step is kept in memory only: a
    queued message among them stays in the event queue, and the publish is fired again when the trade continues after
    a start, as is the finalization of a custom payout (both PSBTs of the same tx stored). A deferred trade message
    of the peer is checked again for a trading restriction and for the ban of its sender when it runs (rules 4a and 4b
    of `queued-trade-messages.md`), so a restriction which begins while it waits holds it in the event queue. A deferred
    own step which a trading restriction holds back (an action of the user, the replay of a custom payout signature
    or the finalization of a custom payout) is checked again for the restriction right before it starts (rule 1b of
    `trade-restrictions.md`), so a restriction which begins while it waits holds it back as well. Other events,
    such as a peer's error report, a chain event or a timeout, run at once. Every handler which calls musigd is a step,
    the signing and the finalization of a custom payout included (`custom-payout-settlement.md`). The tasks of the trade
    service which check the trade under its monitor and then act on it (the mediation and dispute tasks, the resume
    of rule 13, the reconciliation of rule 11, the end of a trade by the answer of its abort of rule 11a and the end of
    an expired setup of rule 5) wait until no step is in flight, so that they see its result. A mediation settlement message (the custom payout PSBT or the rejection of
    the mediation result) whose sender is not the peer of the trade is dropped before this wait, so that only the
    peer can make a task of its trade wait for a step (and hold the second worker of rule 21).

## Residual risks

- **The requests are rebuilt, not stored.** ADR-0009 D4 asks bisq2 to store the bytes of each mutating request
  (`MuSigTrade` field 7) and to send them again. bisq2 rebuilds the request from the stored trade data and the stored
  message instead. This sends the same bytes only while every input is stored or constant. The fee rates are stored
  with the trade once agreed, or are read from the queued message B (`fee-rate-agreement.md` rules 6 and 7), so no
  live estimate enters a rebuilt request. Another input which changes between two attempts would still give
  CONFLICTING_REPLAY. What removes it: the stored requests of ADR-0009 D4. Who decides: the bisq2 developers.
- **An abort which waits for musigd's wallet lock keeps a thread of musigd.** musigd (read at `b348c96`) does not cancel a call which its client gave up: each `AbortTradeSetup` which waits for the wallet lock holds a thread of the blocking pool, which `GetTradeStatus` and the steps of other trades need too. The pool has the default size of its runtime (512 threads, not measured). The calls of rule 11a have a deadline of 10 s and no limit of attempts while the status reads `setup`, unlike a release (60 s, 10 attempts until the next sweep or resume). The one thread on which bisq2 calls bounds them: about six abandoned calls per minute in sum over all trades (arithmetic, not measured), and at most one per minute for one trade, as its timer waits up to 60 s. A wallet lock which is held for more than an hour with six or more refused trades at the marker could so fill the pool, and time-critical calls of other trades would wait. The peer of a trade can send the refused message, but does not control the wallet lock. The same thread delays the releases of other trades by 10 s per trade and round. What removes it: a limit of the wait for the wallet lock in musigd, which is required before real funds. Who decides: the bisq-musig developers.
- **A user event is retried without a bound.** A kept user action, such as the seller's payment receipt
  confirmation, runs again on the retry timer until it completes; the user cannot cancel it. What removes it: a
  bound on the retry of a user event, after which the user confirms again. Who decides: the bisq2 developers.
- **A trade has one daemon problem slot.** Each kept step writes its record there, with RETRY, RECONCILE or ALERT (`MuSigProtocol.decideFailedEvent`), and `MuSigDaemonProblem.next` takes over nothing from the record of another step. So the last kept step replaces the record of the step which was kept before, and both events stay in the event queue. It needs no fault of the trade peer (`MuSigSettlementCharacterizationTest.anotherKeptStepTakesTheRecordOfAnAcceptanceInDoubt`): a buyer in `BUYER_INITIATED_PAYMENT` has a kept acceptance of the mediation result whose outcome is in doubt (RECONCILE). The normal message F of the seller arrives, and its `CloseTrade` is kept: RETRY or RECONCILE while musigd is down or cannot answer, ALERT when musigd refuses the close for good, for example with `ILLEGAL_STATE` after it signed the custom payout of the acceptance in doubt, from which no cooperative close follows (read from bisq-musig and not reproduced against musigd: the order of `protocol/src/state.rs` has no such edge, `close_trade` in `rpc/src/protocol.rs` refuses it as an illegal transition, and `rpc/src/error.rs` classes that as permanent). The record is the one of message F then. Message E of the buyer and its `SignSwapTx` do the same to a seller in `DEPOSIT_TX_CONFIRMED`. What goes with the replaced record:
  - The hold of `MuSigCustomPayoutEligibility`. It reads the record and not the kept acceptance in the queue. So the rejection of the mediation result (both checks, in the trade service and in the handler) and the confirmation of the receipt are no longer held back, unless the trade status which the trade keeps in memory (`MuSigTrade.daemonTradeStatus`, not persisted) reports a custom payout. For the confirmation any reported custom payout counts (`mayHoldSignature`), for the rejection only a payout of the result at the agreed rate which the trader can still sign (`mayHoldUnrecordedSignatureOfTheResult`). After a restart no status holds until the trade reads one. A rejection in that time is stored and sent, and it ends the replay of the signature. The time ends when the acceptance runs again and is completed, dropped or kept in doubt again, or when the trade reads and keeps a status which reports such a payout, as the check after a chain snapshot does (`MuSigTradeService.requestTradeStatusCheck`). The reconciliation of message F (rule 11) reads the trade status too, but it does not keep it, and a resume of a trade with a record reads none (rule 13).
  - The reconciliation of the replaced step. It runs again without the status question of rule 11, unless the new record is a RECONCILE too.
  - Its retry. A RETRY or RECONCILE replaces the timer with the one of the new step, which runs all queued events when it fires. An ALERT cancels the timer (logged as a warning): the replaced step waits for the next run of the queue, which a change of the state, the retry of a step kept later or the next resume (rule 14) starts. A restart loses the acceptance itself, as it is a user event (next residual risk); its record would have kept the hold over the restart.
  - Its number of attempts and its dates. When the replaced step fails again, they start again, and so does the delay of rule 9.

  What removes it: a problem record per step. A retry which survives the alert keeps the retry only. Who decides: the bisq2 developers.
- **A user event that failed is not stored.** The event queue stores only trade messages, so a kept user action, such
  as the buyer's payment confirmation, is lost on a restart. The state did not change, so the UI offers the action
  again. The daemon problem stays recorded until the step completes.
- **musigd replays a completed step only within one daemon run.** After a daemon restart a repeated step can get
  `ILLEGAL_STATE` instead of its stored response. Past the commit point that raises the ALERT. The two calls of message
  C are answered from the restored trade instead (next residual risk). What removes it: replay
  across restarts in musigd (ADR-0004). Who decides: the bisq-musig developers.
- **The replay of message C relies on musigd after a restart of both.** The stored responses of musigd live in memory.
  After a restart of musigd a repeated `GetPartialSignatures` or `SignDepositTx` runs again on the restored trade. While
  the trade is in `Deposit`, also with a published or confirmed DepositTx, it signs nothing new, and a maker gets the
  same signatures and the same PSBT. The tests of bisq-musig pin this for both roles of a maker (`concept/TradeMessages.md`,
  "Setup calls repeated after a restart"). A repeat while musigd reclaims the deposit and in a later state of the
  daemon is not tested. Rule 24a compares the signatures, but it has no PSBT to compare with: one with other bytes would
  leave in message D. A call which musigd refuses keeps the replay with an alert (rule 8), and the maker waits for the
  DepositTx. What removes it: the responses stored with the trade (ADR-0004). Who decides: the bisq-musig developers.
- **The repeated publish of rule 3 relies on musigd after a restart of both.** `PublishDepositTx` signs nothing: musigd
  combines the stored signatures and sends the same tx again. Over Core RPC a repeat after a restart of musigd succeeds,
  with the DepositTx in the mempool and confirmed (`MusigdTradeE2eTest` stages 24 and 25, run at `6c9022d`). Over compact
  block filters, where musigd sends on regtest only, it can fail for a long time (read at `6c9022d`, not run): the
  filter node keeps in memory which txs its peers fetched, and a peer which still knows the tx does not fetch it again.
  So after a restart of the node musigd answers that the publish is in doubt until a peer fetches the tx, and the taker
  reconciles and repeats until then (rule 11). Meanwhile it keeps its data and follows the Warning path, but
  `TAKER_SIGNED_DEPOSIT_TX` has no transition for the confirmation, so it cannot use the confirmed escrow. What removes
  it: a repeated publish of a DepositTx which the chain engine queued or saw answers success, before that backend sends
  on a real network. Who decides: the bisq-musig developers.
- **The hold of a repeated message C during a reclaim has gaps.** A reclaim which starts between the status question of
  rule 24a and `SignDepositTx` is not seen, and musigd does not refuse `SignDepositTx` during a reclaim. A daemon which just started reports no reclaim before its first chain sync, unless an earlier run queued the reclaim: the deadline and a final spend of the inputs follow its view of the chain. So if the deadline passed while the daemon was down, a replay right after the restart of both processes can be answered with no reclaim. The wallet sync which the step waits for is another one. While its chain source does not answer, the daemon reads the last tip which it saw. A trade before
  the marker does not ask: there the daemon has no deposit deadline, unless the store was rolled back to before the
  marker. The inputs of both traders are their own and the escrow needs all of them, so nothing can be stolen; a taker
  gets a short chance to publish the DepositTx against the reclaim. bisq2 does not wait for a first chain snapshot instead: with a chain source which never answers, the maker would have no exit. What removes it: a refusal of `SignDepositTx`
  during a reclaim in musigd which does not rest on a missing view of the chain, or a `depositTimeout` value for it. Who decides: the bisq-musig developers.
- **The taker does not write message D ahead.** The taker's handler of message D writes the marker alone. A crash after
  the marker write and before the completed write of the publish step (rule 3) can lose message D, and with it the
  trade, unless the maker replays its message C and so sends message D again. Nothing is published then. A daemon which
  signed returns its inputs at the deposit timeout (`deposit-confirmation.md` rule 13), one which did not sign yet at the
  end of its setup (`mu-sig-pending-setups.md`). What removes it: message D written ahead, as message C is (rule 24a).
  Who decides: the bisq2 developers.
- **A taker whose store is from before message D while its DepositTx is published is lost.** Three ways lead there:
  - A development build called `PublishDepositTx` without the write of rule 3 (MuSig is not released), and the process
    ended right after the call.
  - A power loss or a crash of the operating system, as the write is not forced to the device (the residual risk after
    the next one).
  - A store from before message D which replaces a newer one: a data directory which the user restored, or a backup,
    which the start also reads by itself when the store file is not readable. A write copies the file which it replaces
    to the backups, so a backup can hold the store of the marker write, also one of this build.

  With the marker in the store, the trade has no PSBTs and no transition for the confirmation, which waits in the event
  queue, and a confirmed DepositTx is not reclaimed. The trade does not fail, but nothing heals it: a restart does
  nothing. While the daemon is live with the confirmed DepositTx, no alert shows it; before the confirmation
  `DEPOSIT_NOT_CONFIRMED` can. It does not follow its daemon on the Warning path, as its state is before the commit point
  (`MuSigDaemonClosure`), so there the alert `DAEMON_STATUS` is raised (rule 13). The taker cannot use the escrow in
  bisq2 unless message D arrives again. Without the marker in the store, the trade counts as not committed: `SETUP_TTL`
  or a peer's report ends it as `FAILED` although its DepositTx is published, and musigd refuses the abort
  (`mu-sig-pending-setups.md`, "A failed trade without the marker which musigd holds as committed keeps its failure").
  What removes it: for a power loss the sync below. An alert for a taker at the marker without message D whose daemon is
  live with a confirmed DepositTx would show it in all three ways; whether to add one is open. Who decides: the bisq2
  developers.
- **A restart does not heal a maker with the marker and without message C.** A development build stored such trades
  (MuSig is not released). A crash right after a write which another trade started can leave one, where nothing was
  signed (rule 24a). A queued message which cannot be written, or which cannot be read after an update, is skipped with a
  log line. A new copy of message C of the taker completes the step. Without one the trade ends when musigd aborts its
  setup, and if the daemon signed, the maker waits for the DepositTx without an exit. What removes it: a message C which
  the maker can ask the taker for. Who decides: the bisq2 developers.
- **A completed write is not forced to the device.** The store is written to a temporary file which replaces the store
  in one rename (`PersistableStoreReaderWriter`), without a sync of the file or of the directory. So the order of rules
  1, 3 and 24a (marker, message C and own answer on disk before `SignDepositTx`, the signed trade of the taker on disk
  before `PublishDepositTx`) holds for a crash of the process. After a power loss or a crash of the operating system the
  store can be one from before the marker while musigd holds the signed trade. Such a maker has no message C and counts
  as not committed, so `SETUP_TTL` or a peer's report can end it although the taker can publish the DepositTx. A taker
  can have a store from before message D, with or without the marker, while its DepositTx is published, which is the
  lost taker above. The two writes of the taker are close together, so one power loss can undo both. What removes it: a
  sync of file and directory for the completed write. Who decides: the bisq2 developers.
- **A failing disk is shown as a wallet which does not complete a step.** A failed write is kept with the reason
  `NOT_SENT`, as a step which waits for the wallet sync is, so after 5 min the trade shows `STEP_DELAYED` (rule 20), which
  asks to check the wallet. While the publish step is kept (rule 3), `DEPOSIT_NOT_CONFIRMED` takes its place from 2 h
  after the marker date on, unless a snapshot showed the DepositTx confirmed (`deposit-confirmation.md` rule 12). What a
  disk which stays full costs depends on whether an earlier run of the publish reached musigd:
  - None did: the DepositTx is not published, and only the taker holds it fully signed. With a chain engine musigd
    reclaims the taker's inputs at the deposit deadline (`deposit-confirmation.md` rule 13): the taker gets them back,
    less the fee, and loses the trade. Without one there is no deadline, and the trade waits for the disk.
  - One did, for example one in doubt or one before a restart of bisq2: the DepositTx can be in a block. Then nothing is
    reclaimed, the funds are in the escrow, and the trade stays in `TAKER_SIGNED_DEPOSIT_TX`, which takes no
    confirmation, no payment message and no own Warning Tx. The confirmation waits in the event queue. So does the
    buyer's payment message, which can come if the earlier run sent the maker its message (a run in doubt sends none).
    When the disk works, the publish runs again and the queue follows. Until then only the Warning path of the daemon
    moves the trade. A DepositTx which is in no block at the deadline ends as in the first case.

  What removes it: an alert of its own for a failed write. Who decides: the bisq2 developers.
- **The alert is a banner of the open trade view only.** The trade list, a notification and the API do not show it
  yet (rule 20). What removes it: WP-15 (UI). Who decides: the developers.
