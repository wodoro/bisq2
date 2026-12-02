# Queued trade messages

This specification defines how a node keeps a trade message which the protocol of an existing trade cannot process
yet. It applies to Bisq Easy and to MuSig. The terms are those of [Sender of a trade message](trade-message-sender.md).

## Terms

- An event is an input of the protocol of a trade. It is either a trade message of the trade peer or a local event.
  A local event comes from the node itself, for example an action of the user, a confirmation of a Bitcoin
  transaction, or a timeout.
- The event queue of a trade holds the events which the protocol did not process yet: the protocol has a transition
  for the type of the event, but not from the current state of the trade.
- A queued trade message is a trade message in the event queue of a trade.

## Background

The mailbox of the network does not keep the order of messages (see
[Pending trade messages](pending-trade-messages.md)). So a trade message can arrive while the trade is in a state from
which its protocol has no transition for the message. The protocol then keeps the message in the event queue. After
each change of the state, it applies the queued events again to the new state. When the trade reaches a final state,
the protocol clears the event queue.

Example: the seller as maker has sent its payment account data and waits for the Bitcoin address of the buyer. The
buyer receives the account data, pays, and sends the confirmation that it sent the fiat payment. If this confirmation
arrives before the Bitcoin address, the protocol of the seller queues it. When the Bitcoin address arrives, the
protocol processes the address and then the queued confirmation.

[Pending trade messages](pending-trade-messages.md) are different: their trade has no protocol yet, so the trade
service keeps them. Queued trade messages belong to a trade which has a protocol, and this protocol keeps them.

## Rules

1. The node persists the queued trade messages of a trade together with the trade. When the node loads the trade, the
   event queue of the trade contains these messages again. The node also persists the recorded types of the trade
   (rule 6), so the protocol does not queue an event of a recorded type after a restart either. A write which stores a
   recorded type also stores the state which the event of that type produced, or a later state. A write which stores
   the event queue without an event which the protocol applied also stores the state which the event produced, or a
   later state.
2. When the node loads a trade, it skips a queued trade message which it cannot parse. It keeps the trade and the
   other queued trade messages of the trade (rule 4 of [Validation at parsing](../network/validation-at-parsing.md)).
   When the node writes a trade, it skips a queued trade message which it cannot serialize. It logs the type of the
   message and the stack trace of the cause, without the message of the cause.
3. At startup, the trade service applies the queued events of each stored trade once, after it knows the trade
   restrictions of the stored alerts. The protocol processes a queued event which has a transition from the current
   state of the trade, as it does after a change of the state. The other events stay in the event queue.
4. During a halt of trading, or when the version of the node is below the minimum version for trading, the trade
   service does not apply the queued events at startup. They stay in the event queue. When the restriction ends, the
   trade service applies the queued events of each trade once, as in rule 3. The MuSig trade service does it with the
   resume of its open trades, which also runs at the end of a restriction (rule 14 of
   [Step failures](mu-sig/step-failures.md)). Both trade services check the restrictions again under the lock of the
   protocol, right before the protocol applies them, so a restriction which began in the meantime keeps them in the
   event queue until it ends. Status of the next sentence: Proposed (needs maintainer ratification). Bisq Easy: when a
   restriction ends, the trade service first removes the queued trade messages of each trade whose peer is banned,
   under the lock of the protocol, as it drops a new message of a banned sender on arrival; the MuSig rule for a
   banned sender is rule 4b. The queue runs at startup and after a user event do not check the ban yet.

   Rule 4a. Status: Proposed (needs maintainer ratification). MuSig: a restricted node also adds a new trade message
   of a committed trade to the event queue, as a held message, and leaves the message there until the restriction
   ends ([Trade restrictions](trade-restrictions.md) rule 1a). The held message counts as a queued trade message for
   rule 6: one per type, the first one stays. The protocol checks every apply path of a trade message under its lock:
   the task of a new message, the run of the queue after a change of the state (also one which a confirmation of the
   DepositTx causes), a deferred step, a pending message which a dispute message or the creation of the protocol
   applies, and a resume. A store-only message is applied, a report is dropped, and every other message stays in the
   queue.

   Rule 4b. Status: Proposed (needs maintainer ratification). MuSig: the trade service ignores a trade message whose
   sender is banned at its arrival, unless the message comes from the trade peer of a committed trade which has a
   protocol. So a message for an unknown or closed trade, a message to a trade before its commit point and a message
   of another sender are ignored, and a banned user cannot fill the pending messages. A message of the banned trade
   peer of a committed trade goes to the protocol. The protocol reads the ban of the sender at the point of rule 4a,
   each time it would apply a trade message, because the ban can also begin while the message waits in the task of
   the trade or in the queue. It does not apply a message of a banned sender, also not by a store-only handler. A new
   message of a banned sender to a committed trade goes to the queue as in rule 4a (one per type, the first one stays,
   persisted); a queued one stays. Three kinds of messages
   are exempt, because a step of the node already started for them and the committed trade needs it for its exit: the
   message C or D whose deposit signing marker the node wrote, the message whose kept step the record of a daemon
   problem names ([Step failures](mu-sig/step-failures.md)), and a message whose step ran and which waits behind an
   acceptance in doubt without a record of its own (step failures rule 8a). The protocol remembers the last kind in
   memory only. Named residual: after a restart of the app such a message waits for the end of the ban, as the
   restart forgets that its step ran; a persisted mark would change the stored trade. When the ban of a user ends, the MuSig trade service resumes
   its open trades whose peer is that user and whose event queue holds a message, as at the end of a restriction, so
   a held message runs. The end of the ban of another user resumes no trade. When the whole ban set is cleared, the
   service resumes every open trade whose event queue holds a message; the protocol reads the ban again for each
   message, so a message of a peer who is still banned stays queued. While trading is restricted, the end of the
   restriction resumes the trades instead. A new message of a banned sender to a trade before the commit point is
   dropped; a queued one stays until the ban ends or the setup expires.

5. A queued event whose handler fails at startup makes the trade fail, and the protocol reports the failure to the
   trade peer, as for a new message. When the queued events of one trade fail at startup in another way, the node logs
   the failure and continues with the next trade. The start of the trade service does not fail, as for the items of
   [Startup replay](../network/startup-replay.md).
6. The protocol records the type of each event which changes the state of the trade. It drops a later event of a
   recorded type which it cannot process yet. The event queue of a trade holds at most one event of each type, also
   of a type for which the protocol has an internal transition, a transition which processes the event without a
   change of the state. When the queue holds an event of the type, the protocol drops a later event of the same type
   which it cannot process yet. The first event stays in the queue. For the MuSig types with an internal transition
   (`MuSigCustomPayoutPsbtMessage`, `MuSigMediationResultRejectionMessage`, `PaymentReceivedMessage_F` of the buyer
   and `CooperativeClosureMessage_G` of the seller on the Warning path, the maker's late
   `SendAccountPayloadMessage` at the taker from `DEPOSIT_TX_CONFIRMED` on, and the taker's late
   `SendAccountPayloadAndDepositTxMessage` at the maker from `DEPOSIT_TX_CONFIRMED` on): Proposed (needs maintainer
   ratification).
   The bound holds for an event which the failure policy of a MuSig trade keeps as well ([Step failures](mu-sig/step-failures.md) rule 8), at each commit position. When the policy decides RETRY, RECONCILE or ALERT for an event which is not queued itself while another event of its type is queued, the protocol drops the new event, with no daemon problem and no change of the timer. The first event stays queued; the write-ahead below is the one exception. The record and the timer stay as they are: they can be those of the first event, or those of another kept step which took the one record of the trade (limitation "Kept events of a MuSig trade"). A run of the queue which finds a copy of its type in flight or waiting runs the first event after it (rule 25 of Step failures), so a dropped copy does not cost the first event its retry. An event which is queued itself stays kept. A failure which fails the trade or refuses the event does so first, also with another event of the type in the queue. A new event whose step succeeds is applied. The bound holds for local events as well, where it changes nothing today. Two events of a local type are equal, so the queue holds one of them. The one exception among the local events which can be kept is the peer's error report at the marker (`MuSigPeerErrorReportAfterMarkerEvent`), which has content. A failure which would keep it can only come after its handler recorded the report, and the handler does nothing for a later report, so a second one is never kept. `FsmErrorEvent` has content as well, but a failure of it is never kept. Proposed (needs maintainer ratification).
   The owner of a protocol can also put the event of a running handler into the queue, as a write-ahead before an
   effect which a restart must not lose (`Fsm.replaceQueuedEvents`). It removes the other queued events of the type, so
   the queue still holds one event of the type. This is the one exception to "the first event stays in the queue": the
   event which the handler acts on takes its place. Only the MuSig maker does this, for its message C when it sets the
   marker (rule 24a of [Step failures](mu-sig/step-failures.md)). Proposed (needs maintainer ratification).
7. When an event changes the state of the trade, the protocol removes the other queued events of the same type.
8. When a trade reaches a final state, the protocol removes the queued events of the trade. When the user closes a
   trade, the trade service removes them too, also when the trade did not reach a final state.
9. A committed MuSig trade, which is one from the write-ahead marker on ([Step failures](mu-sig/step-failures.md)), drops a trade message of the peer whose type no state of its role takes: the transition table of the role has no transition for the type. The drop comes before the state machine. The trade keeps its state, records no daemon problem and reports nothing to the peer. The drop removes the queued messages of the type as well, and it ends a daemon problem record which names the type; both come from an earlier build. The protocol writes the store only when the drop changed something. A message whose type another state of the role takes still waits (rule 6). Before the marker a message without a transition fails the setup, as a failed check does. The marker counts from the moment at which it is set, so a message which arrives during its write is dropped, also when the write fails and takes the marker back (rule 1 of Step failures). The setup then goes on as if the message had not arrived; the message had no effect to lose. A message which arrives while a daemon step of the trade is in flight is dropped in the same way. A local event without a transition still raises the alert of Step failures, as it is a fault of the own node. Proposed (needs maintainer ratification).

## Reasons

- Rule 1: when the node decrypted a mailbox message, it removes the message from the network, and it acknowledges a
  message which requests an acknowledgement. The node keeps the processed messages only in memory (see
  [Startup replay](../network/startup-replay.md) and
  [Processed confidential messages](../network/processed-confidential-messages.md)). The sender does not send the
  message again. Before rule 1, a restart of the node lost the queued trade messages, and the trade waited without end
  for a message which it had received. In the example above, the seller never learned that the buyer had sent the fiat
  payment.
- Rule 1, recorded types: the network can deliver a copy of a processed message after a restart, for example the
  second copy of a mailbox message. Before the node persisted the recorded types, a restart lost them. The protocol
  then queued such a copy, and the node persisted it with the trade until the trade reached a final state. The
  protocol sets the new state before it records the type, and a write reads the recorded types before the state. So a
  stored type always comes with the state which its event produced, or a later state. In the other order, a write could
  store a type without that state. After a restart, the protocol would then drop a copy of the message which it cannot
  process yet, although the trade still needs the message.
- Rule 1, applied event: the protocol sets the new state before it removes the applied event from the event queue,
  and a write reads the event queue first, then the recorded types, then the state, and the other data of the trade
  after them. A write which no longer contains the event therefore contains the new state or a later one. In the other
  order, a write could store the state before the event and a queue without the event. After a crash the trade then
  waited for an event which it had received, and its peer does not send it again. Unless the new state is final, the
  protocol also records the type before it removes the event, so a write which no longer holds a queued event
  contains its type. In the other order, a write could miss both, and after a restart a copy of the message would be
  queued again instead of ignored (rule 6). This relies on the happens-before of the concurrent sets of the queue and
  the recorded types. A message which the protocol applies directly is not in the queue unless its owner wrote it ahead (rule 6), so this rule does not
  cover it; see "State and event queue of one write".
  Decided on the MuSig feature branch for both protocols, as step 1 of `trade-store-nonatomic-snapshots`
  in bisq2#5126 proposes; pending upstream ratification. What it does not cover is in "State and event queue of one
  write" in the known limitations.
- Rule 2: a later version can add an integrity rule which a persisted message breaks (rule 3 of
  [Validation at parsing](../network/validation-at-parsing.md)). If such a message made the trade fail at parsing, the
  trade store would skip the whole trade, and the next write of the store would remove the trade from the disk. The
  same holds for a write: the Bisq Easy trade store leaves out a trade which it cannot serialize, and a MuSig trade
  store fails its whole write. A message which the node parsed can be serialized, so the skip at a write is a
  protection only. The message of a cause can contain data of the trade, so the log leaves it out.
- Rule 3: when the protocol has finished an event, no queued event has a transition from the current state, because
  the protocol applies the queued events after each change of the state. A stored trade can still have such an event,
  in two cases. First, the node writes the store in another thread than the protocol. A write can contain the new
  state of a trade and still the queued event which the protocol processes next. If the node stops before the next
  write, the store keeps this combination. Second, a later version can add a transition from the stored state. In both
  cases, the event would otherwise wait for a change of the state which only the event itself causes. A write can
  also contain the old state with the event which the protocol processes and data which its handler already changed;
  rule 3 then applies the event again (see "State and event queue of one write" in the known limitations).
- Rule 4: the queued trade messages come from the trade peer. The security managers halt trading, or require a
  minimum version for trading, to stop the handlers of the protocol. The node does not process a new trade message
  during such a restriction (see "Same restrictions as a new message" in
  [Startup replay](../network/startup-replay.md)), so it does not process a queued one either.
- Rules 4a and 4b, check at each apply: a message can wait for the trade (in the task of the trade, or in the queue)
  while a restriction or a ban begins or ends. A check only at the arrival would apply a message under a restriction
  which began meanwhile, and a check only at the run of the queue would miss the task of a new message. The check
  under the lock of the protocol sees the restriction and the ban as they are when the message would run.
- Rule 4b, at the arrival: a ban can be mistaken, and the peer does not send most messages again. If the ban dropped a message of the trade peer of a committed trade at its arrival, a mistaken ban which covers the arrival of the buyer's payment message E would leave the seller without the message which it confirms, while the same message a moment before the ban would be held. So the arrival and the apply decide the same way. Messages which no committed trade of the sender takes are still dropped at the arrival, so a banned user cannot fill the pending messages with made-up trade IDs, and a held message is bounded by rule 6.
- Rule 4b, exemptions: a ban can be hostile or mistaken. If a ban stopped the message whose deposit signature or
  daemon step the node already started, the ban would decide whether a committed trade keeps its cooperative exit.
- Rule 4, end of a restriction: after the restriction, the node processes new trade messages again. Without the step
  at the end, a queued event with a transition from the stored state would wait for a change of the state which only
  the event itself causes, or for the next start without a restriction (see rule 3).
- Rule 5: one stored trade must not stop the start of the node or the other trades.
- Rule 6: the protocol records the type of each event which changed the state, and it does not queue an event of a
  recorded type. The protocols use a type with only state-changing transitions for at most one change of the state:
  such a type has several transitions only in alternative paths of the protocol. So only one queued event of the type
  can be applied. The trade peer can send copies of a message with other message IDs or other content. Without rule 6,
  the copies would grow the event queue without limit. Rule 1 would persist them, every write of the store would
  contain them, and every start would apply them again. The protocol keeps the first event. It has no reason to
  prefer a later one: a peer which sends two different messages for one step does not follow the protocol. A message
  which the network delivered twice has the same message ID, so it is one event.
- Rule 6, types with an internal transition: an internal transition does not record its type, so before this rule
  the peer could grow the queue with copies of such a message. The first event is enough for each such type of the
  MuSig protocols. The handlers accept the first valid value: `MuSigCustomPayoutPsbtMessageHandler` ignores a PSBT
  which conflicts with the first accepted one, `MuSigMediationResultRejectionMessageHandler` sets a flag once, and
  the key share of a late `PaymentReceivedMessage_F` or `CooperativeClosureMessage_G` on the Warning path is one
  value for each trade. The taker's handler of the maker's late account data
  (`SendAccountPayloadMessage_AfterDepositConfirmationHandler`, rule 8 of
  [Deposit confirmation](mu-sig/deposit-confirmation.md)) checks the data against the salted hash in the contract
  and keeps the first valid data. So does the maker's handler of the taker's late account data
  (`SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler`, rule 8b there). The mediation result which they are checked against cannot change once it is set
  (`MuSigTradeDisputeService`). All queued copies of a type are applied in the same state and with the same data of
  the trade, so a later copy gives a peer which follows the protocol no other result. Only the trade peer can send
  these messages, and it can withhold them anyway, so a dropped later copy gives it no new capability. The local
  events with an internal transition (`MediationResultRejectedEvent`, `PaymentReceiptConfirmedEvent`,
  `PublishOwnWarningTxEvent`) come from the node itself, and a second one while the first waits asks for nothing
  new. Only a development build of MuSig before this rule can store several events of one type, as MuSig is not
  released and Bisq Easy has no internal transition. Such a queue still loads, and the protocol applies and removes
  each of the events once. The late `CooperativeClosureMessage_G` is a daemon step, of which the protocol defers one
  at a time, so it applies one copy at each replay of the queue (`MuSigQueuedEventBoundTest`).
- Rule 6, kept events: a kept event is added to the queue by the failure and not by the missing transition, and without this part of the rule each copy under another message ID added one persisted entry while musigd fails. The first event wins for the same reason as above, and because with the last one winning after a failure the peer could take back what it already sent: message F holds the key share which closes the trade, and a later copy with other content, whose step fails as well, would replace it. A first event which can never succeed does not block a copy whose step succeeds when it arrives: the copy is applied, and its change of the state removes the first one (rule 7). The late F and G on the Warning path change no state: the copy is applied and ends the problem record of its type, and the first one stays queued without a record. Each run of the queue hands it to musigd again, until its step succeeds or the trade ends; when musigd refuses it for good, its alert comes back, although musigd holds the key share of the copy (`MuSigKeptEventBoundTest`). A valid copy whose step fails at its one run is dropped, also when the first event is alerted and runs no more by itself, as its peer does not send the message again. The trade then goes on without the message: without F the buyer closes by the seller's Swap Tx, without G the seller closes by the close timeout, and without E the mediation or the Warning path is left. A setup without B, C or D is left to its limits ("Time limits" in the limitation "Kept events of a MuSig trade"). Only a peer which sent two different messages of the type gets there, and that peer could withhold the valid one anyway. An event which is queued itself stays kept, because the trade service retries the step of the record: with several stored copies of an earlier build, dropping the copy which failed would leave the other ones without a record and a timer until the next resume.
- Rule 6, write-ahead: without it a message which the protocol applies directly is not in the queue, so a crash while its
  handler runs loses it. The first event of the type does not stay here: an earlier one which waits is not the one
  which the handler acts on, and a restart would apply it instead. The peer takes back nothing by it: nothing was signed
  for the earlier message C, as a completed write of the marker comes before `SignDepositTx`, and from the marker on
  another message C than the queued one is refused. The event is added before the other ones are removed, as a write in
  another thread copies the queue without a lock.
- Rule 7: the protocol does not queue an event of a recorded type (rule 6). A queued event of a recorded type is still
  possible when a new event of its type changes the state before the protocol applies the queued events, for example
  at startup before rule 3. Without rule 7, the queue would keep that event until the trade reaches a final state or
  the user closes the trade.
- Rule 8: a trade in a final state ignores every event, and a closed trade has no protocol. So such a trade can never
  apply a queued event. A queued trade message can carry private data of the trade peer, for example the payment
  account data. Without rule 8, the store would keep such a message, although it serves no purpose. The user can close
  a trade which did not reach a final state, so the final state alone does not cover the closed trades.
- Rule 9: no state of the trade can ever apply such a message, so it must not wait. Without rule 9 the missing transition is a failure of the state machine, which the failure policy of Step failures answers with ALERT from the marker on. The alert takes the one daemon problem record of the trade and cancels the timer of a kept step, so the peer chose when a kept step lost its record and its retry. Each message ID also added one stored event, and each run of the queue raised one alert for each of them. The drop gives the peer no new capability, as it can withhold the message anyway. An honest peer of this version sends no such message.
- Rule 9, the record of the type: only the completion of a step removes its record, and such a message never completes. The record would keep the alert and would keep the resume from reading the daemon's trade status (rule 13 of Step failures), for a message which nobody can act on.
- Rule 9, before the marker: no deposit signature exists, so a setup which fails costs no funds and tells both traders at once that the peer does not follow the protocol.

## Compatibility

- The queued trade messages are a new field of the persisted trade: `queuedTradeMessages`, number 33 of the message
  `Trade` in `trade.proto`. The number is higher than every number which the message `Trade` used in the last
  release.
- Number 32 is reserved. Up to version 2.1.7 it was `submarineTrade`, a case of the `oneof message` of `Trade`. A node
  of such a version would read queued trade messages under number 32 as that case, and its next write of the store
  would lose the trade.
- A store of an earlier version has no queued trade messages. This version loads its trades with an empty event queue,
  as before.
- An earlier version which loads a store of this version ignores the field. It loses the queued trade messages, as it
  did before.
- The recorded types are a new field of the persisted trade: `processedEventTypes`, number 34 of the message `Trade`
  in `trade.proto`. The field holds the class names of the events. A store of an earlier version has no recorded
  types, so after the update the protocol can queue a copy of a message which it processed before, as before. An
  earlier version which loads a store of this version ignores the field.
- A stored name of a class which a later version renames or moves matches no event. For such a type, the protocol can
  then queue a copy of a processed message, as before. So a rename or move of an event class needs a migration of the
  stored names of field 34 to keep rule 1 for the stored trades.
- The rules change no network message.
- The one-event-per-type rule of rule 6 for the types with an internal transition changes no network message and no
  stored field.
- The bound of rule 6 for the kept events changes no network message and no stored field. A stored trade with several kept events of one type, which only a development build before the bound can have, loads as before. Its copies stay queued until one of them is applied (rule 7), one is refused or the trade reaches a final state (rule 8).
- Rule 9 changes no network message and no stored field. A stored trade with messages or a record which rule 9 ends loads as before. The first run of the queue, at a resume or after a change of the state, ends the messages, and with them a record of their type. A record without a queued message of its type (the stored message could not be read, rule 2) stays until a new message of the type arrives.
- A later version which gives a role a new type of message must change `MuSigProtocol.VERSION` and send the type only in trades of the new version, or accept that a committed trade at an earlier version drops the message: the sender gets no report of it. The new version alone stops only new trades between the two versions, as only the setup messages A to D are checked against the version which the trade pinned (rule 21 of [Activation](mu-sig/activation.md)), and not the later messages of an open trade.

## Known limitations

- **Local events.** The node does not persist the local events of the event queue. A restart loses a local event which
  waits in the queue for a state with its transition, or which a failed step kept for its retry.
  - Why it remains: a local event is the intent of the node at one moment: a click of the user, a timer or a status of
    the chain. A stored click would run after the restart without a new confirmation, against a trade and a chain
    which moved on. A trade message is different, as the peer does not send it again. So the safe failure of a local
    event is that it is lost and comes back by its source, not that it runs again unseen. A persisted form is not
    planned (decided on the MuSig feature branch, pending upstream ratification).
  - MuSig: each local event type of the four MuSig protocols has a way back after a restart, which
    `MuSigLocalEventRecoveryTest` checks against the transition tables. A new local event type fails the test until it
    is classified:
    - The user offers it again (user guarded): `PaymentInitiatedEvent`, `PaymentReceiptConfirmedEvent`,
      `MediationResultAcceptedEvent`, `MediationResultRejectedEvent` and `PublishOwnWarningTxEvent`. Their state and
      their data stay, so the UI offers the action again ([step failures](mu-sig/step-failures.md), "A user event that
      failed is not stored"). The protocol itself replays a custom payout signature which musigd made and the trade did
      not store, and submits a decided own Warning Tx again in `OWN_WARNING_TX_POSTED`.
    - The protocol or the resume derives it again (re-derived): `PublishDepositTxEvent` and
      `CustomPayoutFinalizationEvent` (the automatic step of `MuSigProtocol.continueTrade`), `DepositTxConfirmedEvent`
      (the chain status stream which the resume opens, [deposit confirmation](mu-sig/deposit-confirmation.md) rule 4),
      and `CustomPayoutClosedEvent` and the seven Warning path events (the closure of the daemon's trade status, rule
      13 of step failures).
      A kept take offer step of the taker (`MuSigTakeOfferEvent`) is re-derived from the stored trade: the trade
      stays in `INIT` with the problem of that step, and `MuSigProtocol.fireAutomaticStep` fires the step again. It
      runs through the checks of a kept step (trade restrictions, a ready daemon, the synced wallet, and the end of an
      expired setup, [step failures](mu-sig/step-failures.md) rules 5 and 16). The step creates the key shares
      (`InitTrade`) and sends message A, as a retry in a running node does. A stored taker trade in `INIT` without
      that problem fires no step, as only the user takes an offer; the start of the trade service ends it
      ([pending setups](mu-sig-pending-setups.md) rule 7).
    - The trade service arms its timer again for a stored trade (timer restored): `BuyersCloseTradeTimeoutEvent` and
      `SellersCloseTradeTimeoutEvent`.
    - It does not wait for a transition where it arises: `FsmErrorEvent` and `MuSigPeerErrorReportAfterMarkerEvent`.
      Each has a transition from every state in which it arises. The second is built at handle time from the stored peer message
      `MuSigReportErrorMessage`. `FsmErrorEvent` is a local event which is never kept. The report is a local event
      which can be kept: an exception of its handler after its checks, for example while it sends the trade log message,
      keeps it (rule 6). A kept report has no transition once its trade passes the commit point. It then stays in the
      queue, in memory only, until the trade is final or the app restarts. The trade has recorded the report by then, so
      nothing is lost.
  - Bisq Easy: the local events of the four Bisq Easy protocols are not inventoried yet. Refusing a user action whose
    state has no transition, instead of queuing it, is planned as a later change. The
    other Bisq Easy local events (reject, cancel, Bitcoin confirmed) depend on the table changes of bisq2#5227.
  - Who decides: the developers.
- **Redaction of trade data.** The Bisq Easy trade service redacts the payment account data of a trade some days after
  the trade, as the setting for the redaction of trade data defines; for a trade which never completed, 45 to 90 days
  after the take offer. The same pass removes a queued `BisqEasyAccountDataMessage` of an open trade past that date,
  because it holds the payment account data of the trade peer, and writes the store without drop. It keeps the other
  queued messages: they hold no payment account data, and a queued reject or cancel message can still end the trade.
  The pass counts only a real change, so it writes the store only when it redacted data or removed a message. Decided
  on the MuSig feature branch, pending upstream ratification. The limitation is what stays on disk
  before that date:
  - Why it remains: until the date an open trade can still continue and need the message. A trade which continues
    after the date cannot apply the removed message.
  - MuSig: a MuSig trade which is not final keeps its queued trade messages and its payment account data for as long as it is not final, also after the date for the redaction: its funds stay in the 2-of-2 output of the DepositTx until a close, and a queued message of the peer can be the step which closes the trade. The MuSig trade service removes the payment account data of both traders and all queued trade messages of a final trade which the user has not closed, after the date, when the trade is not disputed and not dispute evidence, and writes the store without drop only when it removed something (rule 13g of [closed trades](mu-sig/closed-trades.md)). For a cooperative, forced or custom closure, which musigd can still replace, it does so only after a closure read in the same trade task that is a positive report: `LIVE`, a `TradeClosed:Cooperative`, `Forced` or `Custom` state, no error state and `warningObligationsEnded` true, so a Swap Tx, a Custom Payout Tx or a sweep of a payout is final. A cooperative trade whose payouts are both unspent is therefore not redacted by the pass. Every other read keeps the data (fail closed). A final trade applies no queued message (`Fsm.handle`), so the removal changes no step; rule 8 already removes the queue when a trade reaches a final state, so the pass removes only what a stored trade still holds, for example one of an earlier build. Decided on the MuSig feature branch, pending upstream ratification.
  - What would remove it: encrypted payment account data in the store, or a rule which removes the message earlier
    together with a way to send the account data again.
  - Who decides: the developers.
- **Message during the close of a trade.** The trade service removes the protocol of a trade and then the queued
  events (rule 8). A thread which handles a message of the trade can have found the protocol before. If the trade is
  not in a final state and the protocol has no transition for the message, the protocol queues the message again, and
  the closed trade keeps it. A message with a transition can change the state of the closed trade.
  - Why it remains: the developers decided on 2026-10-21 not to handle this case. The desktop app offers the close
    only for a trade in a final state, and the state machine ignores every event in a final state. Only the REST call
    `CLOSE_TRADE` closes a trade in another state, and then the message must arrive at the moment of the close. The
    state machine changes only by its transitions. A state outside of the transitions, for example a mark for a
    closed state machine, would weaken that design for a case which is not realistic.
  - What would remove it: the trade service closes only a trade in a final state. Then the state machine ignores such
    a message already.
  - Who decides: the developers.
- **State and event queue of one write.** The node writes a trade in another thread than the protocol, without a
  lock. The write order of rule 1 keeps an applied event from being lost, and it leaves four combinations:
  - The new state with the applied trade message still in the event queue, with or without its type recorded, when
    the write read the queue before the removal and the state after the change. After a restart this message is
    stale; it is not applied again from the stored state, and with its type recorded a copy of the message is not
    queued again. It stays inert because no state which the trade can reach from the
    target of a state-changing transition of a trade message, the target included, has a transition for the type of
    the message, and the final state removes it. A table test over the four Bisq Easy and the four MuSig protocols
    (`QueuedTradeMessageTableTest`) checks this rule; a new transition which breaks it fails the test. Two exceptions
    are decided, the late account data of each MuSig trader. The taker takes the maker's `SendAccountPayloadMessage` before the confirmation with a change
    of the state, and from `DEPOSIT_TX_CONFIRMED` on with an internal transition (rule 8 of
    [Deposit confirmation](mu-sig/deposit-confirmation.md)). The maker takes the taker's `SendAccountPayloadAndDepositTxMessage` in its setup with a change of the state, and from `DEPOSIT_TX_CONFIRMED` on with an internal transition (rule 8b there). A stale copy is applied again there, and its handler
    keeps the stored data, or stores it when the write did not hold it. So the copy changes nothing that the first
    message did not change; the maker's copy stores the account data and nothing else of the message. The table test allows each type only in the tables of its receiver and only with that handler. Proposed (needs
    maintainer ratification).
  - The new state without the type of a trade message which the protocol applied directly, without queueing it, when
    the write ran while the observers of the new state ran: the protocol sets the state, which runs its observers on
    the same thread, before it records the type. After a restart a copy of the message, for example a resend by the
    peer, is queued instead of ignored, and every write stores it until the final state. It stays inert by the same
    table rule as the first case, so nothing is applied again and nothing is lost. Recording the type before the
    state is not an option: a write could then store the type with the old state, and after a restart the protocol
    would drop a copy of the message which the trade still needs (rule 1, recorded types).
  - The state before the event with the event still queued and with data which its handler already changed. After a
    restart the protocol applies the event again from the stored state (rule 3), as before rule 1.
  - The state with data of the trade parties from before or after the handler. The state and the party fields are
    plain fields, so on weak memory models, such as arm64, the order of these reads is best effort.
  - Why it remains: one consistent copy of the state, the event queue and the data of the trade for each write (step
    2 of `trade-store-nonatomic-snapshots` in bisq2#5126) is not planned. It needs either the lock of the protocol on
    the one persistence thread, which writes every store and would then wait for the longest handler of any trade, or
    a second serializer for every trade. The combinations above lose no event and need no new state. One exception is
    named: if a test shows a stored combination which the protocol cannot continue from, that trade is serialized
    under the lock of its protocol for the two writes of MuSig which wait for their result (`persistNow`), the one of
    the deposit signing marker and the one before the taker publishes the DepositTx.
  - What would remove it: one consistent copy for each write, together with `trade-ack-before-durable-apply` of
    bisq2#5126.
  - Who decides: the developers. Decided on the MuSig feature branch, pending upstream
    ratification.
- **Order of the queued events.** The event queue is a set. After a change of the state, the protocol applies the
  queued events in the iteration order of the set, not in the order of their arrival. When two queued events have a
  transition from the same state, the one which the protocol applies first decides the next state.
  - Why it remains: the protocols lay out alternative paths for messages which can arrive in either order, and a peer
    which follows the protocol sends one message for each step. The queue in arrival order of bisq2 PRs #4921 and
    #4931 was not adopted.
  - What would remove it: an event queue in the order of arrival, persisted in that order.
  - Who decides: the developers.
- **Ban of the trade peer in a Bisq Easy trade.** A new trade message of a banned sender is ignored. The Bisq Easy
  node does not check whether the sender of a queued trade message is banned, neither at startup (rule 3) nor when
  the protocol applies the queued events after a change of the state. So a queued message of a trade peer who was
  banned after the message arrived is still applied. A MuSig node applies rule 4b instead.
  - Why it remains: rule 4b is built for MuSig only. A Bisq Easy trade has no commit point and no kept step.
  - What would remove it: rule 4b for Bisq Easy trades.
  - Who decides: the developers.
- **Ban of the trade peer of a MuSig trade.** The ban also stops a held message F or G, which only hands the peer's closing material to musigd, although the reason which exempts a started step (a ban can be hostile or mistaken and must not decide whether a committed trade keeps its exit) applies to them as well ([Trade restrictions](trade-restrictions.md), limitation "A MuSig trade under a halt keeps an open obligation", for what each trader does then). The end of a ban reaches the node only as the removal of the ban: `BannedUserService` keeps its ban set in a cache store and removes a ban only when the network storage reports the removal or the expiry of the last publication of it which a moderator authorized. The node does not compare the cached set with the network storage at a start, so a removal which the node does not see keeps the ban, and a message which the ban holds stays queued until the trade ends. Whether the network storage reports every such removal to `BannedUserService`, also the prune of expired data at the start of the network service, is not traced.
  - Why it remains: whether a message which only delivers the peer's closing material (F, G) should be exempt from the ban is an open question. The comparison of the ban set at a start belongs to the user module.
  - What would remove it: exempting F and G from the ban at apply. For a removal which the node misses: a comparison of the cached ban set with the network storage at the start, in the user module.
  - Who decides: the maintainers.
- **Queued event without a transition.** A later version can remove all transitions of a message type. A store of an
  earlier version can then hold a queued trade message of this type. The state machine treats an event without a
  transition as an error. So when the protocol applies its queued events, at startup or after a change of the state,
  the trade fails, and the protocol reports the failure to the trade peer.
  - Why it remains: the developers decided on 2026-10-20 not to handle this case. A change of a protocol which
    removes the transitions of a message type is very unlikely and rare. The protocol applies the event queue only
    while the trade is not closed, so the case needs an update of the node while such a message waits in an open
    trade. A check for this case where the protocol handles events adds code for little value.
  - What would remove it: the protocol removes a queued event whose type has no transition, and logs its type.
  - Who decides: the developers.
  - A committed MuSig trade departs from this decision: rule 9 drops the message. The decision rests on a case which needs an update of the node while the message waits in an open trade. In MuSig the case is not limited to an update, as the trade peer can send a message of a type without a transition in the role at any time, and the failure would raise the alert of a trade whose funds are locked. The limitation stays for Bisq Easy and for a MuSig trade before the write-ahead marker.
- **Kept events of a MuSig trade.** When the failure policy ([Step failures](mu-sig/step-failures.md)) decides RETRY, RECONCILE or ALERT, the trade keeps its state, and the event stays in the queue, at most one of each type (rule 6). This is not limited to a trade past the commit point. What remains: how long a kept event can stay, the one daemon problem record, a valid copy which is dropped (reason "Rule 6, kept events"), and a copy whose daemon call is in doubt.
  - A peer message or a step of the own node is kept in two cases. A local event without a transition is kept with ALERT as well (rule 9); it is a fault of the own node.
    - A daemon step which is kept with RETRY or RECONCILE, at each commit position: a daemon error with such a decision, a failed write before the call, or a hold for the wallet sync. Past the commit point these are the steps of the messages E, F and G. In a setup these are the steps of message B and D at the taker and C at the maker. The steps of C and D write the write-ahead marker before they sign. What ends the trade then is below ("Time limits"). A copy of message A does not reach the protocol of its trade (`MuSigTradeService.isExistingTrade`).
    - An ALERT of a message which has a transition: a daemon call which musigd refuses for good past the commit point, or a local failure of the handler from the marker on, for example a daemon response which it cannot read. The tests show the refused call in the queue; for the local failure they show the decision only (`MuSigStepFailurePolicyTest`).
  - Daemon calls of copies: a copy of a kept message under another message ID still calls musigd once when it arrives, as it could succeed. A copy which arrives while a step of its type is in flight or waits calls nothing (rule 25 of Step failures). Each run of the queue calls musigd for one event of each type of a daemon step. Each copy which reaches the state machine also causes one write of the trade store, although nothing changed: the state machine writes after every event. The same holds for a silent copy of the late account data in a Warning state.
  - Bound of the stored events: `MuSigSettlementCharacterizationTest` (messages E, F and G), `MuSigSetupWalletSyncTest` (B and C), `MuSigProtocolTest` (D) and `MuSigKeptEventBoundTest` (stored copies).
  - Time limits: none is set for a kept event, but the end of the trade clears it (rule 8).
    - Before the write-ahead marker the `SETUP_TTL` of bisq2 (24 h) ends the setup. Rule 5 of Step failures has its start and the checks: when a step fails, before the trade service runs a kept step again, and in the sweep at the start of the trade service and every 10 minutes. The setup can end sooner, for example after one hour without wallet funds or when musigd reports it as aborted.
    - From the marker on the `SETUP_TTL` of bisq2 does not apply. While musigd has not committed the own `SignDepositTx`, musigd aborts the setup at its own `SETUP_TTL` (24 h after its `InitTrade`, checked every 60 s) and at its restart (read from bisq-musig, `rpc/src/setups.rs`). A commit whose write reported an error can be on disk all the same; a restart then loads the trade as `live` and does not abort it (rule 11a of Step failures). A trade whose setup musigd aborted ends when bisq2 learns it: a call of the step gets `SETUP_ABORTED`, or the reconciliation of the step (rule 11 of Step failures) or a resume without a kept step (rule 13) reads `aborted`. The reconciliation of a refused step can also end the setup sooner with `AbortTradeSetup` (rule 11a). So a trade at the marker stays open while musigd is not ready or does not answer or while trading is restricted, and a step kept with ALERT runs again only with the next run of the queue.
    - From the own `SignDepositTx` in musigd until `DEPOSIT_TX_CONFIRMED`, the deposit deadline of musigd can end the trade: it fails when the status check after a chain snapshot reads `RECLAIMED` (rule 13 of [Deposit confirmation](mu-sig/deposit-confirmation.md)). A daemon without a chain engine has no such deadline.
    - From `DEPOSIT_TX_CONFIRMED` on the only time limit of bisq2 is the close timeout, for a trade which waits for the closure ([Close timeouts](mu-sig/close-timeouts.md)). A seller in `SELLER_CONFIRMED_PAYMENT_RECEIPT`, where message G arrives, closes alone 24 h after the receipt at the earliest (rule 7), but its `CloseTrade` can be kept too, for the same cause as that of G. For a buyer in `BUYER_INITIATED_PAYMENT`, where message F arrives, it ends the trade only when musigd reports the forced closure (rule 8). In the other open states no time limit of bisq2 ends the trade, for example for a seller in `DEPOSIT_TX_CONFIRMED`, where message E arrives; a trade on the Warning path follows the chain.
  - Loss of the daemon problem record: a trade has one record, and each kept step takes it, with RETRY, RECONCILE or ALERT and in each of the two cases. The bound of rule 6 does not change that: this needs neither copies nor a modified client. An honest message takes it as well: message F at the buyer or message E at the seller, while musigd is down or when it refuses the call. The record of an acceptance of the mediation result whose signature musigd may hold is the exception: in the states in which the trader can sign, a kept step of another type stays queued without a record, so the hold of the rejection and of the receipt confirmation stays (`step-failures.md` rule 8a). The residual risk "A trade has one daemon problem slot" of Step failures has what goes with another replaced record.
  - A copy in doubt: the record describes the first event only, so a dropped copy whose daemon call may have applied leaves no reconciliation, no retry and no status request of its own. Only a peer which sent two different messages of one type gets there, together with a call of the own daemon whose answer is lost (`MuSigKeptEventBoundTest`, `MuSigProtocolTest`).
    - Past the commit point the first message can be refused for good (ALERT, no timer) while musigd applied the copy. The trade does not replay the copy. Each block's chain snapshot still asks for the trade status, and the trade follows the closures which it follows from the status, a Cooperative one not among them. A rerun of the first message is refused again.
    - At the marker the record of a refused message D keeps its outcome `NOT_APPLIED_PERMANENT`, while the call of the dropped copy can still wait in musigd and commit. Message C has no such copy: one which reaches `SignDepositTx` is the queued one by its write-ahead (rule 6), so it is kept with its own record, and another one is refused before a daemon call (rule 24a of Step failures). The trade does not fail by a status `setup` then: musigd decides with the answer of `AbortTradeSetup` (rule 11a of Step failures). If the copy committed, the trade keeps its state with the ALERT, as it does not replay the copy. The own signed PSBT has not left the node, so the DepositTx cannot be published. The trade ends when musigd reclaimed the inputs after the deposit deadline (a daemon with a chain engine); without a chain engine nothing reclaims them, and the mediator is left.
    - A first message which waits for its retry (RETRY) leaves the copy without a reconciliation as well: the trade service reads the trade status before the run of a RECONCILE only, so the first message runs again without it. If musigd completed a step with the request of the copy, it answers the one of the first message with `CONFLICTING_REPLAY`, which is permanent (read from bisq-musig, `rpc/src/replay.rs`). The policy then decides ALERT past the commit point, RECONCILE at the marker (message D), which goes on as the refused message above (`MuSigTradeServiceTest`, the tests `atTheMarker`), and FAIL before the marker. Without the bound the copy stayed queued and its own replay could complete the step.
  - Why it remains: the peer sends a message once, so a kept message must stay until its step succeeds or the trade ends. The one record is the residual risk of Step failures named above. A dropped copy which changes the record of the first event is part of that record's rules, so it is decided with them.
  - What would remove it: a problem record per step removes the loss of the record. For a copy in doubt: a recovery of the lost answer of the copy, so that a trade whose copy committed goes on instead of ending in the ALERT. It is not planned, as it needs a peer which sends two different messages and a lost answer. No time limit for a kept event is planned.
  - Who decides: the developers.

## Not covered

How often the trade services write their store. They write each change without drop: a change while a write runs is
in the next write (`store-write-results.md`, "Writes without drop"). If the node stops without a regular shutdown, it
can lose a queued trade message whose write had not ended, as it can lose every other recent change of a trade.
