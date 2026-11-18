# Failed steps of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0009 D3 (FSM rules R1 to R3), D4 (bisq2 durability)
and INV-0009-13, -31 and -32 of bisq-musig `concept/decisions`.

A step is the handler of one trade event or message. Most steps call musigd. This specification defines what a failed
step does to the trade. The rules for a peer's error report are in `peer-error-reports.md`, the decoding of daemon
errors in `musigd-client.md` (rules 18 to 20).

## Commit point

1. Before the first `SignDepositTx` call of a trade, the maker in the handler of message C and the taker in the handler
   of message D write the write-ahead marker: the date in `MuSigTrade.depositSigningStartedDate` (field 5). They wait
   until the trade store is on disk (a completed write, not the rate-limited `persist()`), and only then call the
   daemon. The wait is at most 10 s. If the write fails or times out, the daemon is not called (INV-0009-31). A
   marker which this attempt set is taken back in memory after a failed write, so the trade stays before the commit
   point and `SETUP_TTL` (rule 5) can still end it. After a timeout or an interrupt of the wait the queued write may
   still reach the disk, so the marker stays in memory: memory and disk then agree that the trade may be committed,
   and the retry writes it again. A marker of an earlier attempt, whose write completed, stays.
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

## Decision

4. `MuSigStepFailurePolicy.decide` maps a failure to one of FAIL, RETRY, RECONCILE, ALERT or DROP:

   | Failure | Before the commit point | Marker written | Past the commit point |
   |---|---|---|---|
   | the step failed its checks (rule 6) | FAIL | DROP | DROP |
   | `NOT_APPLIED_PERMANENT` | FAIL | RECONCILE | ALERT |
   | `NOT_APPLIED_RETRYABLE` | RETRY | RETRY | RETRY |
   | `MAYBE_APPLIED` | RECONCILE | RECONCILE | RECONCILE |
   | reason `SETUP_ABORTED` | FAIL | FAIL | by its outcome |
   | failed completed write before the call | RETRY | RETRY | RETRY |
   | any other local failure | FAIL | ALERT | ALERT |

5. Before the commit point, a step that would be retried or reconciled fails instead once the trade is older than
   `SETUP_TTL` (24 h after the take offer date, ADR-0002 D2).
6. A step fails its checks when the verification of a peer message (`verify` and the trade ID and sender checks) or
   the preconditions of a local event (`verifyIntegrity`) throw. The handler has then changed nothing and called no
   daemon; the MuSig handler bases mark it with `MuSigStepRefusedException`. Before the commit point such a step fails
   the trade as before. From the marker on the peer may hold a DepositTx it can publish, so a malformed or replayed
   message must not end the trade (ADR-0009 R2, Open point 13): the trade drops the message or event (DROP), keeps its
   state, records no daemon problem and reports nothing to the peer. The peer can still send a valid message. Any
   other local failure, for example an unreadable daemon response after `SignDepositTx`, may follow a daemon call
   whose effect is unknown: from the marker on it raises the ALERT, with the reason `UNKNOWN` and the outcome
   `MAYBE_APPLIED` in the daemon problem.
7. FAIL moves the trade to `FAILED` and reports the error to the peer (`peer-error-reports.md` rules 7 and 8).
8. RETRY, RECONCILE and ALERT keep the state, put the event back into the event queue and fire no error event, so the
   peer gets no report (`Fsm.decideFailedEvent` returns KEEP). DROP keeps the state too, but discards the event. The trade records the daemon problem
   (`MuSigTrade.daemonProblem`, field 6): the step, the reason, the outcome, the decision, the number of attempts of
   the step, the first and the last date, and a txid that the daemon names. The record holds no daemon description.
   It is removed when the step completes.

## Retry and reconciliation

9. The trade service runs a kept step again outside of `Fsm.handle`, in a task of the trade executor. The delay is
   1 s for the first attempt and doubles up to 60 s. An ALERT schedules no retry: the step runs again only when the
   trade service resumes the open trades (rule 14).
10. While trading is halted or the version is below the minimum, the retry waits 60 s and checks again.
11. RECONCILE asks the daemon for the trade status (`GetTradeStatus`, with the call deadline) before the step runs
    again. `MuSigStepFailurePolicy.decideAfterStatus` decides:
    - The daemon does not know the trade (`TRADE_NOT_FOUND`) or cannot load it (`unloadable`): FAIL before the commit
      point, ALERT from the marker on (lost keys, ADR-0009 R2).
    - `aborted`: FAIL before the commit point and with the marker, as the daemon never committed `SignDepositTx`;
      ALERT past the commit point.
    - `setup` with a permanently refused step and the marker: FAIL, as the daemon never committed `SignDepositTx`.
    - Any other status, also one unknown to bisq2 or of a daemon without `GetTradeStatus`: a refused step past the
      marker raises the ALERT, any other step runs again.
    - If `GetTradeStatus` fails, the reconciliation waits for the next retry.
12. A step runs again with a request built from stored trade data and the stored event only. musigd answers a repeated
    request of a completed step from its stored response (ADR-0009 D4).
13. After a start, the trade service continues every open trade once: it reconciles or retries a kept step and fires
    the automatic step of the stored state. A trade without a kept step first asks the daemon for its trade status
    (`GetTradeStatus`, outside of the monitor of the trade), and `MuSigStepFailurePolicy.decideOnResume` decides:
    - Before the commit point: `aborted` fails the trade (the daemon ended the setup); any other answer, also
      `TRADE_NOT_FOUND`, lets it go on, and the next step decides by rule 4.
    - From the marker on: as rule 11 for a step that was not refused. A trade which the daemon does not know, cannot
      load or reports as `aborted` past the commit point, and a trade reported as `degraded` or with an error state
      such as `Reorged` or `StaleStore`, raises the alert. The alert is not persisted: it is the transient
      `MuSigTrade.daemonStatusAlertObservable()` and a log line, and the next resume sets it again or clears it. The
      trade keeps its state and goes on, as a degraded trade is not watched and cannot answer a Warning of the peer
      without the user (RP-03, RP-07).
    - If `GetTradeStatus` fails, the trade goes on without it.

## Daemon not ready (BI-24)

14. musigd is ready for trades when its `GetInfo` report exists and its readiness says that it has a trade wallet and
    allows trades (`MuSigDaemonInfo.readyForTrades`). The trade service resumes the open trades
    (`MuSigTradeService.resumeTrades`): at its start if musigd is ready, on each change from not ready to ready, when
    a ready daemon reports a new instance ID (`GetInfo` `instanceId`, so a daemon restart which kept it ready), when
    the wallet opens, and when a trade restriction (an emergency halt or a minimum version) is lifted. Resuming opens
    the chain status stream of each committed trade (`deposit-confirmation.md` rule 4), also while trading is
    restricted, and then runs rule 13 unless trading is restricted. A resume can follow another one
    closely, for example at start and when the wallet opens; a repeated step gets the stored response of musigd
    (rule 12).
15. While musigd is not ready, the trade service calls no trade RPC on its own: it does not resume, a kept step does
    not run, and no chain status stream is opened. The kept problem stays recorded. A step that the user or a peer
    message starts still runs, and a daemon error keeps it by rule 8.
16. A step which needs the open wallet fails with `WALLET_NOT_OPEN`, a retryable error. It is kept by rule 8 and runs
    again when the wallet opens. The trade service does not ask for the wallet state itself; the application passes
    the open wallet to it. While the open wallet syncs (`wallet-state.md` rule 8), the open trade view says that the
    steps which need the wallet wait for the sync, unless it shows an alert of rule 20.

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
    - `DAEMON_STATUS`: the daemon's trade status at the last resume raised the alert (rule 13).
    - `DEPOSIT_REORGED`: the trade moved on after the confirmation, and the daemon's chain watch shows the DepositTx
      without a confirmation (`deposit-confirmation.md` rule 9). The buyer cannot confirm the payment meanwhile:
      `MuSigTradeService.paymentInitiated` throws `MuSigDepositTxNotConfirmedException` with its reason, and the view
      shows a warning. The same happens without a snapshot of this run and with a conflicted input.
    - `CHAIN_ALERT`: the chain watch reports an alert or a conflicted deposit (`deposit-confirmation.md` rule 5).
    - `DEPOSIT_NOT_CONFIRMED`: the DepositTx of a trade with the marker has no confirmation 2 h after the marker date
      (`deposit-confirmation.md` rule 12).
    - `CLOSE_DELAYED`: the buyer's close timeout passed and the daemon has not closed the trade from the seller's
      SwapTx (`MuSigTrade.closeTradeDelayedObservable()`); the trade service logs it as a warning at every check.
    - `STEP_DELAYED`: a kept step which is retried or reconciled has failed for 5 min or more (the first and the last
      date of the daemon problem), so a short outage of the daemon stays quiet.
    A final trade shows no alert. The view recomputes it when the daemon problem, the daemon status alert, the
    deposit status, the overdue deposit confirmation, the close delay or the trade state changes.

## Residual risks

- **The requests are rebuilt, not stored.** ADR-0009 D4 asks bisq2 to store the bytes of each mutating request
  (`MuSigTrade` field 7) and to send them again. bisq2 rebuilds the request from the stored trade data and the stored
  message instead. This sends the same bytes only while every input is stored or constant; the fee rates are constant
  today (`MuSigFeeRateProvider`). What removes it: the stored requests of ADR-0009 D4, needed before the fee rates
  follow an estimate (BT-21). Who decides: the bisq2 developers.
- **Blocking calls under the monitor of the trade (deviation from BI-22).** The BI-22 acceptance asks for no
  blocking calls under the FSM lock. The deadlines are in force (60 s per daemon call, 10 s for the marker write),
  but `MuSigProtocol.handle` still holds the monitor of the trade across the daemon calls of the handlers and the
  marker write, and all trades share one bounded executor with the timers and the chain events. A hung daemon can
  thus delay the steps, the close timeouts and the chain events of other trades by up to the deadlines, and a full
  queue refuses new take offer requests (rule 19). A peer gains little: a message that fails its checks returns
  before any call. Writing the marker before `Fsm.handle` is not the fix: it would mark a trade committed before
  the peer's message passed its checks. What removes it: handlers split into verify, the call outside the monitor
  and the commit, or a separate executor for daemon calls (`TODO(BI-22)` in the code). Who decides: the bisq2
  developers, before release.
- **A user event is retried without a bound.** A kept user action, such as the seller's payment receipt
  confirmation, runs again on the retry timer until it completes; the user cannot cancel it. What removes it: a
  bound on the retry of a user event, after which the user confirms again. Who decides: the bisq2 developers.
- **A trade has one daemon problem slot.** An ALERT of one step replaces the record of another kept step and stops
  its retry timer; the other step runs again at the next resume (rule 14), and the replacement is logged as a
  warning. What removes it: a problem record per step, or a retry that survives the alert. Who decides: the bisq2
  developers.
- **A user event that failed is not stored.** The event queue stores only trade messages, so a kept user action, such
  as the buyer's payment confirmation, is lost on a restart. The state did not change, so the UI offers the action
  again. The daemon problem stays recorded until the step completes.
- **musigd replays a completed step only within one daemon run.** After a daemon restart a repeated step can get
  `ILLEGAL_STATE` instead of its stored response. Past the commit point that raises the ALERT. What removes it: replay
  across restarts in musigd (ADR-0004). Who decides: the bisq-musig developers.
- **The alert is a banner of the open trade view only.** The trade list, a notification and the API do not show it
  yet (rule 20). What removes it: WP-15 (UI). Who decides: the developers.
