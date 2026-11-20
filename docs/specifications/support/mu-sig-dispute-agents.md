# Dispute agents of MuSig trades

This specification defines when a node processes the requests of the dispute agents of MuSig trades: the mediation
requests which a MuSig mediator receives, and the arbitration requests which a MuSig arbitrator receives.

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
   trade (`MuSigTradeDisputeService.findContractSignatures`).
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
   A result which fails is ignored like a result with an invalid signature.
9. A trader keeps a message of a dispute agent which its trade cannot take yet (no trade or channel of the id, or a
   dispute state which the message does not follow yet) until the trade takes it
   (`MuSigTradeDisputeService.addPendingDisputeMessage`). Any peer can send such messages with made-up trade ids, so
   the trader keeps at most 20 messages of a trade and the messages of at most 100 trades, in memory only. Over a
   bound the oldest message of the trade, or the trade whose first message is the oldest, is dropped (logged).
10. The size of a trader's payment details for an agent (`MuSigDisputeCasePaymentDetailsResponse`) is bounded like the
    dispute requests (`dispute-chat-history-pruning.md`, 19 984 bytes); a larger one does not parse. The embedded chat
    messages of a request have no count bound of their own: the size bound limits them, and the agent refuses a
    request with a message of another trade, channel or sender.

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
- **Trades without both signatures.** A trade which went through a restart on a build before rule 5 lost its contract
  signatures for good; its dispute requests are refused (developer mode only, the requester logs a warning).
  - Who decides: the developers; recommended: accept it, MuSig was never active outside developer mode.
