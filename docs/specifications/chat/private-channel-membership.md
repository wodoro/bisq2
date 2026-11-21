# Private channel membership

A private chat channel (two-party chats, Bisq Easy and MuSig open trade chats) has a fixed set of peers: the other
user of a two-party chat, or the traders and dispute agents of a trade, without our own identity.

## Rules

1. A received message or reaction is added to an existing channel only if its sender is a peer of the channel and its
   receiver is our identity in that channel. Otherwise the node ignores it.
2. This applies to the channel found by the channel ID of the message, to the channel which an open trade service
   returns for the trade ID of the message, and to a message which the MuSig trade chat kept as pending until the
   channel of its trade was created. A pending message which these rules reject is no longer pending.
3. A message which names an existing channel never creates another channel, also when rule 1 rejects it.
4. The sender is the sender profile of the message. It is bound to the key which encrypted the message, and the
   author ID of a private message is derived from it. The node accepts such a message only inside a confidential
   message, which provides this binding (see [Confidential messages](../network/confidential-messages.md)).
5. A received message of a Bisq Easy or MuSig trade chat is added to a trade channel only if its trade ID is the trade
   ID of the channel (`BisqEasyOpenTradeChannelService`, `MuSigOpenTradeChannelService`). The channel ID is not compared, because the channel ID of a message can
   differ from the ID of the channel in a dotless i (see "Not covered").
6. A mediation request of a trader carries only those messages of the trade channel whose trade ID is the trade ID of
   the channel, whose channel ID is the channel ID of that trade ID (`BisqEasyOpenTradeChannel.createId`,
   `MuSigOpenTradeChannel.createId`) and whose sender is one of the two traders, because the mediator ignores a request
   with any other message (`BisqEasyMediationRequestService.requestMediation`,
   `MuSigTraderMediationService.requestMediation`). A MuSig trader carries in its mediation request, its case data
   and its arbitration request only the lines which its sender also signed, as the agent takes no other line (rule 12
   of `docs/specifications/support/mu-sig-dispute-agents.md`). A MuSig trader also ignores a received line without a
   valid signature of its sender (rule 6 of `mu-sig-trade-chat-signature.md`).
7. The receiver is the receiver profile ID of the message or reaction. A message or reaction names its receiver twice:
   by the receiver profile ID and by the receiver network ID. The node decrypts it only with the key of the receiver
   network ID. A node ignores a received message or reaction whose receiver profile ID is not the ID of its receiver
   network ID (both IDs are the hash of the public key). It checks this before it acts on the message or reaction. So
   such a message creates no channel and no contact, and the node keeps neither such a message nor such a reaction as
   pending. Such a message or reaction already fails at parsing (`PrivateChatMessage.verify`,
   `PrivateChatMessageReaction.verify`, see `../network/validation-at-parsing.md`).
8. A node has at most one channel for a trade in each open trade service. The calls which find or create the channel
   of a trade look it up and add a new one in one step, under the lock of the service, so calls which overlap on
   different threads get the same channel (`BisqEasyOpenTradeChannelService`, `MuSigOpenTradeChannelService`).

## Reason

The sender chooses the channel ID and the trade ID of its message. Without rule 1, a user who learned the ID of a
channel, for example a trade ID, could add messages to the conversation of other users, for example to a trade chat.

Without rules 5 and 6, a trade peer could add a message with the trade ID of another trade to the trade chat of the
other trader. That message would end up in each mediation request of the other trader, and the mediator ignores a
request with such a message, so one message would block the mediation of the trade. Rule 6 also covers channels which
already hold such a message, and the messages of the dispute agents, which the channel holds after a dispute agent
responded to a request.

The sender also chooses both receiver fields. Without rule 7, a sender could encrypt a message to one identity of a
node and name another identity of the same node as receiver. The node would add the message to a conversation of the
other identity, or open one. If the user answered, the sender would learn that both identities belong to one node.

Without rule 8, two calls for one trade, for example the mediation requests of both traders, could each create a
channel. The set of channels keeps only one of them, because channels of one trade are equal. The caller which got
the other channel would add messages and the dispute agent to a channel which the node does not show or persist.

## Compatibility

Unmodified nodes send messages only to channels in which they are a peer, and they take the trade ID and the channel ID
of a trade chat message from the channel, so their messages pass rules 1 and 5. Rule 6 leaves out only messages of the
dispute agents and messages with a channel ID with a dotless i (see "Not covered"), with which the mediator ignores a request
as well.

Unmodified nodes of all versions (checked for 2.0.0 to 2.1.13 and this version) take the receiver profile ID and the
receiver network ID of a message or reaction from the same user profile, and the ID of a user profile is the ID of the
key of its network ID, so their messages and reactions pass rule 7.

## Not covered

The channel ID is not derived from the participants when a message is parsed, because channels of users with a Turkish
or Azerbaijani system locale which were created by version 2.1.7 or earlier have IDs with a dotless i.
