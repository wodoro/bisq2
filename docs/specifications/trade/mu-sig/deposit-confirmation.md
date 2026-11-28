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
   because it is a chain fact and not a user action. A maker who still waits for the taker's
   `SendAccountPayloadAndDepositTxMessage` keeps the event queued until the message arrives. A later snapshot of such a
   maker which is not confirmed or reports a conflicted deposit drops the queued event, because applying it would
   send the maker's account data (rule 8a) on a confirmation which no longer holds; the next confirmed snapshot fires
   it again. The task of a confirmed snapshot fires the event only if the latest snapshot is still confirmed without
   a conflict, and the task which drops it only if the latest snapshot is not, so that a task which a full executor
   delays acts on the newest view. Accepted: a full executor can also delay the drop task past the task of the
   taker's message, which then applies the queued event on the older view and sends; that needs a saturated
   executor together with a reorg. A taker whose publish is kept (rule 13) keeps it queued until the publish.
   The taker does not wait for the maker's account data: from `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX` the event moves
   it to `DEPOSIT_TX_CONFIRMED`. The confirmation ends the deposit timeout (rule 13), so a taker which waited for a
   message of the maker would have no deadline and no exit of its own; with the confirmation alone it reaches its own
   Warning Tx (`warning-path.md`) and the mediation (BT-65). The taker takes the maker's
   `SendAccountPayloadMessage` before the confirmation, which moves it to `TAKER_RECEIVED_ACCOUNT_PAYLOAD`, and in
   every open state from `DEPOSIT_TX_CONFIRMED` on, without a change of the state, so that it can also give the data
   to a mediator or an arbitrator on the Warning path or after a mediation. Each time it checks the data against the
   maker's salted hash in the contract and drops data which does not match. It keeps the first valid data, so a copy
   changes nothing.
8a. The maker sends its account data (`SendAccountPayloadMessage`) at its own `DepositTxConfirmedEvent`
   (`MakersDepositTxConfirmedEventHandler`), not on the taker's `SendAccountPayloadAndDepositTxMessage`. The maker
   cannot check the DepositTx of that message: it stores the bytes, which no code reads, and only the taker publishes
   (residual risks). A taker which sends the message with a DepositTx that never confirms therefore gets no account
   data of the maker, and the deposit timeout ends the maker's trade (rule 13). The confirmation is also the earliest
   point at which the payment may start (ADR-0005 D4 and its Open point 1: the payment starts at 1 confirmation), so
   the gate holds back no step of the taker. The handler sends once, as the Fsm applies the event once (rule 8,
   INV-0005-28); a later confirmation sends nothing. A maker without its own account data, which only a damaged store
   can cause, logs it as an error, sends nothing and still moves on; the trade log then names no send. A trading
   restriction (rule 8) does not hold back the confirmation, but it holds back this send, as it holds back the other
   trade messages: the maker moves on without sending, and the copy below sends the data after the lift, with a
   confirmed snapshot. A taker under a restriction takes this one message in its states from `DEPOSIT_TX_CONFIRMED`
   on and drops every other trade message. There the message only stores data which the maker's salted hash in the contract checks:
   it moves no state, applies no queued event and calls no daemon, as a chain fact, and it sends only the trade log
   line of the first data to the chat of the trade, which is no trade message. The restriction still refuses the
   payment, the receipt and every other trade action. The exception is safe under a minimum version as well
   (`trade-restrictions.md` rule 2). A restriction can hold the taker alone (a minimum version
   which only the taker's build fails) or end at the maker first (its resume at the lift sends while the taker is still
   halted), and the maker sends at most one copy per run (below), so a dropped copy would leave the taker without the
   data until the maker's next run. A restricted taker still drops the message in `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX`,
   where it moves the state and applies the queued events. This happens when the maker's daemon sees the DepositTx
   confirmed before the taker's daemon does; the taker then waits for the maker's next run or a resume of the maker
   which has not used its copy (residual risks). The message
   can be lost, for example by a restart before the network took it, and a restriction can hold it back, so the
   trade service sends it again for a maker trade in an open state from `DEPOSIT_TX_CONFIRMED` on which holds the
   taker's account data (`MuSigProtocol.resendMakersAccountPayload`). It sends only while the chain watch of this run
   shows the DepositTx confirmed without a conflict (the check of rule 9), so a reorg back or a conflicting spend
   after the confirmation releases nothing, also when a restriction spanned the confirmation. The network layer
   resends a send which failed, so the resend only covers a loss before the hand-off, which a new run of the app
   repairs, and a send which a restriction held back: the trade service sends at most one copy per run of the app and
   trade, at the first resume or confirmed snapshot which hands the data to the network. A resume without a current
   confirmed snapshot (after a restart, before the first snapshot, or after a reorg back) sends nothing, so a
   confirmed snapshot of a maker past its confirmation sends the copy too, unless the confirmation of this run sent
   the data; the taker is then not left without the data until a resume which nothing triggers. A run resumes its
   trades several times (musigd ready, wallet synced, musigd restarted, a trading restriction lifted) and gets a
   snapshot with each block, and each copy is a mailbox entry for an offline taker. A resume before the confirmation
   sends nothing and does not use up the copy.
   A maker without the taker's account data never sends, also at a resume: it never applied its confirmation, as
   the confirmation waits for the taker's message (rule 8), and a Warning state which the maker reaches from there
   through the taker's Warning Tx does not change that (residual "A maker whose taker publishes but never sends its
   message"), unless the taker's message arrives there (rule 8b). A maker which holds the taker's data and reached a
   Warning state without applying its confirmation, for example while its chain watch failed, makes its first send at a
   resume or a confirmed snapshot of its run. Its own confirmed snapshot of the DepositTx without a conflict stays the
   condition, as in every other state (rule 8b). The taker ignores a copy (rule 8). The takers' confirmation
   sends nothing (`DepositTxConfirmedEventHandler`): the taker sends its own account data with its
   `SendAccountPayloadAndDepositTxMessage` after its publish, and copies of that message while it does not hold the
   maker's data (rule 8c).
8b. A maker which followed the Warning path before the taker's `SendAccountPayloadAndDepositTxMessage` arrived takes the message in the two Warning states (`OWN_WARNING_TX_POSTED`, `PEERS_WARNING_TX_SEEN`) without a change of the state (`SendAccountPayloadAndDepositTxMessage_OnTheWarningPathHandler`). It checks the account data against the taker's salted hash in the contract, as in the setup, drops data which does not match, and stores the first valid data. It stores nothing else: the bytes of the DepositTx stay out, as the Warning path does not need them and the maker never checks them, and the maker's offer is not removed. It calls no daemon and sends no trade message. It sends the usual trade log line of the first store to the chat of the trade; a copy is verified and ignored and sends no line. So the maker can answer a payment details request of the mediator, or of an arbitrator in a case which the peer opened before the Warning path. The maker's own data follows rule 8a without a change: the store itself sends nothing, and the next resume or confirmed snapshot of the run sends it. It is the first send of this maker and no copy of an earlier one. A resume sends before it runs the queue, so the data which a resume stores from the queue leads to a send only with a later confirmed snapshot. The send is best effort: the Redirect Tx or the Claim Tx can close the trade with the next block, and a final state sends nothing. The proof of the DepositTx is the maker's own confirmed snapshot without a conflict in this run, in both Warning states; neither the state nor a Warning Tx is the proof. A restricted maker drops the message as every other trade message (`trade-restrictions.md`); see the residual "A restricted maker on the Warning path drops the taker's account data" of this document. A message which waits in the queue of a stored trade, as a build before this rule left it, is applied by the first resume which reaches the run of the queue in a Warning state. A resume without a stored daemon problem asks the daemon for the trade status first (rule 13 of `step-failures.md`); when musigd closed the trade meanwhile, the trade goes to the final state, which clears the queue, and the data is not stored. Proposed (needs maintainer ratification).
8c. The taker sends its `SendAccountPayloadAndDepositTxMessage` again while it does not hold the maker's account data (`MuSigProtocol.resendTakersDepositMessage`, `TakersDepositMessageSender`). The maker can lose the first message: a restricted maker drops it after the network acknowledged it (`trade-restrictions.md`), the network layer gives up after its two resends, a mailbox entry expires after 10 days, a full executor drops the task of the message, the maker drops the message of a sender which it banned (also after a ban which it lifts later), or the maker stops after the acknowledgement and before its trade store is written, while it has not applied its confirmation. Such a maker stays in `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX` with its confirmation queued (rule 8), with no deadline (rule 13) and no step of its own. The copy needs all of these conditions, which the protocol checks under its monitor on the latest snapshot of this run when it sends:
   - The trade is a taker trade in `DEPOSIT_TX_CONFIRMED`, `CUSTOM_PAYOUT_SIGNED`, `OWN_WARNING_TX_POSTED` or `PEERS_WARNING_TX_SEEN`. `SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE` is not in the set, as message E comes only from a maker which took the message. `BUYER_INITIATED_PAYMENT` and `SELLER_CONFIRMED_PAYMENT_RECEIPT` need the maker's data (rule 9).
   - The taker holds no account data of the maker. The maker sends its data only after it took the message (rule 8a), so the data shows that the maker had the message. A stored custom payout PSBT of the maker does not stop the copies.
   - The snapshot shows the DepositTx confirmed without a conflict while the chain watch is available (the check of rule 9), with at least 3 confirmations. The depth keeps a normal trade, whose maker answers within about a block, free of copies.
   - Trading is not restricted (`trade-restrictions.md`), as for every other trade message.

   The cadence: the first snapshot of the run which meets the conditions starts it. The first copy goes with the first such snapshot at least 10 minutes later, then one copy with the first such snapshot at least 12 hours after the last copy. There is no cap. The trade service keeps the dates in memory only, with its clock; a negative difference, from a clock which went back, counts as elapsed. A restart starts a new run, which waits 10 minutes again, and nothing is persisted. A copy which the conditions allow uses its slot whatever happens to it: `TradeMessageSender` fails it at once for a banned profile on either side, a taker without its own deposit PSBT or account data, which only a damaged store can cause, logs an error and sends nothing, and a send which throws is logged. So a fault which persists is logged once per slot and not at every block, and a fault which clears waits for the next slot. A snapshot at which a condition fails, a restriction included, uses no slot, so the first snapshot after a lift sends a copy which was due. The trade service forgets the dates of a trade when it removes the trade. Why 10 minutes: at a start the first snapshot can come before the mailbox delivers the maker's data, and in a run shorter than that the trade service sends no new copy, which bounds a restart loop at 6 new copies per hour; the network layer resends a copy which it could not deliver at most twice (`ResendMessageService`), also in a later run within 2 days, so such a loop sends at most 18 messages per hour. The other side of the delay: a run shorter than 10 minutes and the next block never sends a copy, so a user who opens the app only briefly does not heal the maker; a screen for such a trade can tell the user to keep the app open. Why 12 hours: a maker whose restriction ended gets the message at most 12 hours and one block later, while the taker's own exit, its Warning Tx, opens only after the warning lock of about 10 days. Why no cap: a maker which returns after the 10 days of its mailbox can still complete the trade while nobody posted a Warning Tx. The copies cannot heal one case: a taker which dropped the maker's data under a restriction before its own confirmation (residual "A restricted taker before its own confirmation drops the maker's account data") sends copies to a maker past its confirmation, which drops each as a processed type, so they cost a message each until the maker sends its data again at its next run (rule 8a). A maker which answers such a copy with its account data would heal that case too; it changes the maker and is left to a later change.

   Each copy carries the own deposit PSBT and the own account data of the first message, from the same factory, under a new message id: the maker's network layer drops a message equal to one which it processed in its run, and a trade message is equal by all its fields, so a copy which differs from the first message only in its id passes. A copy adds no line to the trade log. Cost: one confidential message with its proof of work per copy, which the network layer resends at most twice, and a mailbox entry of up to 10 days for an offline maker; a stranded trade has about 20 live entries per run. The network layer also keeps a resend counter per message id which it resent and which was not acknowledged, and its prune does not remove these counters, so a stranded taker adds up to two small entries per day to its resend store; pruning them is a change of the network layer. A maker learns nothing new from a copy: it holds the same data under the same key as the first message. The maker cannot cause a copy sooner or more often than the cadence, as all conditions are local; a maker which withholds its data gets one copy per 12 hours while the taker runs, with no new data.

   The maker has no change for the copies. `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX` applies the first copy, then the queued confirmation, which sends the maker's data (rule 8a). `INIT` and `MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES` queue one, as for the first message. `MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX` and the later states, which a maker reaches only through it, drop a copy as a processed type. The two Warning states store the data once (rule 8b). A final state drops it. A restricted maker drops a copy as the first message, and the next copy after the lift delivers it. Tests: `MuSigAccountPayloadExchangeTest` (the copy's data and id, its states and conditions, no trade log line, a maker which never got the first message, the maker in each of its states, a flood of copies) and `MuSigTradeServiceTest` (the cadence, a restart, a snapshot which allows no copy, a clock which went back, the maker's data before the first copy, a restricted taker, a banned profile, a copy which the taker cannot build, a send which throws, the latest snapshot, a removed trade, a maker which dropped the first message under a halt, a copy to another identity of the maker). Proposed (needs maintainer ratification).
9. A snapshot with 0 confirmations after one with a confirmation is a reorg back. It is logged, the shown confirmations
   go back to 0, and the trade state does not go back. A later confirmation fires no second event (INV-0005-28).
   While the DepositTx has no confirmation after the trade moved on, the open trade view shows the alert
   `DEPOSIT_REORGED` and the buyer cannot confirm the payment (`step-failures.md` rule 20). The payment check fails
   closed: the buyer can confirm the payment only while the chain watch of this run of the app has a snapshot of the
   DepositTx with a confirmation and without a conflicted input, and the daemon can watch the chain
   (`MuSigTrade.findDepositPaymentBlocker`). Right after a restart, before the first snapshot, the buyer is asked to
   wait. The payment step checks this before it asks the buyer whether they sent the payment, and shows the reason
   instead of the question. The taker can reach the payment steps before the maker's account data arrives (rule 8).
   In the normal case the data is missing only for a short time, less than about one block: both daemons see the
   same block, and the maker sends at its own confirmation (rule 8a). It is missing for longer while the maker's
   message is on its way or the maker is offline. Then the steps fail closed as well:
   the buyer cannot confirm the payment, the seller cannot confirm the receipt, because they cannot check who paid.
   Both are told, as information right below the headline of the step and not as an error, that the data has not
   arrived yet, that it usually arrives a few minutes after the confirmation, not to pay or confirm before it arrives,
   and to use the "Request mediation" button, which the trade view shows in every state that is not final, if it has
   not arrived after a few hours. The trade view builds the step again when the data arrives, as the late data does
   not change the state. It does so only for a step which read the data while it was missing (the buyer's payment
   step and the seller's receipt step). The view records whether the data is missing before it builds the step, and
   handles the arrival on the UI thread after that build, so data which arrives during a build still leads to a new
   one. The desktop steps of both check this
   themselves, not only through the disabled button, so
   another way into a step (the Enter key, a harness, a later shortcut) does not confirm either. The trade service
   refuses both events as well while the peer's account data is missing (`MuSigTradeService.paymentInitiated` and
   `paymentReceiptConfirmed` throw `MuSigPeerAccountDataMissingException`), so that a caller other than the desktop
   steps cannot confirm either. The handlers of both events check it again (`PaymentInitiatedEventHandler`,
   `PaymentReceiptConfirmedEventHandler`) and refuse the step before any daemon call, for an event which runs as a
   retry or after a restart. Past the commit point a refused event is dropped (`step-failures.md` rule 6).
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
    transient, set again after a restart by the first snapshot, or by a repeated run of message C,
    `step-failures.md` rule 24a):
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
      the kept step at once instead of waiting for the timer; the queued confirmation applies after it. The same holds for a message C which a maker holds during the reclaim (`step-failures.md` rule 24a). While the daemon still reports the reclaim, that one is held again.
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
      above it. The block explorer lookup stays, as it can show that the DepositTx got into a block first. Without a deadline (0) it shows nothing. The taker sees the deposit wait from `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX` on, with the txid, the confirmations, this line and the explorer lookup of rule 10, as it published the DepositTx and moves on at the confirmation without the maker's account data (rule 8). The setup screen (`MuSigState1aSetupDepositTx`) of the earlier states shows no deadline, as the DepositTx is not on the network yet. The failed trade shows a text of
      its own (`muSig.trade.pending.failed.DEPOSIT_TIMED_OUT`, and `failedAtPeer` for the peer's report, which only attributes the claim: "Your peer reports that ...". The report is unverified and, past the commit point, reaches a trade which goes on, so the text claims neither a reclaim nor that no payment is due) instead of
      the English reason which the trade service writes for the log.

## Residual risks

- **The maker does not publish the DepositTx.** Only the taker calls `PublishDepositTx`. ADR-0005 D6 also has the maker publish it after it combined the taker's PSBT. The maker receives the taker's signed deposit PSBT only in `SendAccountPayloadAndDepositTxMessage`, which the taker sends after its own publish (`PublishDepositTxEventHandler`). A publish of the maker when it commits that message would therefore be a rebroadcast for an honest taker, and it would not remove the taker's option to withhold the DepositTx (third residual): a taker who withholds does not send the message. Why it is not changed now: what removes the option is a change of the setup order, so that the taker's signed PSBT reaches the maker before the taker publishes, and that changes the setup messages of bisq2 and bisq-musig and the trust between the traders (both then hold a fully signed DepositTx). Who decides: the developers, with ADR-0005 and bisq-musig.
- **A funded taker can still get the maker's payment account data.** The maker sends its data only at its confirmation of the DepositTx (rule 8a). A taker who wants only the data must put a DepositTx with its own real inputs into a block, pay the fee, and lock its funds in the 2-of-2 output with no abort afterwards; its exits are the mediation, which needs the maker's signature, or the Warning path. This prices the data, it does not close the path: a taker who then completes the trade honestly pays only the fees. Why it is not removed now: the data must reach the peer for the payment, and no earlier point proves that the peer is a real trader. What would remove it: a take cost that makes fake takes expensive (ADR-0007, ADR-0008), or the setup order change of the first residual together with a deposit depth. Who decides: the developers, with ADR-0005.
- **A reorg after the maker's confirmation releases its data without a locked deposit.** The maker sends its data at one confirmation of its own daemon (rule 8a, ADR-0005 D4 and its Open point 1). A block of the DepositTx which a reorg removes does not take the data back. The Fsm keeps the confirmation queued while the maker waits for the taker's message and applies it when the message arrives, possibly hours later. A later snapshot which is not confirmed, or which reports a conflicting spend, drops the queued confirmation before the taker's message can apply it, and the next confirmed snapshot fires it again (rule 8), so a queued confirmation does not send on a view older than the last snapshot, except in the order of trade tasks which rule 8 accepts. The copy of rule 8a sends only while the latest snapshot of this run is confirmed without a conflict, also at a resume after a restriction which spanned the confirmation. What remains is a reorg which the maker's daemon has not reported at the send, or one after the send: a taker who gets the block reorged away and spends its own deposit inputs in the competing block then has the maker's data without a locked deposit. It needs a miner, or a stale block together with a conflicting spend which it prepared. Rule 9 keeps the state and the payment check safe in that case; it does not stop the release. Why it is not removed now: one confirmation is the payment start which ADR-0005 D4 chose, and data which went out cannot be taken back. What would remove it: a deposit depth above 1 for the release (ADR-0005 Open point 1). Who decides: the developers, with ADR-0005.
- **The unchecked message still removes the maker's offer.** `BaseSendAccountPayloadAndDepositTxMessage_Handler` removes the maker's MuSig offer when the setting `closeMyOfferWhenTaken` is on, on the taker's message whose DepositTx it does not check. A taker which takes the offer and sends that message without a DepositTx no longer gets the maker's data (rule 8a), but still takes the offer off the book, and the maker's inputs stay locked until the deposit timeout (rule 13), which does not publish the removed offer again. This was so before rule 8a. Why it is not removed now: moving the removal to the maker's confirmation changes when an offer leaves the book for every trade, which is an offer decision and not one of the deposit confirmation. What would remove it: the removal at the maker's confirmation (`MakersDepositTxConfirmedEventHandler`), or a new offer after the deposit timeout. Who decides: the developers, with the offer specifications.
- **The taker sends its payment account data before the confirmation (mirror leak).** The taker sends its data in `SendAccountPayloadAndDepositTxMessage` once its `PublishDepositTx` returns, before the DepositTx is in a block. A maker who signs the setup and then keeps the DepositTx from confirming, for example by spending its own deposit input first, gets the taker's data without a confirmed DepositTx, by the same unchecked step which rule 8a removes for the maker. Why it is not removed now: the taker's data would have to wait for the maker's confirmation too, which needs a way to know that the maker is a real trader first. What would remove it: a decision of its own on the taker's send, with the setup order of the first residual. Who decides: the developers, with ADR-0005.
- **A maker whose taker publishes but withholds its message has no exit.** A lost message is sent again by the taker while it runs (rule 8c); a taker which withholds the message, or never runs its app again, sends no copy. The maker moves to `DEPOSIT_TX_CONFIRMED` only with the taker's `SendAccountPayloadAndDepositTxMessage` (rule 8). A taker which publishes the DepositTx and withholds the message leaves the maker in `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX` with the confirmation queued. The confirmation ends the deposit timeout (rule 13), so the maker has no deadline, no Warning Tx of its own in that state, and the taker gets no data of the maker either, also not at a resume of the maker after its trade followed the taker's Warning Tx (rule 8a), unless the taker's message arrives there (rule 8b). This is so before rule 8a as well. Since rule 8 an unmodified taker client reaches `DEPOSIT_TX_CONFIRMED` in this case and can post its own Warning Tx after the warning lock (a modified client could always post it). The maker's trade follows the Warning path from its state, which is past the commit point (`warning-path.md`, `MuSigProtocolTest.everyOpenStatePastTheCommitPointFollowsTheWarningPathWithoutADaemonCall`), and the maker's musigd, which is in its `Deposit` state, answers a confirmed Warning Tx of the peer with its Redirect Tx from the chain while it runs (INV-0001-21 of bisq-musig, `warning-path.md` rule 16). The taker's Warning Tx spends the whole DepositTx output into its escrow (both deposits and the trade amount), and the Redirect Tx sends that escrow to the burningman receivers. So also with an answering daemon the maker's own deposit (and, as seller, its trade amount) goes to the burningman receivers, and there is no return path for a trader in this build (ADR-0006 D9 and open points 5 and 6, `warning-path.md` rule 18). Only a maker whose daemon stays offline for the whole claim window loses the whole escrow to the taker's Claim Tx, as any peer which is offline on the Warning path. Why it is not removed now: the maker would move on without the taker's account data and deposit PSBT, which changes the states of the maker and needs its own decision. What would remove it: the maker moves to `DEPOSIT_TX_CONFIRMED` on its own confirmation, as the taker does (rule 8). Who decides: the developers, with ADR-0005.
- **A maker which stops right after its confirmation sent its data loses the taker's message for good.** The maker applies the taker's message and its queued confirmation in one task, and the confirmation sends the maker's account data in that task (rule 8a). The trade store is written asynchronously after the task, so after the send, and up to about 1 s later when another write ran shortly before (`store-write-results.md`, "Writes without drop"). A maker which stops in that window restarts in `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX`, while the taker holds the maker's data and therefore sends no copy (rule 8c). The maker is then stranded as in the residual "A maker whose taker publishes but withholds its message has no exit", and a buyer taker can pay. A copy which arrives after the confirmation makes this order the usual one, so the window is part of the copy's path. Why it is not removed now: the maker would have to complete a write before it sends its data, as the deposit signing marker does, which changes the maker's confirmation step and its latency for every trade. What would remove it: the maker moves to `DEPOSIT_TX_CONFIRMED` on its own confirmation, which gives it its own exits, or a completed write before the maker's send. Who decides: the developers, with ADR-0005.
- **A maker whose trade is closed drops the taker's late account data.** A maker takes the taker's message in its setup and in the two Warning states (rule 8b). One which arrives in a final state is dropped, and one which waits in the queue when musigd closed the trade is cleared with the final state (`MuSigAccountPayloadExchangeTest.theTakersMessageAfterTheMakersTradeClosedOnTheWarningPathIsNotStored`, `MuSigTradeServiceTest.aResumeAtWhichTheDaemonClosedTheTradeOfAMakerOnTheWarningPathStoresNoAccountData`). Messages have no order against the chain, so it needs no withholding taker: the mailbox keeps a message for 10 days, and the maker can be offline over the whole Warning path. The maker then holds no account data of the taker and cannot answer a payment details request ("A taker does not answer a mediator while the maker's account data is missing"; the same holds for the maker). No funds depend on it: there is no return path for a trader in this build (ADR-0006 D9 and open points 5 and 6, `warning-path.md` rule 18). Why it is not removed now: a store in a final state needs a way around the `Fsm`, which drops every event there, and the removal of the account data of a final trade (rule 13g of `closed-trades.md`) would have to cover data which arrives after it. Deferred until an arbitration path returns Redirect funds, or a run or a test shows the message arriving in a final state of a trade which the user has not closed. Who decides: the developers, with the dispute specifications.
- **A maker which first gets the message on the Warning path keeps its offer.** The setup removes the maker's offer with the taker's message when `closeMyOfferWhenTaken` is on. The handler of the Warning states does not (rule 8b), so the offer stays listed until the maker removes it. The setting is the maker's decision to remove a taken offer, so this is a gap and no choice. Why it is not removed now: the handler only stores data which the contract checks, and the removal in the setup rests on an unchecked message, which is open itself (residual "The unchecked message still removes the maker's offer"); both are decided together. What would remove it: the removal in the handler of the Warning states as well. Who decides: the developers, with the offer specifications.
- **A restricted maker on the Warning path drops the taker's account data.** A trading restriction (a halt or a minimum version) drops the taker's message which arrives while the maker is in a Warning state (rule 8b). The taker's next copy after the lift delivers it (rule 8c), at most 12 hours and one block later while the taker runs; until then the maker cannot answer a payment details request and does not send its own data. The same message which waits in the queue from before is applied after the lift. No funds depend on it: there is no return path for a trader in this build (`warning-path.md` rule 18). Why it is not removed now: a restriction drops every trade message of the maker, also before the Warning path, so an exception for this one message is part of the rules of the restriction (`trade-restrictions.md`). What would remove the wait: a restriction which holds trade messages instead of dropping them. Who decides: the developers, with the trade restriction specifications.
- **A restricted taker before its own confirmation drops the maker's account data.** The maker sends its data at its own confirmation, and the taker's daemon can see that block later than the maker's. A taker under a trading restriction which is still in `TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX` drops the message (rule 8a), because there the message moves the state and applies the queued events, which the restriction holds back. The maker sends one more copy at a resume of the same run which has not used its copy, or at its next run with a confirmed snapshot. The taker's copies of its own message (rule 8c) do not help here, as the maker past its confirmation drops them as a processed type. Until then the taker cannot pay or confirm the receipt (rule 9); with the maker as buyer, the buyer can pay and the seller taker waits in `SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE`, with the escrow locked and the receipt refused. No funds are released wrongly. Why it is not removed now: storing the data without the state move would need a transition which stores the data in that state and leaves the state to the taker's own confirmation; that changes the early transition of rule 8 for every taker, not only a restricted one. What would remove it: that transition. Who decides: the developers, with ADR-0005.
- **A taker whose maker never sends its account data has only its own Warning exit.** The confirmation moves the taker to `DEPOSIT_TX_CONFIRMED` (rule 8), and the deposit timeout no longer applies (rule 13). Without the maker's data the taker cannot pay or confirm the receipt (rule 9). The payment steps point the taker to the mediation first, but a custom payout needs the maker's signature. The Warning path is slow and not a refund. The taker's Warning Tx is valid from block h_D + W, where h_D is the block of the DepositTx and W the warning lock (1440 blocks on mainnet, about 10 days). If the maker's musigd runs, it answers the confirmed Warning Tx with its Redirect Tx (INV-0001-21 of bisq-musig), which sends the escrow of the Warning Tx (both deposits and the trade amount) to the burningman receivers, and there is no return path for a trader in this build (ADR-0006 D9 and open points 5 and 6, `warning-path.md` rule 18). This is the path against a maker who is present and withholds its data on purpose. Only if the maker's daemon does not answer does the taker's Claim Tx become valid, from the block of the Warning Tx + C (C is 1440 blocks on mainnet), so about 20 days after the DepositTx at the earliest. The taker pays the fees of the Warning Tx and the Claim Tx. Why it is not removed now: the data is the maker's to send, and no rule can make an absent peer send it. What would remove it: none in bisq2; a shorter path out than the Warning Tx is a protocol change of bisq-musig. Who decides: the developers, with ADR-0005.
- **A taker does not answer a mediator while the maker's account data is missing.** The trader answers a payment details request of the mediator or the arbitrator only when both account payloads are present (`MuSigTradeDisputeService.processDisputeCasePaymentDetailsRequest`). A request which arrives before the maker's data is logged and dropped. It is not kept, so the later arrival of the data answers nothing: the mediator or the arbitrator has to ask again (`requestPaymentDetails` sends one request). The taker takes the data in every open state from `DEPOSIT_TX_CONFIRMED` on (rule 8), so a new request after its arrival is answered with both payloads. Until then the case gets no payment details from the taker, not even its own. This holds for any missing account data, not only for this case. Why it is not removed now: whether a request waits for the data or is answered with the own data alone is a rule of the dispute flow, not of the deposit confirmation. What would remove it: the trader keeps the request until the data arrives and answers it then, or answers with its own data alone; the maker can also answer with both. Who decides: the developers, with the dispute specifications.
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
