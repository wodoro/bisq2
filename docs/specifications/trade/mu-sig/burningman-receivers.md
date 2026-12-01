# Burningman receivers of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0007 D3 to D7 of bisq-musig `concept/decisions`.

This specification defines where a MuSig trade gets its burningman receivers from, how both traders turn that data
into the same RedirectTx receivers and trade fee receiver, and when no MuSig trade can start.

## Source

1. The only source is an `AuthorizedBurningmanListByBlock` authorized by an oracle node key
   (`MuSigBurningmanSnapshotService`). The key is checked at each read against the stored publications
   (`BurningmanService.getCurrentlyAuthorizedBurningmanLists`), so a list whose key lost its authorization is not used,
   also when it was accepted earlier. There is no fallback address. Hard-coded receivers exist only as a developer
   fixture on regtest, used when no usable oracle list exists.
2. `AuthorizedBurningmanListByBlock` and `BurningmanData` use content equality, so that a removed list is found.
   `publishDate` is local metadata and not part of equality.

## Snapshot hash

3. The snapshot hash is SHA-256 over UTF-8 `bisq-musig/bm-snapshot/v1`, the block height as u32, the entry count as
   u16, and then for each raw entry, ordered by address bytes and then share bits, the address length (u8), the UTF-8
   address and the share as IEEE-754 binary64 bits. All integers are big endian. It covers the raw list before any
   exclusion, so lists with the same entries in another order have the same hash. A height of 0 or below, more than
   65,535 entries or an address longer than 255 bytes cannot be encoded, and the list is unusable.

## Entry and list rules

4. An entry is excluded if its share is 0 or -0, its address does not decode for the client's network
   (`BitcoinAddressDecoder`, checksums included), or its script is not P2PKH, P2SH, P2WPKH, P2WSH or P2TR.
5. Entries with the same scriptPubKey are merged by adding their shares, in hash order. The weight of a receiver is
   floor(share x 10,000).
6. The computation order is share descending, then scriptPubKey bytes ascending (unsigned).
7. A list is unusable if it has no entries, if a share is NaN, infinite or negative, if the weights sum to more than
   10,000, if they sum, with the remainder receiver, to less than `MIN_INCLUDED_SHARE_SUM` x 10,000, or if its
   `publishDate` is unknown or older than `MAX_SNAPSHOT_AGE_MS`.
8. If `REMAINDER_RECEIVER` is set for the network, it gets the weight 10,000 minus the sum of the usable weights. No
   network has one yet.
9. Two authorized lists at one height with different snapshot hashes make that height unusable.

## Redirect receivers

10. `DelayedPayoutTxReceiverService.computeReceivers` includes receivers in computation order and stops at
    `MAX_REDIRECT_RECEIVERS` (229) and at the economic limits of the minimum output amount. The output count
    CompactSize step is paid by the receiver at index `MAX_ONE_BYTE_COMPACT_SIZE - NON_RECEIVER_OUTPUTS` (251).
11. If the included shares sum below `MIN_INCLUDED_SHARE_SUM`, the receivers are refused and the trade cannot
    continue. The result does not depend on the order of the input.
11a. Both traders send `redirectReceiverBound` in `NonceSharesRequest` (ADR-0003 D4 (e)):
    `DelayedPayoutTxReceiverService.redirectReceiverBound` gives the receiver count of the stored snapshot (rule 15),
    capped at `MAX_REDIRECT_RECEIVERS` and at least 1. The list of rule 10 can never be longer, whatever amount and
    rate the trade later uses. musigd sizes the Redirect reserve for this bound, refuses 0 or a value above 229 with
    `INVALID_REQUEST`, refuses a later longer list with `INVALID_RECEIVER_LIST`, and keeps the first bound of a trade
    (`CONFLICTING_REPLAY` for another one). The bound comes from the stored snapshot and not from a new count, so a
    retry and a restored trade send the same bound. A trade without a stored snapshot sends no `NonceSharesRequest`.
    The bound is the candidate count and not the length of the later list, which needs the redirection amount that
    `GetNonceShares` returns. The reserve can therefore be a little larger than the RedirectTx needs.

## Trade fee receiver

12. seed = SHA-256(UTF-8 `bisq-musig/trade-fee-receiver/v1` || snapshot hash || UTF-8 trade id). target = the first
    8 seed bytes as an unsigned big-endian integer, modulo the sum of the weights. The receiver is the first one in
    computation order whose running weight sum exceeds target.

## Snapshot of a trade

13. The taker names its newest usable snapshot in the contract (`burningmanSnapshotHeight`, `burningmanSnapshotHash`).
    `MuSigContract.verify()` refuses a height of 0 or below and a hash that is not 32 bytes, and both fields are part
    of the signed contract hash. Without a usable snapshot the taker's node refuses the take
    (`MuSigTakeOfferRefusedException`, `NO_BURNINGMAN_SNAPSHOT`) before any trade exists.
14. The maker accepts the reference only if it holds a usable list at that height with the same hash and the height is
    one of its `NUM_ACCEPTED_HEIGHTS` (2) newest usable heights. Otherwise `MuSigTakeOfferRequestValidator` rejects the
    request with `BURNINGMAN_SNAPSHOT_NOT_ACCEPTED` before the offer is claimed and before any musigd call. A taker
    can retry with another snapshot.
15. Both traders store the snapshot with the trade (`MuSigTrade` field 8). The Redirect receivers and the trade fee
    receiver come only from the stored snapshot, also after a restart and when newer lists exist. A stored snapshot
    which is not the one the contract names, or whose receivers are not in computation order or carry weights that do
    not match their shares, makes the stored trade unreadable.

## Arbitrator check

16. Before a nonzero arbitration result, `MuSigRedirectReceiverCheck.isPaidAsComputed` checks the confirmed
    RedirectTx against the arbitrator's own oracle-signed copy of the trade's snapshot and nothing a trader reports.
    With E the Redirect input value, F = E - 330 - (sum of the receiver amounts) and W = 444 + (sum of the receiver
    output weights), the rate candidates are the integers r in sat/kwu with r x W <= 1000 x F <= r x W + 999 and
    within the caller's bounds. The check passes only if, for one candidate, `computeReceivers` from
    (E - 330) x 1000 - r x 444 msat equals the receiver outputs in order, script and amount.
17. A rounding correction goes to the largest receiver, so one more satoshi to the largest receiver is the honest list
    of a slightly lower rate. It pays the burningmen more and is accepted.

## Protocol version

18. Every rule and constant above produces amounts or addresses both traders must agree on. A change requires a new
    `MuSigProtocol.VERSION`. The maker refuses a take request of another version (`PROTOCOL_VERSION_MISMATCH`), and both
    traders refuse a setup message (`SetupTradeMessage_A` to `_D`) of another version (`MuSigProtocol.verifyPinnedVersion`, see `activation.md` rule 21) before they read it further or call musigd. This covers messages that
    parse: a contract of version 1.0.0 has no snapshot reference, fails `MuSigContract.verify()` while it is read and
    never reaches the version check. Stored trades and dispute cases of that version are not loaded; their trade ids
    are logged. The contract pins the version as signed data (`MuSigContract` field 11, see `activation.md` rules 16
    to 19).

## Assumptions and residuals

- Oracle trust: the receivers are only as correct as the oracle's list. A list counts only while its key is
  authorized (rule 1); nothing checks the list against the DAO state. One authorized key is enough, and the newest
  usable height wins without a plausibility bound. The holder of one key (compromised, or a static key that stays in
  the shipped key set until a release removes it) can therefore publish a list at a height above the honest one and
  choose the Redirect receivers and the trade fee receiver of every new trade, until the key loses its authorization.
  Trades taken before keep their stored snapshot (rule 15). For a new trade whose dispute reaches the RedirectTx, the
  escrow goes to the key holder and not to the burningmen; the trader who wins the dispute then depends on the DAO
  for the refund. This affects only disputed trades. A conflicting list at an honest height makes that height unusable (fail closed).
  Removing the cause needs a chain view or a quorum of oracle keys (ADR-0007 Open point 5). Until then the kill switch
  is the alert-based halt, and revoking a static key needs a release.
- Fee receiver grinding: the trade fee receiver pick (rule 12) is seeded with the trade id, and the trade id depends on
  the taker's `takeOfferDate`, which the maker accepts from 2 hours before the offer date up to the network date bound
  (2 hours ahead). A taker who controls a burningman address can try dates until the pick is their own address and so
  get the trade fee back. This costs the DAO the fee of such trades, not trader funds; with the current zero schedule
  there is no fee. ADR-0007 D3 (Q3 option B) accepts this; option D would remove it.
- The age bound (rule 7) uses `publishDate`, which comes from the storage request and is not signed by the oracle. The
  storage layer keeps `created` inside the signed sequential data and accepts it only from the data owner and at most
  2 hours in the future, so a relayer cannot refresh it; an oracle that republishes an old list can.
- The prepared fee rate that the Redirect amounts and the presigned fees use is agreed at setup
  (`fee-rate-agreement.md`, ADR-0003 D2): the maker accepts a rate inside the taker's range, sends it in message B, and
  both traders pass exactly the agreed rate to musigd. The residual risks of the agreement are listed in
  `fee-rate-agreement.md`.
- The arbitrator check (rule 16, INV-0007-12) has no caller yet (see Open points). A self trade that is never
  disputed is not checked at all.
- The new-user trade amount tier is enforced by the buyer's own client only; the seller side check is GA work
  (ADR-0008 D4).

## Open points

- `MIN_INCLUDED_SHARE_SUM` (0.9) and `MAX_SNAPSHOT_AGE_MS` (7 days) are provisional and need maintainer ratification.
- The mainnet `REMAINDER_RECEIVER` is not chosen (ADR-0007 Open point 4).
- The trade network is the network which musigd reports in `GetInfo` (`activation.md` rule 9). Until the first answer
  it is regtest in dev mode and mainnet otherwise; no check compares it with a network of the wallet or the settings
  (`activation.md`, Known limitations).
- The arbitration flow does not call the check yet: the arbitrator needs the confirmed Redirect from a chain view
  (ADR-0005 D9, ADR-0006 D9) and the snapshot kept for open disputes beyond the 100-day TTL. The floor and the cap of
  ADR-0003 are in code (`MuSigFeeRateNegotiation`) and a trade stores its agreed prepared rate, but without a caller
  nothing chooses the bounds of the check yet; the caller passes them.
- On a `BURNINGMAN_SNAPSHOT_NOT_ACCEPTED` rejection the taker does not retry automatically yet with its second-newest
  snapshot (ADR-0007 D5); the user takes the offer again.
