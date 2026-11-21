# Signed lines of the MuSig trade chat

A trader signs each line which it writes in a MuSig trade chat with the key of its identity. A dispute agent receives
the chat only as a copy of one of the traders. The signature lets the agent tell the lines of a trader from lines which
another party added in the trader's name.

Status: Proposed (needs maintainer ratification). Added by the MuSig completion work (SR-32).

## Rules

1. A `MuSigOpenTradeMessage` carries `senderSignature` (`chat.proto` field 9, optional bytes): an ECDSA signature in the
   low-S form (`SignatureUtil.sign`) with the key of the sender's identity over the preimage of rule 3.
2. The node signs every line which it creates in its user's name in a trade channel
   (`MuSigOpenTradeChannelService.createAndGetNewPrivateChatMessage`), for example text and trade log lines. The node
   does not sign the notes which it adds locally in the name of a dispute agent (the "mediation opened" and
   "arbitration opened" lines); it holds no key of the agent.
3. The preimage is a canonical encoding (`docs/specifications/encoding/canonical-encoding.md`), not the protobuf
   message. It has these fields, in this order:
   1. the domain separation tag `bisq.MuSigOpenTradeMessage.senderSignatureV1`;
   2. the trade ID;
   3. the message ID;
   4. the name of the chat channel domain;
   5. the channel ID;
   6. the profile ID of the sender;
   7. the profile ID of the receiver;
   8. the text;
   9. the citation: author profile ID, text and cited message ID;
   10. the date;
   11. the edit flag;
   12. the name of the chat message type.

   An absent text, citation or cited message ID is encoded like an empty one: the field is left out. The tag names the
   version of the preimage; a change of its fields or their encoding needs a new tag. Golden vectors
   (`MuSigOpenTradeMessageSenderSignatureTest.thePreimageOfALineWithTextAndCitationIsFixed` and
   `...WithoutTextAndCitationIsFixed`) pin the bytes, so a change of the encoder cannot go unnoticed.
4. A line verifies if it has a signature, the signature is in the low-S form, and the signature verifies under the
   public key of the sender profile which the line carries (`MuSigOpenTradeMessage.hasValidSenderSignature`). The
   profile ID is the hash of that key, so a line verifies only under the key of the profile ID which it names.
5. A line without a signature parses. It counts as unsigned. A signature which is not a well-formed ECDSA signature
   fails at parsing, like other signatures in network data.
6. The node drops a line which it receives in the live chat without a valid signature (rule 4), before it finds or
   creates a channel and before it keeps the line as pending (`MuSigOpenTradeChannelService.isValid`). The dispute
   agents check the signature as well (rule 12 of `docs/specifications/support/mu-sig-dispute-agents.md`).
7. The identity of a line is its signed content without the receiver: the fields of the preimage of rule 3 except
   the profile ID of the receiver, with the sender compared by its profile ID only (`MuSigOpenTradeMessage.equals`).
   An absent text or cited message ID equals an empty one, as in the preimage. The fields which the signature does
   not cover (see "Fields which the signature does not cover") and the signature itself are not part of the identity.
   - In a channel with a dispute agent the sender sends one copy of a line to each receiver, with the same message
     ID, text and date. Each copy is signed for its receiver, and ECDSA signatures are randomized, so the copies
     carry different signatures. The first line of a channel without any line also carries the mediator and
     arbitrator profiles in its first copy only (`MuSigOpenTradeChannelService.createAndGetNewPrivateChatMessage`).
     A channel keeps these copies as one line, the copy which it got first.
   - A requester can embed a genuine line of its peer several times in a request, each copy changed only in a field
     which the signature does not cover, for example the nickname of the sender profile or the offer. Each copy
     verifies, and the agent's channel keeps them as one line. So a requester cannot make one statement of its peer
     look like several.
   - Every copy in a channel has a valid signature (rule 6 and the agents' selection), so the kept copy verifies.
     Its unsigned fields are those of the copy which the channel got first, so they can come from a requester.
   - Two lines with the same message ID and another text, citation, date, edit flag or type stay two lines, so a
     sender who says one thing to the peer and another to the agent is seen.

## Reasons

- The agent receives the chat from an interested party: the requester's copy in a mediation or arbitration request,
  the peer's copy in the case data of the mediation. A check against a stored chat cannot authenticate a line, as the
  agent holds no chat before the request. Before this rule, a requester could add lines in the name of its peer, and
  the agent decided payouts from them.
- The preimage covers each field which the sender sets and on which a reader of the line relies: the trade, the
  channel and the receiver against a replay into another trade or to another party, the text and the citation, the
  date, the edit flag and the type. The domain separation tag keeps the signature from being valid for another
  message format which signs with the same key.
- Rule 6: the network layer binds a received line to the key of its sender already (rule 4 of
  `private-channel-membership.md`), but that binding is not kept with the line. A dispute agent sees only a trader's
  copy, and drops an unsigned line from it. If the node showed an unsigned line, a modified client could send its peer
  lines which the peer reads and relies on, but which no agent ever sees. Dropping them on receipt keeps the chat of
  both traders equal to what an agent can read.
- The low-S form leaves one valid signature per line. It is a new format, so no earlier signature exists in the high-S
  form.

## What the signature proves

A valid signature proves that the trader with the profile ID of the line wrote the line with these fields. It does not
prove:

- that the line was sent or that the peer received it: a trader can sign a line and put it only into its own request;
- when the line was written: the sender chooses the date, and only a node which receives the line in the live chat
  checks the date (`NetworkDataValidation.validateDate`);
- that a copy is complete: a trader can leave out lines of its own or of the peer
  (`mu-sig-dispute-agents.md`, Known limitations).

So a signed line is an authentic line of its author, not part of a complete and agreed chat. An agent compares the
copies of both traders where it has both (the mediation request and the peer's case data); the arbitration request
holds the requester's copy only.

## Fields which the signature does not cover

- `receiverNetworkId`: routing data. The receiver's profile ID is covered, and a node already refuses a message whose
  receiver profile ID is not the ID of its receiver network ID.
- The sender profile except its ID: the ID binds the key which verifies the signature. The other fields of a profile,
  for example the nickname, can change in later versions. An older verifier would build other bytes from them, and
  every line of a newer client would fail at an older agent. Consequence: the nickname which an agent shows next to a
  line is not authenticated. The profile icon is derived from the key, and the profile ID is authenticated.
- `mediator`, `arbitrator` and `muSigOffer`: the sender sets them on its first line for the receiver's channel setup.
  No dispute agent reads them from a line; the agent takes the dispute agents and the offer from the contract.
- `chatMessageReactions`: the receivers add them after the line was signed. Each reaction is a message of its own
  author.
- `senderSignature`: the signature itself.

## Compatibility

- The identity of rule 7 is a rule of the node, not of the wire format or the stored data; both are unchanged. A
  stored channel which holds copies that rule 7 treats as one line keeps one of them when the node loads it, as the
  channel holds its lines in a set.
- Field 9 is a new field. Version v2.1.15 uses the field numbers 1 to 8 of `MuSigOpenTradeMessage`, so a node of that
  version parses a signed line and ignores the signature.
- A line of an earlier version has no signature. A trader drops it on receipt (rule 6), and an agent drops it from a
  request (rule 12 of `mu-sig-dispute-agents.md`). MuSig trading ran only in developer mode before this rule
  (`docs/specifications/trade/mu-sig/activation.md`), so only lines of developer mode trades are affected.
- The drop of rule 6 is silent for both traders: the receiver logs a warning per dropped line, and the sender sees its
  line as sent. So a node which does not sign must not trade MuSig with a node of this rule. No version check next to
  the drop does this today. This build keeps `MuSigProtocol.VERSION` "2.0.0", which `verifyPeersVersion` checks on
  the setup messages B, C and D only, so a developer build without signing and this build can run a trade together.
  Then each line of the older node is dropped without a note, and its sender sees it as sent. Traders who test MuSig
  in developer mode must therefore run the same build. Before MuSig leaves developer mode, the BETA
  `MuSigProtocol.VERSION` (criterion 7 of `activation.md`) will keep nodes of earlier developer builds out of a trade
  with a BETA node. That version change is the only guard, and it is not in this build. Who decides whether a dropped
  line also gets a note in the channel: the developers.
