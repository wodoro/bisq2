# Warning path of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0002 D2 and D5, ADR-0004 D6 and ADR-0005 D1 of
bisq-musig `concept/decisions`, and musigd 8996871 (`protocol/src/state.rs`, `rpc/src/server.rs` `close_trade`,
`rpc/src/chain_driver.rs`).

A trader whose peer does not close the trade can post a Warning Tx (ADR-0001). The peer then answers it with the
Redirect Tx, which sends the funds to the Burningman receivers of the Bisq DAO (rule 1), or with the Penalty Tx, if the poster gave away its key share
before. An unanswered Warning Tx lets the poster take the escrow with the Claim Tx. musigd watches the chain and moves
the trade through these states by itself. This specification defines how bisq2 follows it, and how the user posts
the own Warning Tx through musigd (`PublishWarningTx`, rules 20 to 26). The end to end test runs both: the follow
with a direct call of `PublishWarningTx` (stages 12 and 13), and the own Warning Tx through the step of rule 21
(stage 14).

## States

1. musigd reports the Warning path in `TradeStatus.state` (`MuSigDaemonTradeStatus.WARNING_PATH_STATES`). bisq2 names
   its states relative to the trader, as musigd names the buyer and the seller:

   | musigd state, buyer | musigd state, seller | bisq2 state | final |
   |---|---|---|---|
   | `BuyersWarning` | `SellersWarning` | `OWN_WARNING_TX_POSTED` | no |
   | `SellersWarning` | `BuyersWarning` | `PEERS_WARNING_TX_SEEN` | no |
   | `TradeClosed:BuyersRedirect` | `TradeClosed:SellersRedirect` | `OWN_REDIRECT_CLOSED_TRADE` | yes |
   | `TradeClosed:SellersRedirect` | `TradeClosed:BuyersRedirect` | `PEERS_REDIRECT_CLOSED_TRADE` | yes |
   | `TradeClosed:BuyersClaim` | `TradeClosed:SellersClaim` | `OWN_CLAIM_CLOSED_TRADE` | yes |
   | `TradeClosed:SellersClaim` | `TradeClosed:BuyersClaim` | `PEERS_CLAIM_CLOSED_TRADE` | yes |
   | `TradeClosed:Penalty` | `TradeClosed:Penalty` | `PENALTY_CLOSED_TRADE` | yes |

   An own Redirect closure means that this trader's daemon answered the peer's Warning Tx. musigd reports
   `TradeClosed:Penalty` only for its own Penalty Tx, which took the escrow of the peer's Warning Tx (bisq-musig
   `protocol/src/state.rs` `ClosureType::Penalty`, `rpc/src/protocol.rs`: a Penalty spend closes the trade only when its
   taker is this trader). A trader never posts its own Warning Tx once it released its key share (bisq-musig tests
   `a_trader_that_released_its_key_share_never_reaches_its_own_warning` and
   `a_trader_in_its_own_warning_state_never_reaches_a_state_that_releases_its_key_share`), so a Penalty against the
   trader is not expected; musigd raises an alert for it and does not close the trade. bisq2 has one state for the
   Penalty closure and tells the trader that its own wallet took the funds. This is a reading of musigd 8996871,
   which bisq2 relies on.
2. The two Warning states are open states past the commit point and after the deposit confirmation. They follow
   `CUSTOM_PAYOUT_SIGNED` in the order of the states. The closures follow `CUSTOM_PAYOUT_CLOSED_TRADE` and come before
   `FAILED`. The order lets each move of musigd rise in bisq2: the only move between the Warning states is
   ConflictingWarning (the peer's Warning Tx confirmed instead of the own one), which is from the own to the peer's
   state for both roles. The trade state is stored by name, so the new states do not change a stored trade.
3. A closure of the Warning path completes the trade (`MuSigTrade.isCompleted`): a payout tx of the trade spent the
   deposit, so the completed date is set as for the other closures.

## Following the daemon

4. Every open state past the commit point follows musigd to each higher state of rule 1, in all four protocols
   (`MuSigProtocol.configWarningPath`), as a trade can learn a closure late, for example after a restart. One event
   class per target state (`events/warning_path`), as the state machine selects a transition by the state and the
   event class. Their handler (`MuSigWarningPathEventHandler`) calls no daemon method, as musigd acted on the chain
   already. A lower target is no transition, so a stale status cannot move a trade back.
5. In `OWN_WARNING_TX_POSTED`, `TradeClosed:Custom` moves the trade to `CUSTOM_PAYOUT_CLOSED_TRADE`
   (ConflictingCustomPayout: the signed custom payout confirmed instead of the own Warning Tx).
6. `MuSigDaemonClosure` decides the event from the state, the role and the status only. The trade service fires it
   where it follows the other closures of the daemon (`close-timeouts.md` rules 8 and 10, `step-failures.md` rule 13):
   with every chain snapshot, at the resume (also before a kept payment step runs, `step-failures.md` rule 13), and
   in the close timeout of both roles. It asks the daemon outside of the
   monitor of the trade, checks the trade restrictions, and checks the event again under the monitor after
   `awaitNoStepInFlight`, as for the other closures. The trade restrictions hold the follow back; the next snapshot,
   resume or close timeout asks again. This differs from the new read of a closed trade (rule 11) on purpose: the
   follow of an open trade moves its FSM state and ends kept steps and close timeouts (rule 7), which a halt of
   trading is meant to stop, while the read of a closed trade moves no FSM state and only stores a chain fact.
7. The handler of the Warning path ends what waited for the cooperative close: the close timeout and its delay notice
   (`CLOSE_DELAYED`). A kept step (`step-failures.md` rule 2) cannot complete on the Warning path, so it ends too
   (`MuSigTradeService.cancelKeptStep`), except a kept closing message of the peer in a Warning state, which rule 8
   completes when it runs again.

## Late key share

8. The peer's closing message (message F for the buyer, G for the seller) carries the peer's key share. If it
   arrives in a Warning state, the trade hands the share to musigd (`MuSigKeyShareOnTheWarningPath`) with
   `CloseTrade`, in a daemon step outside of the monitor. musigd stores the share before it tries the cooperative
   close (`rpc/src/server.rs` `close_trade`, ADR-0004 D3), and then refuses the close with `ILLEGAL_STATE`, as no
   cooperative close follows a Warning state. With the share musigd answers a Warning Tx of the peer with the Penalty
   Tx instead of the Redirect Tx (`chain_driver.rs`, `holds_peers_escrow_key`). The handler then asks for the trade
   status: on the Warning path the refusal is the expected result, and the trade stays in its state, does not send its
   own key share and keeps no daemon problem. Any other answer keeps the refusal (ALERT past the commit point), and a
   failed status call is thrown, so the step runs again. Both Warning states take the message, as ConflictingWarning
   moves the own state to the peer's. This rests on a reading of musigd 8996871 which no bisq-musig test pins.

## Alert

9. A trade which follows shows the Warning path in its own state, so it raises no alert for it. The trade service
   raises `DAEMON_STATUS` (`step-failures.md` rule 20) when musigd reports the Warning path and the trade could not
   follow, for example while a trade restriction holds it back. Once the trade follows, the alert stays only for a
   cause of the resume rule (`MuSigStepFailurePolicy.decideOnResume`: a degraded trade or an error state).

## Closure change of a closed trade

10. musigd can replace a cooperative, forced or custom closure with a closure of the Warning path (ADR-0004 D6), for
    example when the seller's Swap Tx did not confirm before the buyer's Warning Tx, which the seller's daemon answered
    with the Redirect Tx. A closed trade takes no event (`Fsm.handle`), and the common state machine stays as it is.
    So the trade keeps the replaced closure beside its state (`MuSigTrade.warningPathClosure`, proto field 12 of
    `MuSigTrade`, an unreleased message) and `MuSigTrade.getClosureState()` returns how the trade ended.
11. At each start the trade service asks musigd for the status of every closed trade which the user has not moved to
    the history yet and whose closure can change (`MuSigDaemonClosure.mayChangeClosure`): `BUYER_CLOSED_TRADE`,
    `SELLER_CLOSED_TRADE`, `BUYER_FORCE_CLOSED_TRADE`, `SELLER_FORCE_CLOSED_TRADE` and `CUSTOM_PAYOUT_CLOSED_TRADE`.
    A closed trade has no chain stream, so while the application runs the same read runs only on request
    (`MuSigTradeService.rereadClosureOfClosedTrade`): when the closed trade screen shows the trade, and before the
    archive confirmation, which waits for the read up to 5 s (`MuSigPendingTTradesUtils.readClosureAndConfirmClose`),
    so that the confirmation and the reduced record of the history take a replacing closure. A slower read does not
    hold the confirmation; the record takes the closure at the archive click. Proposed: during the wait the screen
    disables its archive button, and a second click does nothing. The wait belongs to the trade: a screen which shows
    that trade, also one built again when the user selects the trade again, keeps the button disabled, and the button of
    another trade stays enabled (`MuSigTradeStateModel.tradeIdsOfClosureReads`). The confirmation names the short trade
    ID, and the archive closes the trade which was shown at the click, also when the user selected another trade during
    the wait (`MuSigState4TradeClosedTest#theArchiveButtonIsDisabledWhileTheClosureReadRuns`,
    `MuSigTradeStateControllerArchiveTest#theArchiveClosesTheTradeOfTheClick`). The call runs in a task of the trade,
    outside of the monitor, also while trading is restricted, as it reads a chain fact. Under the monitor the trade
    service stores a Warning path closure of the daemon and writes the store. The archive builds the closed trade and
    retires the trade under the same monitor, and reads the closure once for the record's state and for whether it keeps
    the trade as dispute evidence; a read which ends after the archive stores nothing, and logs at warn level a
    closure which the chain replaced, as that log line and musigd's own record of the trade are then the only trace of
    it (Proposed, needs maintainer ratification). A failed call is logged and leaves the
    closure; the next start or view of the trade asks again, and the archive confirmation shows the stored closure.
    The archive confirmation of a closure which can change says that it can still change and that the history does
    not follow a later change (`muSig.trade.closeTrade.info.mayChange`). Proposed: a closure counts as unable to
    change once the daemon's last trade status of this run reports that no Warning Tx of the trade can confirm any
    more (`TradeStatus.warningObligationsEnded` of a live trade closed without a Warning Tx and without an alert,
    `MuSigTrade.mayClosureStillChange`); the confirmation then has the plain text
    (`MuSigPendingTTradesUtilsTest#theCloseOfATradeWhoseWarningObligationsEndedHasThePlainText`). A daemon without the
    field reports false, so its closures keep the text which says that they can change. The archive is not held back: musigd keeps its own trade
    record and answers a later Warning Tx also after the archive (`closed-trades.md` rule 13e).
12. A stored closure which is no closure of the Warning path, or which belongs to a state whose closure cannot change,
    is not used when the trade loads. `MuSigTrade.setWarningPathClosure` refuses both.
13. The closed trade of the history takes the closure state (`MuSigClosedTrade.of`). A Redirect closure moved the
    funds to the redirection receivers, and a closure by the peer's Claim Tx (`PEERS_CLAIM_CLOSED_TRADE`) gave them
    to the peer, so for both the full trade is kept as the evidence of a later case (`closed-trades.md` rule 13a).

## Timing

14. The height of the confirmed Warning Tx (h_W) comes from the chain status of the trade: the spend of class
    `Warning(Buyer)` or `Warning(Seller)` in `TradeChainStatus.spends`, h_W = tip - confirmations + 1
    (`MuSigDepositTxStatus.findWarningTxHeight`). A count of confirmations above the tip is dropped.
15. musigd does not report its timelocks (`GetInfo` carries the network only). bisq2 pins the values of musigd
    8996871 per network (`MuSigTimelocks`): mainnet, testnet and signet W 1440, R 1, C 1440 and a response margin of
    144 blocks; regtest W 5, R 1, C 5 and a response margin of 2. `MuSigTimelocksTest` computes musigd's
    `TIMELOCK_PROFILE_DIGEST` from the pin and compares it with a copy of musigd's value, and it pins
    `MuSigProtocol.VERSION` next to that copy (INV-0002-06): a new version fails the test until the pair is updated,
    and a new copy of the digest is written next to the version it goes with. The test
    cannot see a change in musigd: new locks there need a new pin, a new copy of the digest and a bump of
    `MuSigProtocol.VERSION`. The response margin is not in the digest and is pinned by value, with no check across
    the two repositories.
16. The poster's Claim Tx is accepted from tip h_W + C - 1 (`MuSigTimelocks.firstClaimTip`). musigd sends the Redirect
    Tx in answer to the peer's Warning Tx by tip h_W + C - 1 - response margin (`MuSigTimelocks.responseDeadline`,
    ADR-0002 D5), and the Penalty Tx at once if it holds the poster's key share. The deadline is a local policy of
    musigd, which holds as long as its node runs and the answer pays what the blocks then ask (bisq-musig
    `timelocks.rs`), so the screens say that musigd aims to send it by then, not that it does.

## Screens

17. A trade in a Warning state shows one step (`MuSigStateWarningPath`) in place of the regular steps, and the phase
    box hides the four regular phases (`MuSigTradePhaseBox.showsPhases`): keeping the last phase would show the buyer
    the payment phase. The phase box also stops and hides the clock of the trade period
    (`MuSigTradePhaseBox.showsTradePeriod`, `isTradePeriodRunning`): the deadlines of the Warning path are blocks,
    and the period would run out while they still hold. The step says what happened, what the daemon does next without a user action, and from rule 16
    the block of the next step with the blocks left and an approximate time: for the own Warning Tx the first block of
    the Claim Tx, for the peer's the response deadline and the first tip at which the peer's Claim Tx is accepted
    (`MuSigTimelocks.firstClaimTip`; the Claim Tx can be in the block after it).
    Proposed: from that tip on, the step says that the peer can publish its Claim Tx now and that the peer
    gets the funds if its Claim Tx confirms before the answer (`MuSigStateWarningPathTest#thePeersClaimWindowIsShownAsOpen`). Without the height
    of the Warning Tx or the network of the daemon the step names no block. The step asks for nothing, as bisq2 neither
    answers nor claims itself. musigd commits its own Warning state before the own Warning Tx leaves, so the own step
    says that the Warning Tx is confirmed only while the chain snapshot holds its height
    (`MuSigDepositTxStatus.findWarningTxHeight`), and otherwise that it is not confirmed yet and that the wait for the
    Claim Tx starts at its first confirmation; the headline follows the snapshot. Once the tip reaches the response
    deadline of the peer's Warning Tx, the step does not know whether the answer left (a Redirect or Penalty Tx is not
    in the status before it confirms), so it names the deadline and the first tip at which the peer's Claim Tx is
    accepted, asks to check that Bisq is running and connected, and points to mediation if the step stays. Mediation
    cannot stop a Claim Tx on chain. The pointer stays because a step which stays means that the node does not see its
    answer confirm, which the user may not resolve alone, and a Claim of the peer is then a case for support (Proposed,
    needs maintainer ratification).
18. A trade which closed on the Warning path, also by a replaced closure (rule 10), shows its outcome above the trade
    summary, from `MuSigTrade.getClosureState()`, and no congratulation, as the trade did not complete as agreed. The
    summary names the agreed amounts, not what the user bought, sold, paid or received. The
    trade history names the outcome in its outcome column in a word or two (redirected, claimed by the user or by the
    peer, penalty, which musigd reports only for the trader's own Penalty Tx); the closed trade screen and the tooltip
    of the history cell give the full sentence. The sentence says where the funds went and
    what to do next: a Claim or Penalty closure of the trader pays its wallet and asks to check the balance and the
    tx; the peer's Claim and a Redirect closure point to Bisq support with the exported trade data, as no arbitration
    path returns these funds in this build (ADR-0006 open points 5 and 6). Proposed: above the sentence the closed
    trade screen shows a headline which names where the funds went
    (`muSig.trade.state.phase4.warningPath.headline.<closure>`,
    `MuSigState4TradeClosedTest#aWarningPathClosureHasAHeadlineWhichNamesTheOutcome`).
19. The `DAEMON_STATUS` alert of the Warning path (`step-failures.md` rule 20) has its own text only while the trade
    has not followed the daemon (rule 9): the trade follows once it can, and the user must not send or confirm a
    payment meanwhile. A trade which followed raises the alert only for a degraded daemon, with the general text.

## Own Warning Tx

20. The user can post the own Warning Tx when the peer stops answering. It is offered only where musigd moves to the
    trader's own Warning state (bisq-musig `protocol/src/state.rs`, `MuSigOwnWarningTxEligibility`): the buyer in
    `DEPOSIT_TX_CONFIRMED`, `BUYER_INITIATED_PAYMENT` and `CUSTOM_PAYOUT_SIGNED`, the seller in `DEPOSIT_TX_CONFIRMED`,
    `SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE` and `CUSTOM_PAYOUT_SIGNED`. The account data of the peer is no condition: a maker which moved to `DEPOSIT_TX_CONFIRMED` on its own confirmation before the taker's `SendAccountPayloadAndDepositTxMessage` (`deposit-confirmation.md` rule 8) is offered it there as well, as the taker without the maker's data is; it is the maker's own exit when the taker withholds that message. A seller who confirmed the receipt
    released its key share with message F and never posts it: the buyer would hold the full key of the escrow and take
    it with the Penalty Tx (ADR-0002 D4). It is offered from the first tip at which musigd takes the Warning Tx,
    h_D + W - 1 (`MuSigTimelocks.firstWarningTip`, from the chain snapshot of the DepositTx), and the screen shows that
    block before (ADR-0006: escalation from the warning lock on). No second timer applies: the mainnet W of 1440
    blocks (about 10 days) is longer than every trade period (at most 8 days, `TradeDuration`), so the lock always ends
    after the trade period. It is not offered while the deposit snapshot is missing or conflicted, the network of
    musigd is unknown, or musigd reports the trade on the Warning path, degraded or in an error state (musigd refuses
    the step there).
21. `MuSigTradeService.publishOwnWarningTx` is refused while trading is halted or a newer version is required
    ([Trade restrictions](../trade-restrictions.md) rule 1b): it throws `TradeRestrictedException`, the user sees the
    reason and starts the Warning Tx again after the end of the restriction. Nothing holds the request back until then.
    A restriction which begins after the trade service accepted the request is read again by the protocol under its
    lock, right before the step (`MuSigProtocol.isHeldBackByTradeRestriction`): the step then calls no daemon, and the
    trade shows the request as refused (`MuSigOwnWarningTxOutcome.refused`). Messages of the peer which a restriction
    holds follow rule 1a of the trade restrictions. The submission again of a Warning Tx which musigd already decided is
    not refused (rule 23; both cases in `PublishOwnWarningTxStepTest`). Otherwise, in a task of the trade and under the monitor, it
    applies the pending dispute and settlement messages, checks rule 20 again and fires `PublishOwnWarningTxEvent`. The
    handler (`PublishOwnWarningTxEventHandler`) is a daemon step (`step-failures.md` rules 22 to 25): its check runs
    under the monitor, `PublishWarningTx` without it. A successful answer must carry the own Warning Tx of the setup
    (txid of `ContractualTxIds`); the trade then moves to `OWN_WARNING_TX_POSTED`, and the handler ends the close
    timeout and its delay notice as rule 7 does. An answer with another tx, or one whose tx the client cannot read, is
    a daemon fault after musigd committed its own Warning state: it is handled as an answer which may have applied
    (rule 22), not as a local failure which would keep the step with an alert.
22. The step is the user's decision, so it never runs again by itself. Every refusal of musigd (for example
    `TX_NOT_YET_VALID`, `INPUTS_SPENT`, `INSUFFICIENT_FUNDS`, `FEES_TOO_HIGH`, `CHAIN_BACKEND_UNAVAILABLE`,
    `TRADE_DEGRADED`) is a refusal of the step: the trade keeps its state, keeps no step and raises no alert, and the
    screen shows the reason (`MuSigOwnWarningTxOutcome`, not persisted). An answer which may have applied
    (`BROADCAST_FAILED`, a lost answer such as a deadline without an `ErrorDetail`, or the answer with another tx of
    rule 21) is not retried either: musigd may then have committed its own Warning state and
    keeps the tx queued, so the trade service reads the daemon status and the trade follows it by rule 4. The screen
    says that the Warning Tx may have been sent.
23. A trade in `OWN_WARNING_TX_POSTED` whose Warning Tx is in no block submits it again at each resume and retry
    (`MuSigProtocol.continueTrade`), also while trading is restricted, as it is chain work for a decision already made.
    musigd answers from its queued entry and submits it again; this covers a daemon which stopped between the commit
    of its own Warning state and its queue. Following the daemon into the state (rule 4) calls no daemon.
24. The event has a transition from every open state past the commit point: to `OWN_WARNING_TX_POSTED` from the states
    of rule 20, a stay in `OWN_WARNING_TX_POSTED` (rule 23), and a stay whose check refuses it in every other state, so
    that it never waits in the event queue. When the trade follows the daemon into `OWN_WARNING_TX_POSTED` while the
    step is in flight, the step's result is discarded and the event runs again as the resubmission of rule 23. The
    trade service never fires the event before the commit point.
25. The confirmation popup says what follows before the user decides: the trade leaves its normal close; the escrow
    moves to the Warning Tx output, and the peer can answer with the Redirect Tx, which sends the escrow to the
    redirection receivers of the Bisq DAO and leaves the case for Bisq support (no arbitration path returns these
    funds in this build, rule 18); if the peer does not answer within C blocks, musigd claims the escrow for the
    trader's wallet with the Claim Tx. It names the costs: the mining fees of the Warning Tx and of the Claim Tx, paid
    from the escrow, and a fee bump of the Warning Tx from the trader's wallet when musigd needs one, and it asks to
    request mediation first.
    The worst case, a Redirect without a return path in this build, comes first, before the list. The time of the
    Claim lock is an estimate (block times vary). In mediation, or after the trader signed the payout of the
    mediator (`CUSTOM_PAYOUT_SIGNED`), the popup adds that the Warning Tx spends the same escrow as that payout, so
    the payout cannot complete once the Warning Tx is confirmed (`MuSigTradeStateController.hasMediationPayout`). The
    action button names the step ("Publish Warning transaction").
26. The open trade screen shows the own Warning Tx in its own box in the states of rule 20 (`MuSigTradeStateController
    .ownWarningTxBox`), not as an alert. The box gives the first block while the warning lock runs, a short text once
    it ended, and in this run the outcome of a request (publishing, refused with the reason of musigd, or maybe
    posted). Its button opens the popup of rule 25 and is enabled only when rule 20 holds and no request is running;
    after a request which may have applied it is enabled again, as a repeat is answered from musigd's queued entry.
    A refusal keeps the chain tip of the trade's snapshot (`MuSigOwnWarningTxOutcome.refusedAtTip`). Once a later
    block arrived, the box no longer shows a refusal which only a block could lift (musigd's `TX_NOT_YET_VALID`, or the
    refusal of the trade's own check of rule 20), and shows the text of rule 20 again. The other refusals need an
    action of the trader (for example add funds) or tell that the path is closed, so they stay until the next request.
    Status of the following: Proposed (needs maintainer ratification). The steps which wait for the peer point to this
    box only after the mediation: a trader without the peer's account data (also a maker which moved on by its own
    confirmation before the taker's message, `deposit-confirmation.md` rule 8, which stores the data when the
    taker's message arrives later, rule 8b) reads that the data usually arrives within minutes, then to request
    mediation after a few hours, then that the button of this box is the way out if mediation does not help. The
    seller's wait for the payment and the buyer's wait after its payment name the cause which the user's app cannot
    see: an alert which requires a newer version than the peer runs. A ban of the user's own profile is no such
    cause, as the app reads it and shows its own line (`trade-restrictions.md` rule 1c, own ban), which advises against
    the own Warning Tx while the peer may still be online. They say that a halt of trading would show on the user's own screen as well, and ask to ask
    the peer in the trade chat and to request mediation before the own Warning Tx. The line is hidden while the line
    above the steps names a held message of the peer or the own ban (`trade-restrictions.md` rule 1c). The popup of rule 25
    already asks for mediation first.

## Residual risks

- **The timelocks are a pin, not a report.** A musigd with other locks than the pin shows wrong blocks on the trade
  screen; the protocol version and the digest test make such a change visible at build time only. What removes it:
  the locks in `GetInfo`. Who decides: the bisq-musig developers.
- **The status is transient.** The daemon status and the alert are not persisted. Between a start and the first status
  read the payment buttons of `step-failures.md` rule 13b are not disabled by the Warning path, and the trade service
  refuses the payment steps only for a trade in a Warning state; musigd's state check still refuses them. What
  removes it: a persisted status. Who decides: the bisq2 developers.
- **A Warning Tx in the mempool is not reported.** musigd moves to the peer's Warning state when the peer's Warning Tx
  confirms, and `TradeChainStatus.spends` lists confirmed spends only. For at least one block a seller can confirm
  the receipt and release its key share while the buyer's Warning Tx waits in the mempool; if the Warning Tx wins,
  musigd answers it with the Redirect Tx, so the funds go to the redirection receivers, not to the buyer. No theft,
  but the funds wait for the reimbursement path. What removes it: a status field for a seen, unconfirmed Warning Tx
  in musigd. Who decides: the bisq-musig developers.
- **A custom payout which lost to the seller's Swap Tx is not re-read.** musigd moves a buyer in `TradeClosed:Custom`
  whose payout lost to the seller's Swap Tx to `TradeClosed:Forced` (`ConflictingSwap`). The new read of a closed
  trade (rule 11) takes only closures of the Warning path, so the trade still shows the custom payout. The buyer's
  funds are safe (musigd takes the seller's key share from the Swap Tx and imports the payout key); the screen and
  the history name the wrong payout. This needs a seller which broadcast its Swap Tx after it signed the payout. What
  removes it: a closure change from Custom to Forced in `MuSigDaemonClosure.findChangedClosure` with its own text.
  Who decides: the bisq2 developers.
- **The follow of the daemon is tested against musigd with the protocol only.** The end to end test
  (`MusigdTradeE2eTest`, stages 12 and 13) reads the real daemon status and calls `MuSigDaemonClosure.findClosureEvent`
  and the protocol itself; it does not run the snapshot, resume and close timeout paths of `MuSigTradeService`,
  which `MuSigTradeServiceTest` covers with a fake musigd stub only. What removes it: an end to end run of the trade
  service. Who decides: the bisq2 developers.
- **A closed trade in the history does not follow.** A trade which the user moved to the history has no protocol, so a
  later change of its closure is not seen, and a Redirect closure which replaces a closure after the archive finds the
  trade reduced (`closed-trades.md` rule 13a keeps the full trade only for a closure known at the archive). The archive
  confirmation says so. What removes it: a status read for the trades of the history, a finality signal of musigd so
  that the full trade is kept or the archive waits until the closure is final. Who decides: the bisq2 and bisq-musig
  developers.
