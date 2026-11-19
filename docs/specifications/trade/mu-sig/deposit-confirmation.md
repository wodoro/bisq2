# Deposit confirmation of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0005 D5 and INV-0005-22 and -28 of bisq-musig
`concept/decisions`.

The DepositTx locks the funds of both traders. The fiat payment may start at its first confirmation. This
specification defines how bisq2 learns the confirmation and what it shows.

## Txid of the DepositTx

1. Each trader takes the txid of the DepositTx from its own daemon: the `ContractualTxIds` of its own
   `GetPartialSignatures` response, when it commits message B (taker) or message C (maker). The peer does not send it.
   bisq2 stores the txid in `MuSigTrade.depositTxId` in the hex of block explorers.
2. A txid in another format is not stored. A stored trade whose txid has another format (the `TODO` value of builds
   before this rule) reads as a trade without txid.
3. `SendAccountPayloadAndDepositTxMessage` carries no txid. The maker keeps the txid of rule 1.

## Chain observation

4. Every committed trade (from the write-ahead marker on, `MuSigTrade.isCommitted()`, see `step-failures.md` rules 1
   and 2) that is not in a final state has one `SubscribeTradeChainStatus` stream. Committed by the marker, watched
   from the marker: the peer can publish only with the signature message that this node sends after its signing step,
   but a restart can lose the new state after that message left, so the stream, which only reads, starts as early as
   the marker. The trade service opens it when the marker is written, when the trade reaches such a state, also for
   a stored trade at startup, and
   when it resumes the trades, also while trading is restricted, as the stream reads chain facts. It cancels the
   stream when the trade reaches a final state or is removed.
5. Every message of the stream is a complete snapshot. bisq2 reads the txid (32 bytes in the byte order of the tx
   encoding, so the explorer hex is the hex of the reversed bytes) and the number of confirmations, 0 while the
   DepositTx is in no block. A snapshot without a txid of 32 bytes is dropped. bisq2 also keeps the snapshot's
   `alerts`, at most 16, each cut to 200 characters and without control or bidi characters, and whether a spend has
   the class `DepositConflicted` (`MuSigDepositTxStatus`). A change of these is logged as a warning.
6. A stream that fails or ends is opened again after 1 s, doubling to 60 s; a snapshot resets the delay. A stream
   without a first message within 60 s is cancelled and opened again (INV-0009-17). A permanent refusal of the daemon
   (for example `ILLEGAL_STATE` from a daemon without chain watch or whose chain engine is not up yet, or
   `TRADE_NOT_FOUND`) is asked again after 5 min, and at once when the trade service resumes the trades, for example
   for a new daemon instance (`step-failures.md` rule 14). The trade view then says that the wallet cannot watch the
   blockchain.
7. A snapshot of another txid than the stored one is logged as an error and ignored. A trade without a stored txid
   takes the txid of the first snapshot.

## Confirmation

8. Every snapshot of the trade's DepositTx with at least one confirmation and without a `DepositConflicted` spend
   fires `DepositTxConfirmedEvent` while the trade is before `DEPOSIT_TX_CONFIRMED` (INV-0005-22), so a task that was
   dropped does not lose the confirmation. A confirmed snapshot with a conflicted deposit input contradicts itself (a
   stale count during a reorg or a daemon fault), so it fires nothing and is logged; the trade waits for a snapshot
   without the conflict, as the state never goes back.
   The Fsm applies it once: it queues at most one event of the type and none after it applied one. Only this path
   reaches `DEPOSIT_TX_CONFIRMED`. The trade restrictions (for example an emergency halt) do not hold back the event,
   because it is a chain fact and not a user action. A maker who still waits for the account data of the peer keeps
   the event queued until the data arrives.
9. A snapshot with 0 confirmations after one with a confirmation is a reorg back. It is logged, the shown confirmations
   go back to 0, and the trade state does not go back. A later confirmation fires no second event (INV-0005-28).
   While the DepositTx has no confirmation after the trade moved on, the open trade view shows the alert
   `DEPOSIT_REORGED` and the buyer cannot confirm the payment (`step-failures.md` rule 20). The payment check fails
   closed: the buyer can confirm the payment only while the chain watch of this run of the app has a snapshot of the
   DepositTx with a confirmation and without a conflicted input, and the daemon can watch the chain
   (`MuSigTrade.findDepositPaymentBlocker`). Right after a restart, before the first snapshot, the buyer is asked to
   wait. The payment step checks this before it asks the buyer whether they sent the payment, and shows the reason
   instead of the question. The account data of the peer arrives with the deposit messages (rule 3), so it is
   missing at the payment steps only after a defect. Then the steps fail closed as well: the buyer cannot confirm the
   payment, the seller cannot confirm the receipt, because they cannot check who paid, and both are told to use the
   "Request mediation" button, which the trade view shows in every state that is not final. The handlers of both steps check this themselves, not only through the disabled button, so
   another way into a handler (the Enter key, a harness, a later shortcut) does not confirm either.
10. The trade view shows the txid and the confirmations of the daemon's snapshot. A block explorer lookup of the txid
    only informs the user and never moves the trade; its text names the explorer as its source and says that the
    trade follows the wallet. The view asks the explorer only after the user started the lookup with "Ask block
    explorer"; until then it says which explorer would learn the txid. The choice holds for the txid until the app
    stops, so a new opening of the view continues a started lookup. A failed lookup, also for a txid which the
    explorer does not know yet, is retried after 10 s, doubling to 120 s, while the view is open (BU-41).
11. There is no way to skip the confirmation, also not in dev mode.

## Deposit not confirmed

12. A trade with the write-ahead marker (`step-failures.md` rule 1) whose DepositTx has no confirmation 2 h after the
    marker date (`DEPOSIT_CONFIRMATION_OVERDUE_AFTER`, 12 blocks at the 10 min target, not derived from a fee model)
    shows the alert `DEPOSIT_NOT_CONFIRMED` while it is before `DEPOSIT_TX_CONFIRMED`, and logs a warning. The taker
    publishes right after it signed, so the DepositTx was then not published, or it pays a fee rate below the market.
    The deadline counts from the stored marker date, so a restart keeps it; the trade service arms it when it opens
    the chain observation of the trade. A trade without a marker gets no deadline. A confirmed snapshot clears the
    alert. The alert only informs: the trade keeps its state, and the user is asked not to pay and to report the
    trade to the mediator if the DepositTx stays unconfirmed.

## Residual risks

- **The maker does not publish the DepositTx.** Only the taker calls `PublishDepositTx`. ADR-0005 also has the maker
  publish it. Why it is not removed now: the maker's request needs the deposit PSBT which the taker sends, and the
  change belongs to the next protocol change of the setup. What removes it: the maker calls `PublishDepositTx` when it
  commits `SendAccountPayloadAndDepositTxMessage`. Who decides: the developers, with ADR-0005.
- **A started explorer lookup tells the explorer the txid.** The lookup uses the explorer which the user selected, as
  the other screens do, and the explorer operator learns that this user asks for the DepositTx. The lookup is off
  until the user starts it for the trade (rule 10), and the view says which explorer learns the txid. Why it is not
  removed: the lookup is the user's own check of the wallet's report. Who decides about a persisted setting or the
  removal of the lookup: the developers.
- **A withheld DepositTx has no exit in bisq2.** The taker holds the only fully signed DepositTx and can withhold the
  broadcast, or publish it later, after the price moved. The maker sees `DEPOSIT_NOT_CONFIRMED` (rule 12), but its
  trade cannot end: a committed trade ends only through the deposit timeout and the reclaim of ADR-0005 D7, which have
  no bisq2 event yet, and the maker does not publish (first residual). Whether musigd releases the reservation of the
  maker's deposit inputs for such a trade is not checked here. What removes it: the deposit timeout event of ADR-0005
  D7 and the maker's own publish. This is an open release blocker, not an accepted risk. Who decides: the developers,
  with ADR-0005.
- **A conflicted deposit does not end the trade.** bisq2 keeps and logs the daemon's alerts and a `DepositConflicted`
  spend (rule 5), but it does not move the trade to `FAILED`: a committed trade ends only through the deposit timeout
  and the reclaim of ADR-0005 D7, which have no bisq2 event yet. What removes it: a deposit timeout event in the trade
  protocol. Who decides: the developers, with ADR-0005.
- **The domain does not refuse a payment step without the peer's account data.** `MuSigTradeService.paymentInitiated`
  refuses an unconfirmed deposit, but neither it nor `paymentReceiptConfirmed` checks that the peer's account data is
  present; only the desktop steps do (rule 9). Today the desktop is the only caller. Why it is not removed now: the
  check belongs to the trade domain together with a refusal type which the UI can show, and the account data rule is
  part of the open ratification of this specification. What removes it: the trade service refuses both events while
  `trade.getPeer().getAccountPayload()` is empty. Who decides: the developers.
