# Dispute agents of MuSig trades

This specification defines when a node processes the requests of the dispute agents of MuSig trades: the mediation
requests which a MuSig mediator receives, and the arbitration requests which a MuSig arbitrator receives.

Status: rules 1 and 2 in their developer mode form are the developers' rules. The MuSig completion work added the
activation date of rule 1 and rules 3 to 12, with their reasons and known limitations. These additions are Proposed
(needs maintainer ratification).

## Rules

1. A node processes MuSig mediation and arbitration requests only in developer mode, or in a BETA or GA release after
   the MuSig activation date (`docs/specifications/trade/mu-sig/activation.md`, rule 8). Otherwise, the services of the
   MuSig mediator and the MuSig arbitrator neither listen for these requests nor process the requests which the node
   received before the services started. The shipped build sets no activation date, so outside developer mode the
   services do not run.
2. The rule applies to every node, also to a node which holds the identity of an authorized mediator or arbitrator.
3. The rule does not depend on a daemon: a dispute agent node runs no trading daemon.
4. A mediation request (`MuSigMediationRequest` field 7) and an arbitration request (`MuSigArbitrationRequest` field 10)
   carry the contract signatures of both traders (`MuSigContractSignatures`: the maker's, then the taker's). The agent
   refuses a request, without a case, a channel or a message, unless each signature is over the hash of the request's
   contract, is under the key of the network id of its contract party (the maker's key of the offer, the taker's key
   of the contract) and verifies (`MuSigContractSignatures.areValidFor`). The requester takes both signatures from its
   trade (`MuSigTradeDisputeService.findContractSignatures`). A trade which has not both well-formed signatures sends
   no request and keeps its dispute state, since the agent would refuse it and the trade would wait for an answer
   which never comes.
5. A trader signs the contract with the key of its identity, and each trader checks the peer's signature under the
   peer's key of the contract before the commit point: the maker in `MuSigTakeOfferRequestValidator`, the taker in
   `MuSigContractVerifier`. A trade keeps both signatures across a restart (`MuSigTradeParty`).
6. The fields are absent in requests of earlier versions and in the cases which they stored. A stored case without
   them still loads, and an unreadable value is read as absent; the agent checks them only at the receipt of a request.
7. An arbitrator takes the mediation result of a request only from an authorized bonded mediator which is not a party
   of the trade (`MuSigArbitratorService.hasAuthorizedMediator`): the contract names a mediator, the mediator is
   neither trader nor the arbitrator, and the network holds a mediator role of its profile. A banned role counts, so
   that a ban after the trade does not block the arbitration which the traders are owed. A role which the network no
   longer holds, or not yet (a node which just started), does not count, and the request is refused (logged; the
   requester is not told).
8. A receiver of a signed result checks its amounts with the resolver of the agent which signed it, as the agent's own
   close does (INV-0006-14): the arbitrator the mediation result (`MuSigMediationPayoutResolver.hasValidPayouts`,
   a custom payout equals the pot and keeps the minimum refund of both traders), a trader the arbitration result
   (`MuSigArbitrationPayoutResolver.hasValidPayouts`, a custom payout pays at most the pot, ADR-0006 D10 option A).
   A trader ignores an arbitration result which fails, like a result with an invalid signature. The arbitrator does
   not refuse a request whose mediation result fails: arbitration is the appeal against that mediator. It opens the
   case with the finding on it (`MuSigArbitrationCase.isMediationPayoutsValid`, derived from the stored request and
   not persisted), which the arbitrator's view of the mediation result shows as a warning; its decision does not use the
   mediation result's amounts, and its own close checks its own. The mediation result must still be signed by the
   contract's mediator for this contract (rule 7).
9. A trader keeps a message of a dispute agent which its trade cannot take yet (no trade or channel of the id, or a
   dispute state which the message does not follow yet) until the trade takes it
   (`MuSigTradeDisputeService.addPendingDisputeMessage`). While no trade of the id exists, no contract can check the
   sender, so the trader keeps the message only if its sender holds an authorized mediator or arbitrator role, as for
   Bisq Easy (`pending-trade-messages.md` rule 5); a banned role counts, as in rule 7, so that a ban after the trade
   started does not drop the agent's result. While the trade exists but its channel not yet, the trader keeps the
   message only if its sender is the contract's mediator or arbitrator, whatever the role data holds. The network
   layer binds the stated sender to the key which signed the message. A message which the trade's state cannot follow
   yet was checked against the contract's agent already. The trader keeps at most 20 messages of a trade and the messages of at most 100 trades,
   in memory only. Over a bound the oldest message of the trade, or the trade whose first message is the oldest, is
   dropped (logged). The
   custom payout settlement messages of the trade peer (PSBT and rejection), which a trader keeps while its trade has
   no protocol (`MuSigMediationCustomPayoutService`), have the same two bounds. They follow a mediation result, so
   their trade is in the store already: the trader keeps one only for an open trade of its store and only from that
   trade's peer (`MuSigTradeService.keepSettlementMessageOfStoredTrade`). One of a closed trade or a made-up id is
   dropped, as any trade message of a closed trade (`pending-trade-messages.md` rule 7), so that no other peer can
   push the peer's PSBT out of the buffer.
10. The size of a trader's payment details for an agent (`MuSigDisputeCasePaymentDetailsResponse`) is bounded like the
    dispute requests (`dispute-chat-history-pruning.md`, 19 984 bytes); a larger one does not parse. The embedded chat
    messages of a request have no count bound of their own: the size bound limits them, and the agent refuses a
    request with a message of another trade, channel or sender. The case data of the peer (`MuSigDisputeCaseDataMessage`)
    is not refused over a message; rule 12 decides which of its lines the mediator takes.
11. An agent closes a case only after a confirmation (`DisputeCaseCloseConfirmation.popup`), as the close signs the
    result and sends it to both traders. The close screen ends only when the case is closed afterwards
    (`DisputeCaseCloseConfirmation.close`). The result section reads the state of the case after the service call
    (`closeCase`). When the input is incomplete, the service refuses the result with an exception, or the case is not
    closed afterwards (for example a re-opened mediation case without a result), the screen stays, keeps the agent's
    input, and a warning says that the case is still open. A case which was closed already counts as closed.
12. An agent takes a line of an embedded chat into its channel only if the line belongs to the trade and its channel, its
    sender is the maker or the taker of the contract, and its sender signed it (rule 4 of
    `docs/specifications/chat/mu-sig-trade-chat-signature.md`; `MuSigDisputeChatMessages.selectLinesOfTheTraders`).
    This applies to the mediation request, to the case data of the peer, and to the arbitration request. The agent
    drops each line without a valid signature of its sender on its own and logs it; the request stays valid. A request
    with a line of another trade, channel or sender is refused as a whole (rule 10): an honest trader sends only the
    lines of rule 12, so such a request comes from a modified client. The case data of the peer is never refused over
    a line. So the agent shows only lines which a trader wrote, and never a line which a party added in the other
    trader's name or in the name of the agent. A trader sends only the lines which the agent takes (the same selection
    before the size pruning of `dispute-chat-history-pruning.md`), so the pruning keeps no line which the agent drops,
    and the arbitrator does not refuse the request over the mediator's lines in the trader's channel (rule 10). The
    agents' log lines about a request, the case data and the payment details name each peer-chosen ID, the trade ID
    included, only after `StringUtils.sanitizeForLog`.

## Reasons

- MuSig trading runs only where the activation policy allows it, so no honest trader elsewhere sends such a request.
- Before rule 7 an arbitrator verified the mediation result with the key of the mediator which the contract of the
  requester names, without a check that this mediator is an authorized bonded mediator. Before rule 4 the other
  trader did not confirm the contract, so any peer could create a contract with its own traders and mediator, and a
  node with the identity of an arbitrator would persist the case, create a channel and send messages. A trader could
  also send a forged contract of the trade first and so lock out the peer's request, as an agent keeps the first
  request of a trade.
- Rule 8: a signature shows who decided, not that the decision is within the bounds of the trade.
- Rule 4 binds each signature to the contract party's key: a signature which only verifies under the key it carries
  proves nothing about who signed.

## Known limitations

- **A request before the role data.** Rule 7 refuses a request which arrives before the node received the mediator's
  role, or after the role was removed (a retired mediator). The requester is not told and does not send again.
  - Who decides: the developers; recommended: keep the refusal (a forged mediator is the worse failure) and let a
    requester send again from the UI when no case opens.
- **Pending dispute messages are kept in memory only.** A message which waits under rule 9, for example a closed
  mediation case whose open message has not arrived yet, is lost when the node restarts before the trade takes it. The
  node acknowledged it on receipt, so its mailbox entry is gone, and a restarted node does not replay it (the processed
  messages are kept in memory until shutdown, `startup-replay.md`). The agent does not send it again. The window is
  short (the state which the message follows usually arrives with the same mailbox delivery), and the requester can
  ask the agent in the trade chat, but the trade does not recover by itself.
  - Who decides: the developers; recommended: persist the pending messages of a known trade with the trade, or let a
    trader request the agent's current case state.
- **Trades without both signatures.** A trade which went through a restart on a build before rule 5 lost its contract
  signatures for good; it sends no dispute request (rule 4; developer mode only, the requester logs a warning and the
  UI does not tell the trader).
  - Why it is not removed now: the signatures of such a trade are gone, so the trade cannot be repaired; it exists
    only in the store of a developer mode build. The trade store does not skip a stored trade of another protocol
    version, so a different BETA version (criterion 7 of `activation.md`, PM-01) alone does not keep such a trade away.
  - What removes it: BETA criterion 11 of `activation.md` (no open MuSig trade without both contract signatures when
    MuSig leaves developer mode), or a notice on the trade that it cannot request a dispute.
  - Who decides: the developers; recommended: accept it, MuSig was never active outside developer mode.
- **A trader can leave out lines.** A request carries the lines which the requester chose to send, and the case data
  those of the peer. Rule 12 keeps a party from adding lines in the other trader's name, not from leaving out lines of
  its own or of the peer. The agent sees the lines which both copies hold together.
  - Why it is not removed now: only a log of the chat which both traders sign as they go would show a gap; no such
    log exists, and the agent's view would need a mark for it.
  - Who decides: the developers; recommended: accept it, an agent asks a trader for a line which the other copy shows
    to be missing.
- **A signed line proves its author, not its delivery or its time.** A trader can sign a line which it never sent and
  put it only into its own request, with a date of its choice (`mu-sig-trade-chat-signature.md`, "What the signature
  proves"). The agent sees a valid line of that trader, and the peer's copy simply lacks it.
  - Why it is not removed now: proof of delivery needs a receipt of the receiver, signed by its key, for each line, a
    change of the chat protocol. The agent's view could mark a line which only one copy holds, without a protocol
    change, but only in mediation, where the agent holds both copies.
  - What removes it: a signed receipt of the receiver per line; as a first step, the mark in the agent's view.
  - Who decides: the developers; recommended: build the mark before BETA and decide on the receipt with the
    ratification of SR-32.
- **The nickname next to a line is not authenticated.** The signature covers the sender's profile ID, not the other
  fields of the profile (`mu-sig-trade-chat-signature.md`, "Fields which the signature does not cover"). A party can
  change the nickname of the peer's profile in its copy. The profile ID and the profile icon, which both come from the
  key, stay the peer's.
  - Why it is not removed now: covering the whole profile would make every line of a newer client fail at an older
    agent when the profile gets a new field.
  - Who decides: the developers; recommended: let the agent views show the nickname of the contract party with the ID
    of the line.
- **Before rule 12.** The lines were not authenticated: an agent showed a line in the name of the peer which the
  requester added, and the mediator imported every line of the peer's case data, also lines in the mediator's own
  name. A trader also sent every line of its channel in an arbitration request, so the arbitrator refused every
  request which followed a mediation over the mediator's lines (rule 10).
