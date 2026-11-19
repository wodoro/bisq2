# Security deposits of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0008 D2 and D3 of bisq-musig `concept/decisions`.

This specification defines how the buyer and the seller security deposit of a MuSig trade are derived, and which
parties must use that derivation.

## Rules

1. Both deposits are derived from the offer's `CollateralOption` and the Bitcoin side amount of the contract. The
   fraction is converted to basis points. A fraction that is not a whole number of basis points has no deposit, and no
   trade can be created for it.
2. deposit = max((amount x basis points + 5,000) div 10,000, `MIN_DEPOSIT_SATS`), in exact integer arithmetic.
   `MIN_DEPOSIT_SATS` is 50,000 sat. The floor applies also when it is larger than the trade amount.
3. Trade setup of both traders, the mediator, the arbitrator and every view that shows a deposit amount use this
   derivation. No other derivation exists.
4. On chain the DepositTx pays BP = buyer deposit + trade amount and SP = seller deposit.
5. The floor and the formula are part of the trade protocol. A change of either requires a new
   `MuSigProtocol.VERSION`, because peers that compute different deposits build different DepositTxs.
6. A trader that accepts a mediation result refuses a signed custom payout in which the returned buyer or seller amount
   including fee is larger than the proposed gross payout of that side.

## Reasons

- Rule 3 removes a second payout pool. Before, setup passed fixed 30,000 sat to the MuSig service while the mediator used
  the collateral percentage, so a mediation result could not be checked against the escrow.
- The floor keeps small trades from having deposits that the presigned transaction fees consume (ADR-0008 D2).

## Assumptions and residuals

- Outside dev mode the release phase is BETA (`MuSigReleasePhase.current()`); moving to GA needs maintainer
  ratification. Dev mode selects DEV with the GA limits.
- A dispute request carries a contract the offer policy never checked. Its deposits are derived with the same rule;
  if the rule refuses them, the mediator and arbitrator get no payout context and the views show N/A.
- The SwapTx coverage rule is checked at the prepared fee rate which the peers agree in messages A and B, and before that at the bottom of the taker's prepared range (`fee-rate-agreement.md` rules 2 to 5); the pre-take check at the constant rate acts as the setup guard of the deposits.

## Open points

- The value of `MIN_DEPOSIT_SATS` needs maintainer ratification (ADR-0008 Open point 2).
