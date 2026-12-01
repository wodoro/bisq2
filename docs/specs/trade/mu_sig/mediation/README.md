# MuSig mediation specifications

Status: **Java happy-path custom-payout finalization is implemented. musigd sends the Custom Payout Tx in
`CustomCloseTrade`; with a chain engine it resubmits the transaction at every block until a spend of the deposit
payouts is final, and without one it sends it once per call. Recovery after a trader has released a custom payout
signature, including the seller-side recovery gap, remains outstanding.**

The mediated custom payout integration is tracked by
[bisq-network/bisq2#4888](https://github.com/bisq-network/bisq2/issues/4888). The custom payout RPC definitions and the
Java happy-path flow are present. The status line above names what is still open on the service side.

The current Java branch implements result acceptance, local PSBT creation, result-bound PSBT and rejection messages,
party-level persistence, and FSM integration. It also provides a guarded `CustomCloseTrade` handler and a transition
from `CUSTOM_PAYOUT_SIGNED` to `CUSTOM_PAYOUT_CLOSED_TRADE`. After either local signing or peer-PSBT processing, Java
emits the internal finalization event when both partial PSBTs exist and their claimed transaction IDs match.

Trade setup, the mediator and the arbitrator derive both security deposits from one rule,
`MuSigSecurityDeposits.compute` (bisq-musig ADR-0008 D3), so the escrow that the MuSig service splits equals the mediator's payout
pool. Java therefore rejects a returned payout that is larger than its proposed gross payout.

Custom signing is gated on the `DEPOSIT_TX_CONFIRMED` trade state. The trade reaches it only when the chain status of
the MuSig service reports the DepositTx with at least one confirmation (rule 8 of
[deposit confirmation](../../../../specifications/trade/mu-sig/deposit-confirmation.md)).

The specification is split by concern:

* [Mediated custom payout settlement](custom-payout-settlement.md) defines the domain flow, prerequisites, state
  boundaries, payout rules, and first-version failure behavior.
* [Mediated custom payout interface](custom-payout-interface.md) defines the Java, MuSig service, and P2P responsibilities
  and the contract at their boundaries.

The package-local
[trader mediation specification](../../../../../trade/src/main/java/bisq/trade/mu_sig/mediation/specification.md)
describes the wider Java trader-mediation implementation. It remains separate because these documents focus on the
custom-payout settlement and its Java/MuSig service boundary.
