# Confidential messages

A confidential message carries a message which the sender encrypted for the receiver and signed. This specification
defines which messages a node accepts only inside a confidential message, and which messages the node passes to the
services that handle them.

## Terms

- A confidential message (`ConfidentialMessage`) contains the encrypted message, the public key and the signature of
  the sender (`ConfidentialData`), and the ID of the key of the receiver. A node sends it directly to the peer, or it
  stores it as mailbox data in the network.
- The confidential payload is the message inside a confidential message, after the receiver decrypted it.
- An envelope (`NetworkEnvelope`) is the unit which a connection sends and receives. Its payload is one message of the
  type `EnvelopePayloadMessage`.
- A confidential message listener is a service which receives confidential payloads, for example the chat, trade and
  support services, and the services of the oracle node.
- The service for message delivery states sends the `AckMessage`s of the node and applies the `AckMessage`s which the
  node receives. It is not a confidential message listener. The node passes each confidential payload to this service
  directly, together with the ID of the key which decrypted the payload (see
  [Message acknowledgement](message-acknowledgement.md)).

## Rules

1. These messages are valid only as confidential payload:
   - a message of another module, which the network layer carries as `ExternalNetworkMessage` (field 15 of
     `EnvelopePayloadMessage`). Examples: private chat messages and their reactions, trade messages, mediation,
     arbitration and moderation messages, and the requests to oracle nodes;
   - `AckMessage`.
2. A node sends such a message only inside a confidential message.
3. An envelope cannot carry such a message. This is an integrity rule of the envelope (rule 1 of
   [Validation at parsing](validation-at-parsing.md)):
   - A node which receives such an envelope drops the message when it parses it, so no listener of the node receives
     it. The node keeps the connection open (rule 6 of [Validation at parsing](validation-at-parsing.md)). It logs the
     type, the size and the peer of at most three such messages per connection, and no content.
   - A node cannot create such an envelope, so it cannot send one by mistake.
4. A node passes a confidential payload to the confidential message listeners and to the service for message delivery
   states only after these checks:
   - The node decrypted the confidential message with one of its own keys, and the signature of the sender is valid.
   - If the payload names the public key of its sender, this key is the key which signed the confidential message.
   - If the payload names the public key of its receiver, this key is the key which decrypted the confidential
     message.
5. The confidential message listeners and the service for message delivery states receive no other messages. In
   particular, they never receive a message which the node received as payload of an envelope.
6. Status: Proposed (needs maintainer ratification). The service which sends a failed message again
   (`ResendMessageService`) does not send a message again while the sender or the receiver of the message is banned by
   a moderator. The user layer gives the service the check (`BannedUserService`), before the network service starts.
   This holds for the automatic resends and for a resend which the user asks for; the service then also answers that
   the user cannot send the message again (`canManuallyResendMessage`). A refused resend does not count as a resend and
   does not remove the message. The automatic resends and the resends on request share one counter: the service sends
   a message again by itself up to 2 times, and on request until it made 3 resends in all. While the message is not
   expired (2 days after it was created) and has an automatic resend left, the service checks again after its resend
   interval (2 minutes), so the message goes out once the ban has ended. A message which used up its automatic resends
   before the ban is not checked again; after the ban the user can send it again while a resend on request is left.
   The pending messages which the node stores in the mailbox at shutdown (`getPendingResendMessageDataSet`, read by
   `BisqEasyService` for every pending message, trade and private chat messages alike) leave out a message whose
   sender or receiver is banned; the message stays in the service, counts as failed after the next start and is
   checked again then. The rule applies the bans which the node knows when it decides (see Known limitations for a
   ban which arrives after the start).

## Reasons

- The services decide with the sender which a message names. Examples:
  - A chat service adds a message to a private channel only if its sender is a peer of the channel (rule 4 of
    [Private channel membership](../chat/private-channel-membership.md)).
  - A trade service passes a trade message to the protocol of a trade only if its sender is the trade peer (see
    [Sender of a trade message](../trade/trade-message-sender.md)).
  - A mediator accepts a mediation request only from a trader of the trade.

  These checks depend on rule 4. The sender which a message names is authentic only because the node compared it with
  the key which signed the confidential message.
- A message which a peer sends as payload of an envelope has no such check. Before rules 3 and 5, the node passed it
  to the confidential message listeners as well. At that time, the service for message delivery states was one of
  them. A peer could send a chat, trade or support message in the name of any user, without encryption, and the
  services accepted it. A peer could also send an `AckMessage` with the ID of a message of the node. The node then
  showed the message as received and stopped to resend it.
- Rules 3 and 5 each prevent this. Rule 5 makes the listeners and the service for message delivery states independent
  of the parser: they receive only what the node decrypted and checked. Rule 3 drops the message before any component
  of the node sees it, so that no other listener of the node can act on it.
- Rule 3 keeps the connection, as for every message which breaks an integrity rule. The receive throttle of the
  connection limits the rate of such messages.

- Rule 6: the first send of these messages is refused under such a ban by the service which sends it: a trade message
  by `TradeMessageSender` (banned sender or banned receiver), a private chat message or reaction by the private chat
  services (own profile or peer banned), and a mediation or arbitration request of a banned trader by the dispute
  service. A resend which skips the check would send during the ban what the first send would refuse then, for
  example a trade message which failed shortly before the ban, while the screen of each trader says that the two nodes
  exchange no trade messages while the ban lasts (rule 1c of [Trade restrictions](../trade/trade-restrictions.md)).
  The service keeps the message instead of dropping it, as a ban can be mistaken and the receiver of a committed trade
  holds the messages of a banned peer until the ban ends ([Queued trade messages](../trade/queued-trade-messages.md)
  rule 4b); a message which failed before the ban is such a message, sent after the ban instead of held during it.

## Compatibility

- Unmodified nodes of version 2.1.13 and of this version send these messages only inside confidential messages. They
  have no other way to send them. So the rules drop no message of an unmodified node. They change no message format
  and no persisted data.
- Nodes of version 2.1.13 and of earlier versions still pass such messages to their confidential message listeners.
  They stay exposed until they update.

## Known limitations

- Rule 6 checks both network IDs of the message, also for a mediation or arbitration request, whose first send
  checks only the requester. A request to a banned dispute agent is therefore sent once and not again.
- Rule 6, after the ban: the next check after the end of a ban can be up to 2 minutes later, or at the next start of
  the node. The end of a ban does not start a resend by itself, as the ban set has no listener in the network layer.
- Rule 6, a ban longer than the age of a message: the service stops checking a message once it is expired (2 days after
  it was created, not after the start of the ban), and it drops expired messages at its next start. A message which a
  ban holds until then is not sent at all, and the sending service does not create it again. For a trade message of a
  committed trade (for example the payment report or the confirmation of the payment's receipt), the trade then needs
  mediation or the Warning path, and the peer cannot take the funds, but the user can lose them: a banned trader cannot
  request mediation (own ban of rule 1c of [Trade restrictions](../trade/trade-restrictions.md)), so a banned buyer
  whose payment report expired has only the own Warning Tx left if the seller stays silent, and the seller can answer it
  with the Redirect Tx, for which no arbitration path returns the funds in this build (rule 25 of [Warning
  path](../trade/mu-sig/warning-path.md)). Without the ban a resend could have delivered the message, and the peer would
  hold it until the ban ends if the sender is the banned one ([Queued trade messages](../trade/queued-trade-messages.md)
  rule 4b). The last check armed before the expiry can still send the message once, if the ban ends before that check
  runs.
- Rule 6, take offer rejection: the report with which a maker answers a refused take offer request
  (`reportTakeOfferRejection` of `MuSigTradeService` and of `BisqEasyTradeService`) goes out by
  `NetworkService.confidentialSend` directly, without the ban check of `TradeMessageSender`. The arrival check of the
  request covers a banned taker; a report of a banned maker, or to a taker banned after the request arrived, is sent
  once, and only its resend is refused.
- Rule 6, the desktop: a chat message and the mediation request show the item to send a failed message again
  according to `canManuallyResendMessage` at the last change of the delivery state of the message. A ban which starts
  while a message stays failed leaves the item on the screen; a click on it then sends nothing and only arms the next
  check while an automatic resend is left. After the ban the item is not offered again until the delivery state
  changes or the screen shows the message again.
- Rule 6, a ban which the node learns after its start: the check uses the bans which the node knows when it decides.
  A ban which a moderator published while the node was offline applies only once its data arrives with the inventory,
  which over Tor can take longer than the first seconds after the start. The resend of the failed messages after a
  start can run before that and send a message to or from a peer which is already banned. The first send of a trade
  message (`TradeMessageSender`) and the chat services have the same gap, as they read the same ban set. The node of
  a peer which knows the ban holds a trade message of a banned sender ([Queued trade
  messages](../trade/queued-trade-messages.md) rule 4b). Closing the gap would need the services to wait for the first
  inventory of the authorized data before they send, which no service tracks today.
- A peer can send such envelopes without proof of work and keep the connection. This is the known limitation of
  [Validation at parsing](validation-at-parsing.md#known-limitations) for every message which breaks an integrity rule.
