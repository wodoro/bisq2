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
   another way into a handler (the Enter key, a harness, a later shortcut) does not confirm either. The trade service
   refuses both events as well while the peer's account data is missing (`MuSigTradeService.paymentInitiated` and
   `paymentReceiptConfirmed` throw `MuSigPeerAccountDataMissingException`), so that a caller other than the desktop
   steps cannot confirm either.
   The trade service also refuses the buyer's payment while a `BANNED_ACCOUNT_DATA` alert of the security manager
   matches the display string of the seller's account data (`paymentInitiated` throws
   `MuSigPeerAccountDataBannedException`, after the missing data check). It reads the alerts at each call
   (`AuthorizedAlertDataUtils.isAccountDataBanned`), so a ban which arrives while the step is shown refuses the
   payment, and the payment passes again once the ban is removed. The seller's receipt is not refused for a ban: a
   payment which arrived can still be confirmed (record BT-35). The buyer's payment step reports a match to the
   moderators (`MuSigService.reportBannedAccountData`) once per trade in a run of the app, with the text `Account
   data of <name> is banned. Trade <short ID>. Account data: <display string>`. The report carries the displayed
   account data only, not the stored payload, which can hold private data such as a Monero private view key. A
   report counts once it was handed to at least one known moderator. A report which throws or finds no moderator is
   logged and tried again at the next call; it does not fail the step. The send to the moderator is asynchronous,
   and its failure is not seen, so such a report is not repeated in that run. Concurrent calls for one trade send
   one report.
   The match is the case-insensitive substring match of Bisq Easy over the display string, which the i18n bundles
   build: without the bundles the display string throws and the payment is refused (fail closed), and a short ban
   entry can match a label word in one language and not in another. The match also misses data which the seller wrote
   in another form than the ban entry: the matcher only trims each entry and ignores case, so the same IBAN with
   spaces, or a name with two spaces, a non-breaking space or a zero-width character, does not match. The seller
   writes its own account data, so a banned seller can avoid the match this way. Where Bisq Easy only warns, a match
   here refuses the payment.
   The check uses the `BANNED_ACCOUNT_DATA` alerts which the node holds at the call. The alert service has no signal
   that it has received all alerts of the network, so a node which does not hold a ban alert yet, for example a new
   node before its first inventory of the network data, lets the payment pass. "Fail closed" above means only the
   missing bundles, not missing alerts.
   Until record BT-35 action 3 changes the desktop step, the step shows the ban popup of Bisq Easy, whose text says
   that the trade was canceled and can be closed, which is not true for a MuSig trade, and a ban which arrives while
   the payment question is shown reaches the generic error handler of the step. MuSig must not leave dev mode before
   that action.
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

## Deposit timeout (ADR-0005 D7)

13. musigd gives each trader a deposit deadline when it signs the DepositTx (`TradeStatus.depositDeadline`). If the
    DepositTx is in no block at that tip, the daemon reclaims this trader's deposit inputs with another tx and reports
    `depositTimeout` `RECLAIMING`, then `RECLAIMED` once that spend is final (6 confirmations). The daemon reports
    the same values for a spend of a deposit input which it did not build, for example by a wallet restored from the
    same seed, also before the deadline. The texts therefore name a final spend of the deposit funds and do not claim
    that the own wallet made it. A DepositTx which confirms first ends the timeout. The chain stream has no deadline fields, so every snapshot of an open trade (before
    `DEPOSIT_TX_CONFIRMED` for this rule; later for the Warning path, `step-failures.md` rule 13) asks for the trade
    status (`GetTradeStatus`, outside of the monitor of the trade, at most
    one waiting check per trade). The trade keeps the latest status (`MuSigTrade.daemonTradeStatusObservable()`,
    transient, set again by the first snapshot after a restart):
    - `RECLAIMING` and `RECLAIMED` show the alert `DEPOSIT_TIMED_OUT` while the trade is before
      `DEPOSIT_TX_CONFIRMED` (`step-failures.md` rule 20). It ranks above `CHAIN_ALERT`, which the reclaim tx raises
      as it conflicts with the DepositTx. An unknown value is pending (the trade goes on) but not known to be a
      reclaim: it raises no alert, the deadline stays shown, and the trade service logs it as a warning, since the
      alert text says that the deposit funds are spent.
    - Only the exact value `RECLAIMED` ends the trade: after any step in flight, a trade still before
      `DEPOSIT_TX_CONFIRMED` fails with `TradeProtocolFailure.DEPOSIT_TIMED_OUT` (`trade.proto` 12), and the peer gets
      the report. A trade which saw its DepositTx confirmed is never failed by this report. The report contradicts
      the confirmation (a reorg which dropped the DepositTx, or a daemon fault), so the status check of the snapshot
      raises `DAEMON_STATUS` (`step-failures.md` rule 20) and logs an error when the report starts. The failure is final, so the chain observation and the close timeout of the trade stop.
      musigd releases the Redirect reserve and the locks of the inputs itself. MuSig offers are not claimed per take,
      so no offer needs a release.
    - Such a failed trade is no dispute evidence (`closed-trades.md` rule 13a): its DepositTx can never be on chain.
      A peer's report of the same failure (`FAILED_AT_PEER`) is not trusted for that.
    - `PublishDepositTx` from the deadline on with the DepositTx in no block is refused with `DEPOSIT_TIMED_OUT`
      (FAILED_PRECONDITION, permanent). The refusal never fails the trade: the step is kept and runs again
      (`MuSigStepFailurePolicy`, decision RETRY), so the DepositTx goes out and the maker gets the deposit message if
      the DepositTx confirms first, and the trade fails by `RECLAIMED` otherwise. The kept step shows
      `DEPOSIT_TIMED_OUT` at once. Its answer can change only with a block, so its retry waits one block interval
      (10 min, `step-failures.md` rule 9). A confirmed snapshot without a conflict ends the timeout, so it runs
      the kept step at once instead of waiting for the timer; the queued confirmation applies after it.
    - A daemon without a chain engine gives no deadline (0) and reclaims nothing; its half deposit has no Redirect
      reserve output. No bisq2 code reads the outputs of a deposit by count or position.
    - The deposit wait (`MuSigState1bWaitForDepositTxConfirmation`) shows the deadline while no reclaim is reported
      (none or an unknown value) and the DepositTx is in no block: the block number as the last block which counts
      ("in block N at the latest": musigd reclaims at a tip at or above the deadline with 0 confirmations), and the
      blocks left to the tip of the last snapshot with an approximate time at 10 min per block, when that tip is below
      the deadline. Once a reclaim is reported (`RECLAIMING` or `RECLAIMED`) while the DepositTx is in no block, the
      headline says that the deposit transaction may never be confirmed, the info names the spend of the deposit
      funds (usually the wallet's own reclaim after the deadline) and says that no payment should be sent, and the
      line names only the deadline block. So the waiting screen does not contradict the `DEPOSIT_TIMED_OUT` alert
      above it. The block explorer lookup stays, as it can show that the DepositTx got into a block first. Without a deadline (0) it shows nothing. The setup screen of the taker (`MuSigState1aSetupDepositTx`) shows the same line in `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX`, as the taker published the DepositTx and the deadline counts while it waits for the maker's account data; the earlier setup states show no deadline. The failed trade shows a text of
      its own (`muSig.trade.pending.failed.DEPOSIT_TIMED_OUT`, and `failedAtPeer` for the peer's report, which only attributes the claim: "Your peer reports that ...". The report is unverified and, past the commit point, reaches a trade which goes on, so the text claims neither a reclaim nor that no payment is due) instead of
      the English reason which the trade service writes for the log.

## Residual risks

- **The maker does not publish the DepositTx.** Only the taker calls `PublishDepositTx`. ADR-0005 D6 also has the maker publish it after it combined the taker's PSBT. The maker receives the taker's signed deposit PSBT only in `SendAccountPayloadAndDepositTxMessage`, which the taker sends after its own publish (`PublishDepositTxEventHandler`). A publish of the maker when it commits that message would therefore be a rebroadcast for an honest taker, and it would not remove the taker's option to withhold the DepositTx (third residual): a taker who withholds does not send the message. Why it is not changed now: what removes the option is a change of the setup order, so that the taker's signed PSBT reaches the maker before the taker publishes, and that changes the setup messages of bisq2 and bisq-musig and the trust between the traders (both then hold a fully signed DepositTx). Who decides: the developers, with ADR-0005 and bisq-musig.
- **The maker releases its payment account data on receipt of a message whose DepositTx is not checked.** The maker's handler of `SendAccountPayloadAndDepositTxMessage` checks only that the taker's account payload matches its salted hash in the contract. It stores the received DepositTx bytes, which no code reads, and sends the maker's account payload at once. A taker can so obtain the maker's payment account data with a message that carries no valid or published DepositTx. This is a privacy finding, not a loss of funds: the funds are in the 2-of-2 output only once the DepositTx is on chain, and the deposit timeout ends the maker's trade (rule 13). Why it is not removed now: each gate changes the timing of the setup on the fund path, and no test covers the maker path. What would remove it: (1) the maker calls `PublishDepositTx` on the received PSBT before it sends its account data and sends nothing if musigd refuses; a node with another relay policy can then refuse a DepositTx which the network took, and the taker never gets the maker's data; or (2) the maker sends its account data once the chain status of its daemon shows the DepositTx; a daemon which sees a tx only in a block then holds the data back until the confirmation, while the taker's states expect it before. Who decides: the developers, with ADR-0005 D6 and ADR-0009 D4.
- **A started explorer lookup tells the explorer the txid.** The lookup uses the explorer which the user selected, as
  the other screens do, and the explorer operator learns that this user asks for the DepositTx. The lookup is off
  until the user starts it for the trade (rule 10), and the view says which explorer learns the txid. Why it is not
  removed: the lookup is the user's own check of the wallet's report. Who decides about a persisted setting or the
  removal of the lookup: the developers.
- **A withheld DepositTx ends only at the deposit deadline.** The taker holds the only fully signed DepositTx and can
  withhold the broadcast, or publish it later, after the price moved, until the deposit deadline. The maker sees
  `DEPOSIT_NOT_CONFIRMED` (rule 12), then the deposit timeout ends its trade (rule 13), and musigd frees its inputs.
  What is left is the option of the taker inside that window: the taker holds the only fully signed DepositTx until it has published (first residual). What removes it: the taker's signed PSBT reaching the maker before the taker publishes, so that the maker can publish too; a publish of the maker on `SendAccountPayloadAndDepositTxMessage` does not, as that message comes after the taker's publish. Who decides: the developers, with ADR-0005 and bisq-musig.
- **A conflicted deposit ends only through the own deposit timeout.** bisq2 keeps and logs the daemon's alerts and a
  `DepositConflicted` spend (rule 5). A conflict by the peer's inputs leaves the own inputs unspent, so the trade ends
  when the own daemon reclaims them at its deadline (rule 13), not at the conflict. What removes it: a daemon report
  that the DepositTx can no longer confirm for any input. Who decides: the bisq-musig developers.
