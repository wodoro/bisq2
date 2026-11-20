# Close timeouts of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0005 D1 (chain watch of musigd) and ADR-0009 D3 of
bisq-musig `concept/decisions`.

After the payment, each trader waits for the cooperative closure. If the peer does not take part, a trader closes the
trade alone after the close timeout. This specification defines that timeout. It does not cover disputes.

## Start

1. The buyer starts the timeout when it sends the payment start (message E), in the commit of
   `PaymentInitiatedEvent`. The seller starts it when it confirms the payment receipt (message F), in the commit of
   `PaymentReceiptConfirmedEvent`. A failed step starts no timeout.
2. The start date is stored with the trade (`MuSigTrade.closeTradeTimeoutStartDate`, field 9). It is set once: a
   repeated step does not move the deadline.
3. The timeout fires 24 h (`CLOSE_TRADE_TIMEOUT`) after the start date. After a restart a trade which still waits
   for the closure (buyer in `BUYER_INITIATED_PAYMENT`, seller in `SELLER_CONFIRMED_PAYMENT_RECEIPT`) gets its timeout
   again for the time that is left, or at once if the deadline passed.
4. The event of the timeout must match the role: `BuyersCloseTradeTimeoutEvent` for the buyer,
   `SellersCloseTradeTimeoutEvent` for the seller.

## End

5. The timeout of a trade stops when the trade reaches a final state and when the trade is removed. A stopped timeout
   can start again.
6. When it fires, the trade service checks that the trade still waits for the closure; otherwise nothing happens.

## Seller

7. musigd sends the seller's SwapTx itself and closes the trade Forced from `TradeStatus.swapDueTip` on: F released,
   no G received and the DepositTx in a block, `g_wait` blocks after F (144 on mainnet, 1 on regtest), at the cutoff
   of the timelocks at the latest (ADR-0002 D4). The seller's timeout therefore asks musigd first (`GetTradeStatus`):
   - While `swapDueTip` is above 0 and above the tip of the last snapshot of this run, and that snapshot is younger
     than 2 h (`SWAP_DUE_SNAPSHOT_STALE_AFTER`, about 12 block intervals), the daemon sends the SwapTx itself; the
     trade service logs it and checks again after 1 h (`CLOSE_TRADE_RECHECK`). An older snapshot means a stalled
     stream or chain view, on which the wait would have no end.
   - On the Warning path (`step-failures.md` rule 13) the trade service sets `DAEMON_STATUS` and checks again
     after 1 h.
   - In every other case, a failed or missing status, `swapDueTip` 0 (no obligation, a daemon without a chain engine
     or one not synced yet), no snapshot of this run, a stale snapshot or a due tip which the last snapshot reached, the
     seller closes alone with its SwapTx: the trade service fires `SellersCloseTradeTimeoutEvent` through the trade executor. Its
     `CloseTrade` without a key share queues the stored SwapTx, and is also accepted after the daemon's own forced
     close, which it answers with the stored SwapTx.
   - The seller's wait (`MuSigState3bSellerWaitForBuyerToCloseTrade`) shows the block of `swapDueTip` and the blocks
     left to the tip of the last snapshot with an approximate time at 10 min per block, or that the SwapTx is due,
     until the daemon closes the trade. The line sits in the text column below the info, which already says that a
     late key ends in the SwapTx, so the line gives only when. With
     `swapDueTip` 0 it shows nothing, as the seller's own timeout then closes the trade.

## Buyer

8. The buyer cannot close alone. musigd watches the chain and closes the buyer's trade when the seller publishes the
   SwapTx (ADR-0005 D1, `close_on_swap`). So the trade service asks musigd for the trade status (`GetTradeStatus`):
   - musigd reports the forced closure: the trade service fires `BuyersCloseTradeTimeoutEvent`, which moves the trade
     to the forced closure. The handler calls no daemon method, as the daemon closed the trade already.
   - musigd has not closed the trade yet: the trade service logs a warning, sets the trade alert `CLOSE_DELAYED`
     (`step-failures.md` rule 20) and checks again after 1 h (`CLOSE_TRADE_RECHECK`).
   - musigd closed the trade in another way, for example cooperatively after a lost message F: the trade service
     logs a warning, the trade keeps its state and the check runs again after 1 h. Moving the trade to that closure
     is dispute work (WP-14).
   - musigd reports a state on the Warning path (a Warning state, or `TradeClosed:Penalty`, a Redirect or a Claim
     closure; `step-failures.md` rule 13): the trade service sets the alert `DAEMON_STATUS` instead of
     `CLOSE_DELAYED`, as the seller's payment confirmation is no longer what the trade waits for. The trade keeps
     its state and the check runs again after 1 h.
9. While trading is halted, the version is below the minimum, musigd cannot answer or the check fails in any other
   way, the check runs again after `CLOSE_TRADE_RECHECK`, so it never stops before the next start. A blocking call is never made under the lock of the trade's state machine: the check runs in
   a task of the trade executor, before `Fsm.handle`.

## Closure by the daemon

10. Every chain snapshot of an open trade asks for the trade status too, as the stream carries no closure
    (`deposit-confirmation.md` rule 13 for the check). If the trade waits for the closure (rule 3) and musigd reports
    `TradeClosed:Forced`, the trade service fires the close timeout event of the role before the timeout: the buyer's
    handler calls nothing, the seller's keyless `CloseTrade` gets the stored SwapTx. The trade restrictions hold it
    back as they hold back rule 9; the next snapshot asks again. The close timeout stays the fallback for a daemon
    without a chain engine, which sends no snapshot. A trade in `CUSTOM_PAYOUT_SIGNED` follows the daemon too
    (ADR-0006 D5, D7, `MuSigDaemonClosure`): `TradeClosed:Custom` moves it to `CUSTOM_PAYOUT_CLOSED_TRADE` (the peer
    finalized the payout, which confirmed), and the buyer's `TradeClosed:Forced` moves it to
    `BUYER_FORCE_CLOSED_TRADE` (DR-06: the buyer signed the custom payout after message E, the seller confirmed the
    receipt instead, and the seller's SwapTx confirmed). The seller of that sequence waits in
    `SELLER_CONFIRMED_PAYMENT_RECEIPT` and ends by this rule. The resume of a trade (`step-failures.md` rule 13)
    follows the same closures, as the daemon can close a trade while bisq2 does not run.
11. A message G which comes after the daemon's own forced close is refused by `CloseTrade` with `ILLEGAL_STATE`:
    musigd stores the buyer's key share first, and the forced and the cooperative closure do not follow each other.
    The keyless `CloseTrade` of rule 7 then takes the stored share and gets `ILLEGAL_STATE` too. Both handlers ask
    for the trade status after an `ILLEGAL_STATE` (`MuSigDaemonForcedClose`): if musigd reports `TradeClosed:Forced`,
    the G handler drops the message (DROP of `step-failures.md` rule 6a: no alert, no report) and requests the status
    check of rule 10, and the timeout handler completes the forced closure without a close response. Any other
    daemon state keeps the refusal (ALERT past the commit point). A failed status call is thrown instead of the
    refusal, so the step runs again. This rests on a reading of bisq-musig 13ed411 (`rpc/src/server.rs` `close_trade`,
    `rpc/src/error.rs`), which no bisq-musig test pins.

## Residual risks

- **Open question: the 24 h against the timelocks.** `CLOSE_TRADE_TIMEOUT` is not derived from the timelocks of the
  WarningTx, RedirectTx and ClaimTx (ADR-0001). With a chain engine musigd sends the seller's SwapTx itself at a tip
  derived from them (rule 7), and the seller's timeout waits for it. Without a chain engine the 24 h still decide: if
  a timelock is shorter than the 24 h plus the time an offline trader needs to notice, the seller's SwapTx and the
  buyer's WarningTx can race inside this wait. Who decides: the bisq2 and bisq-musig developers, with the on-chain
  timelock values.

- **The buyer waits for the seller's SwapTx.** If the seller never publishes it, the buyer's trade stays open and the
  check repeats every hour. The buyer then needs mediation or the buyer's own exit paths of ADR-0001 (WarningTx and
  RedirectTx), which the dispute work (WP-14) adds. What removes it: that work. Who decides: the bisq2 developers.

- **Proposed (needs maintainer ratification): the Warning path leaves a trade open in bisq2.** bisq2 has no state for
  the daemon's Warning path, so a trade there keeps its last bisq2 state, cannot be closed or archived, and shows only
  the alert `DAEMON_STATUS` (`step-failures.md` rule 20). The daemon states (musigd 13ed411,
  `MuSigDaemonTradeStatus.WARNING_PATH_STATES`) which leave a trade open so are `BuyersWarning`, `SellersWarning`,
  `TradeClosed:BuyersRedirect`, `TradeClosed:SellersRedirect`, `TradeClosed:BuyersClaim`, `TradeClosed:SellersClaim`
  and `TradeClosed:Penalty`. What removes it: the Warning path work (WP-15), which maps these states to bisq2 states
  or closed-trade outcomes. Who decides: the bisq2 developers.

- **A forced closure is provisional in the daemon.** musigd 13ed411 (`protocol/src/state.rs`, ADR-0004 D6) lets
  `TradeClosed:Forced` change to a response closure when the SwapTx did not confirm before the peer's WarningTx. The
  allowed changes depend on the role (`precedes_for_buyer` and `precedes_for_seller`): the buyer's forced closure can
  change to `TradeClosed:SellersClaim` or `TradeClosed:Penalty`, the seller's to `TradeClosed:SellersRedirect` or
  `TradeClosed:BuyersClaim`. bisq2 moves the trade to its
  final forced-closed state and does not read the daemon's status of a final trade again, so such a change is not
  shown. `closed-trades.md` rule 13e covers only the key material. What removes it: WP-15 together with the item
  above. Who decides: the bisq2 developers.
