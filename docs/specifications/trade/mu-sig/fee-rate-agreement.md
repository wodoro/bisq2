# Fee rate agreement of MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0003 D1 and D2 (Constants table) of bisq-musig
`concept/decisions`.

Maker and taker must pass the same DepositTx fee rate and the same prepared tx fee rate to musigd
(`NonceSharesRequest.depositTxFeeRate` and `preparedTxFeeRate`). Otherwise the presigned transactions differ and the
setup fails at signature aggregation. This specification defines how the two traders agree on these rates. All rates
are in sat/kwu.

## Constants

| Name | Value | Meaning |
|---|---|---|
| `FEE_RATE_FLOOR` | 250 | no rate below it is sent or accepted |
| `FEE_RATE_CAP` | 250,000 | no rate above it is sent or accepted |
| `DEPOSIT_FEE_MARGIN_PERMILLE` | 1200 | deposit estimate = min(cap, ceil(e x 1200 / 1000)) |
| `FEE_TOLERANCE_LOW_PERMILLE`, `FEE_TOLERANCE_HIGH_PERMILLE` | 800, 1500 | own range around e: [floor(e x 800 / 1000), ceil(e x 1500 / 1000)] |

## Rules

1. An estimate is first clamped to [floor, cap]. The own range around it is clamped to [floor, min(cap, user
   maximum)]. If the user maximum lies below the low end, the range is the one rate of the user maximum.
2. The taker sends two ranges in message A: the own range around its deposit estimate and the own range around its
   prepared estimate (`MuSigFeeRateNegotiation.takersRanges`).
3. The maker refuses a malformed range (min > max, min below the floor, max above the cap) with the reason
   `MALFORMED_RANGE`.
4. For each range, the maker clamps its own estimate (deposit estimate for the deposit range) into the taker's range.
   The maker accepts only if each clamped rate lies in the maker's own range; otherwise it refuses with the reason
   `NO_COMMON_RATE`. Both ends of every range belong to it. The maker refuses before `InitTrade`, so no key or nonce
   exists yet (`MuSigFeeRateNegotiation.makersAnswer`).
5. The maker sends the two accepted rates in message B. The taker refuses a B whose rates lie outside the ranges it
   sent, before `GetNonceShares` (`MuSigFeeRateNegotiation.areRatesInRanges`).
6. Both traders store the agreed rates with the trade and pass exactly these to `NonceSharesRequest`, never a later
   estimate.

## Wire format (proposed)

Messages A and B are bisq2's own peer messages in `trade.proto`; musigd already takes both rates in
`NonceSharesRequest`. The proposed fields use `sint64`, as bisq2 network messages do, and the receiver checks each
value against [floor, cap] before use:

- A: `FeeRateRange depositTxFeeRateRange` and `FeeRateRange preparedTxFeeRateRange`, with
  `FeeRateRange { sint64 minSatPerKwu; sint64 maxSatPerKwu; }`.
- B: `sint64 depositTxFeeRate` and `sint64 preparedTxFeeRate`.
- `MuSigTrade`: the two agreed rates as `sint64`.

A missing range or rate is a refusal, not a default, so the fields come with a new `MuSigProtocol.VERSION`. musigd
announces the protocol versions it supports (`GetInfo.supportedProtocolVersions`) and bisq2 trades only on one of
them, so the new version needs a matching musigd release.

## Residual risks

- **Not wired: the rules of this specification are not in force.** `MuSigFeeRateNegotiation` has no caller in the
  application, messages A and B have no fields for the ranges and the rates, and bisq2 has no fee estimate source.
  Both traders read the same constant rate from `MuSigFeeRateProvider`, which keeps the rates equal, but a rate that
  does not follow the fee market can leave a DepositTx unconfirmed for long. Why it is not removed now: the fields
  need the `MuSigProtocol.VERSION` bump agreed with musigd (see Wire format), and the rates must be stored with the
  trade before they can change between a step and its retry (ADR-0009 D4). What removes it: the fields above, a
  `MuSigFeeRateService` that returns the constant until the fee estimate source of ADR-0003 D1 (price nodes or an own
  node) exists, and the handler checks of rules 3 to 6. Who decides: the bisq2 and bisq-musig developers.
- **Precondition: stored requests before live rates.** A retry rebuilds its request from stored data
  (`step-failures.md` rule 12), so a rate read live at the retry could differ from the first attempt, and musigd
  would refuse the request as a different one. Live rates must therefore wait until the agreed rates are stored with
  the trade (the fields of the wire format) or the requests themselves are stored (ADR-0009 D4, `MuSigTrade` field
  7). `MuSigFeeRateProvider.setOptimalSatPerVByte` is visible to tests only until then.
