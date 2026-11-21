# Warning path of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0002 D2 and D5, ADR-0004 D6 and ADR-0005 D1 of
bisq-musig `concept/decisions`, and musigd 8996871 (`protocol/src/state.rs`, `rpc/src/server.rs` `close_trade`,
`rpc/src/chain_driver.rs`).

A trader whose peer does not close the trade can post a Warning Tx (ADR-0001). The peer then answers it with the
Redirect Tx, which sends the funds to the Burningman receivers of the Bisq DAO (rule 1), or with the Penalty Tx, if the poster gave away its key share
before. An unanswered Warning Tx lets the poster take the escrow with the Claim Tx. musigd watches the chain and moves
the trade through these states by itself. This specification defines how bisq2 follows it. bisq2 does not post a
Warning Tx (`PublishWarningTx` has no caller). So `OWN_WARNING_TX_POSTED`, `OWN_CLAIM_CLOSED_TRADE` and
`PEERS_REDIRECT_CLOSED_TRADE` are reached only when the trader's own musigd posted the Warning Tx for another
client of it; bisq2 follows them so that such a trade shows its real state. The end to end test posts the Warning
Tx with a direct call of `PublishWarningTx`.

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
   with every chain snapshot, at the resume, and in the close timeout of both roles. It asks the daemon outside of the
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
    hold the confirmation; the record takes the closure at the archive click. The call runs in a task of the trade,
    outside of the monitor, also while trading is restricted, as it reads a chain fact. Under the monitor the trade
    service stores a Warning path closure of the daemon and writes the store. A failed call is logged and leaves the
    closure; the next start or view of the trade asks again, and the archive confirmation shows the stored closure.
    musigd reports no depth at which a closure is final (`TradeStatus` has no such field), so the archive
    confirmation of a closure which can change says that it can still change and that the history does not follow a
    later change (`muSig.trade.closeTrade.info.mayChange`). The archive is not held back: musigd keeps its own trade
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
    the Claim Tx, for the peer's the response deadline and the first block of the peer's Claim Tx. Without the height
    of the Warning Tx or the network of the daemon the step names no block. The step asks for nothing, as bisq2 neither
    answers nor claims itself. musigd commits its own Warning state before the own Warning Tx leaves, so the own step
    says that the Warning Tx is confirmed only while the chain snapshot holds its height
    (`MuSigDepositTxStatus.findWarningTxHeight`), and otherwise that it is not confirmed yet and that the wait for the
    Claim Tx starts at its first confirmation; the headline follows the snapshot. Once the tip reaches the response
    deadline of the peer's Warning Tx, the step does not know whether the answer left (a Redirect or Penalty Tx is not
    in the status before it confirms), so it names the deadline and the first block of the peer's Claim Tx, asks to
    check that Bisq is running and connected, and points to mediation if the step stays.
18. A trade which closed on the Warning path, also by a replaced closure (rule 10), shows its outcome above the trade
    summary, from `MuSigTrade.getClosureState()`, and no congratulation, as the trade did not complete as agreed. The
    summary names the agreed amounts, not what the user bought, sold, paid or received. The
    trade history names the outcome in its outcome column in a word or two (redirected, claimed by the user or by the
    peer, penalty, which musigd reports only for the trader's own Penalty Tx); the closed trade screen and the tooltip
    of the history cell give the full sentence. The sentence says where the funds went and
    what to do next: a Claim or Penalty closure of the trader pays its wallet and asks to check the balance and the
    tx; the peer's Claim and a Redirect closure point to Bisq support with the exported trade data, as no arbitration
    path exists in this build (ADR-0006 open points 5 and 6).
19. The `DAEMON_STATUS` alert of the Warning path (`step-failures.md` rule 20) has its own text only while the trade
    has not followed the daemon (rule 9): the trade follows once it can, and the user must not send or confirm a
    payment meanwhile. A trade which followed raises the alert only for a degraded daemon, with the general text.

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
