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

7. The seller closes alone with its SwapTx: the trade service fires `SellersCloseTradeTimeoutEvent` through the trade
   executor.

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
9. While trading is halted, the version is below the minimum, musigd cannot answer or the check fails in any other
   way, the check runs again after `CLOSE_TRADE_RECHECK`, so it never stops before the next start. A blocking call is never made under the lock of the trade's state machine: the check runs in
   a task of the trade executor, before `Fsm.handle`.

## Residual risks

- **Open question: the 24 h against the timelocks.** `CLOSE_TRADE_TIMEOUT` is not derived from the timelocks of the
  WarningTx, RedirectTx and ClaimTx (ADR-0001). If a timelock is shorter than the 24 h plus the time an offline trader
  needs to notice, the seller's SwapTx and the buyer's WarningTx can race inside this wait. Who decides: the bisq2
  and bisq-musig developers, with the on-chain timelock values.

- **The buyer waits for the seller's SwapTx.** If the seller never publishes it, the buyer's trade stays open and the
  check repeats every hour. The buyer then needs mediation or the buyer's own exit paths of ADR-0001 (WarningTx and
  RedirectTx), which the dispute work (WP-14) adds. What removes it: that work. Who decides: the bisq2 developers.
