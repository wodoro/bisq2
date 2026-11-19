# Trade fee of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0007 D1 and D2, ADR-0008 D2 of bisq-musig
`concept/decisions`.

This specification defines the MuSig trade fee, how it maps onto the amounts the MuSig daemon gets, and the checks that
run before a trade starts.

## Rules

1. Maker and taker each owe a fee. `MuSigTradeFee.compute` derives both from the contract's Bitcoin amount and the
   protocol constant `MuSigTradeFee.SCHEDULE` (maker and taker rate in basis points, a floor per non-zero fee of at least
   546 sat, and a cap on the sum as a fraction of the amount), in integer arithmetic. The fees are not stored in the
   contract. Fees above the cap refuse the trade.
2. The current schedule has zero rates, so no fee output exists until maintainers ratify the values.
3. With f_b and f_s the buyer's and the seller's fee, B and S the deposits and T the trade amount, the daemon gets buyer
   deposit B + f_b, trade amount T - f_b, seller deposit S and, if f_b + f_s is above 0, one fee output of f_b + f_s.
   On chain BP = B + T and SP = S as without a fee, so mediators, payout bounds and the UI keep using B, S and T.
   `MuSigDepositParams.fromContract` is the only way to obtain these amounts.
4. Setup guard: a contract is refused unless f_b < T and T - f_b is above 546 sat.
5. SwapTx coverage: a trade starts only if ceil(prepared fee rate in sat/kwu x 444 / 1000) is at most half of the seller
   deposit.
6. Rules 4 and 5 run on the taker before the take request is sent, on the maker before the trade is created, and again
   when the nonce share request is built, so no nonce is requested for a refused contract.
7. The fee output pays the trade fee receiver of the trade's burningman snapshot
   (see [burningman-receivers.md](burningman-receivers.md)).
8. The schedule and the mapping are part of the trade protocol. A change requires a new `MuSigProtocol.VERSION`.
9. The UI shows the fee of rule 1 with the role of the viewer: the create review the maker's fee (for a range offer the
   fees of the smallest and the largest amount), the take review the taker's fee, the offer details the maker's fee for
   an own offer and the taker's fee for any other offer (from the Bitcoin side of the offer, a range for a range offer),
   and the trade details the trader's own fee. An amount without a valid fee, or an offer without a Bitcoin side, shows
   N/A. A fee of 0 shows as "No fee", and a range whose two fees are equal shows one fee.

## Assumptions and residuals

- The taker can choose `takeOfferDate` within the window the maker accepts and so steer the trade fee receiver pick
  (see [burningman-receivers.md](burningman-receivers.md), "Fee receiver grinding"). A taker who controls a burningman
  address can get the fee back. ADR-0007 D3 accepts this.

## Open points

- The schedule values and whether they become DAO parameters (ADR-0007 Open point 2).
- The prepared fee rate is a local setting today and not agreed between the traders.
