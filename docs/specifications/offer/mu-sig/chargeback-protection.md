# Chargeback protection of MuSig trades

Status: Proposed (needs maintainer ratification). This specification records the decision of the MuSig completion work (decision record DR-17). The BETA rules under [Enforcement](#enforcement) describe the code of this branch. The factor set, the GA design and every number above the new-user tier wait for the owner of the limits concept ([discussion #4164](https://github.com/bisq-network/bisq2/discussions/4164)). The ADR named here is `concept/decisions/0008-limits-deposits-activation.md` in the bisq-musig repository (ADR-0008); it is also Proposed.

## Purpose

The MuSig escrow secures the Bitcoin of a trade against a dishonest peer. It does not secure the fiat payment of the Bitcoin buyer: the bank of the buyer can reverse that payment after the seller has released the Bitcoin. The serious case is a buyer who pays from a stolen bank account. The chargeback protection limits what such a buyer can take, and it protects the Bitcoin seller.

The protection is a limit on the Bitcoin buyer in a Bitcoin-Fiat market. It applies to the trade amount and, at GA, to the number of trades in a period (the trade rate limit). There is no seller-side cap (see the section "User-specific trade amount limit" of [`take-offer.md`](take-offer.md#user-specific-trade-amount-limit)).

## Factors

The limit uses two factors. They come from two different stores with different keys:

1. Account age, per payment account. The data type is `AccountTimestamp` (`account/src/main/java/bisq/account/timestamp/AccountTimestamp.java`, fields `hash` and `date`). The oracle publishes it as `AuthorizedAccountTimestamp` (`account/src/main/java/bisq/account/timestamp/AuthorizedAccountTimestamp.java`) through `AccountTimestampGrpcService` (`apps/oracle-node-app/src/main/java/bisq/oracle_node/bisq1_bridge/grpc/services/AccountTimestampGrpcService.java`) and `Bisq1BridgeRequestService`. A client reads it through `AccountTimestampService` (`account/src/main/java/bisq/account/timestamp/AccountTimestampService.java`). The key is the account hash, which [`account_timestamp.md`](../../../specs/account_timestamp.md) defines in the section "Hash Construction" (V1 for an account with origin `BISQ1_IMPORTED`, V2 for `BISQ2_NEW`). For a V1 account the timestamp carries only the Bisq 1 account age date and no signing state.
2. The imported Bisq 1 signed account age witness, per user profile. The data type is `AuthorizedSignedWitnessData` (`user/src/main/java/bisq/user/reputation/data/AuthorizedSignedWitnessData.java`, fields `profileId`, `dateBucket` and `witnessNullifier`, a time to live of 30 days). The oracle publishes it through `SignedWitnessGrpcService` (`apps/oracle-node-app/src/main/java/bisq/oracle_node/bisq1_bridge/grpc/services/SignedWitnessGrpcService.java`) and `Bisq1BridgeRequestService`. `SignedWitnessService` (`user/src/main/java/bisq/user/reputation/SignedWitnessService.java`) reads it with the key `UserProfile.getSignedWitnessKey(profileId)`. Today it is one source of the reputation score (`ReputationService`), which the MuSig desktop shows next to a profile; no MuSig limit or rule reads it.

The reputation score is not an input. This follows the owner statement of 2026-03-05 (dev meeting: chargeback risk protection is reduced to the imported signed account age witness and the account age) and is not yet confirmed: the linked concept comments 15944470 and 15950369 of discussion #4164 still list `reputationScore`. The signed witness of factor 2 is not part of the excluded reputation score, although the same module stores it.

The payment rail sets the base of the limit through its chargeback risk class (`MuSigTradeAmountLimitsPolicy`, [`create-offer.md`](create-offer.md#payment-method)).

## Enforcement

BETA, implemented on this branch:

- The buyer's client applies only the new-user tier: 10% of the GA rail cap of the selected rail, for example 500 USD for SEPA (`MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd`). Without a selected rail it uses the tier of the most restrictive fiat rail. The tier fails closed: no factor can raise it in BETA.
- The maker's node rejects a take request above the rail cap of the release phase (`MuSigTakeOfferRequestValidator`).
- In BETA the rail cap equals the new-user tier on every rail. A modified buyer client that ignores the tier therefore gains no amount per trade. Tests: `MuSigTradeAmountLimitsPolicyTest` (`newUserLimitIsTenPercentOfTheGaRailCap`, `sepaNewUserLimitIsFiveHundredUsd`).
- No MuSig offer or trade code reads the reputation module for a limit or a rule.

GA, design draft of the owner (discussion #4164, comments 15944470 and 15950369 of 2026-02-27), not implemented:

1. At trade start the buyer creates a `TradeRateAttestationData`. It contains the `saltedFingerprint` of the payment account and a signature by the account key.
2. The seller validates it: the signature, that the account hash equals `hash(saltedFingerprint, pubKey)`, the `AccountTimestamp` of that hash and its date, the imported signed witness, the trade ID hash, the trade date and the payment rail. These checks need only the attestation, so the seller's node can run them before it signs the DepositTx.
3. The seller sends a `TradeRateAttestationRequest` to the oracles. The oracle keeps a map keyed by `fingerprintHash` (the first entry per `fingerprintHash` wins) and counts the trades of the last 22 hours. The seller fails the trade on any reject.
4. One check needs the account payload: that the named `fingerprintHash` belongs to the payment details the buyer really uses. The payload arrives only after the DepositTx is published: `PublishDepositTxEventHandler` (`trade/src/main/java/bisq/trade/mu_sig/events/taker/PublishDepositTxEventHandler.java`) sends `SendAccountPayloadAndDepositTxMessage` after the publish. A mismatch is therefore a post-deposit contract breach that the seller's node reports (ADR-0008 D4), not a refusal before the deposit.

The factor lookup must use the buyer's profile ID from the contract, never a profile ID that the buyer reports. The setup message that carries the attestation is not fixed.

## Not ported

- The Bisq 1 signed witness system: no public store of the `SignedWitnessStore` kind, no trusted signer root, no signing step after each trade, and no new "signed account" state. Reasons from discussion 3555: the store size (22.7 MB), a trusted signing root (legacy arbitrators), the loss of privacy by revealing trading relationships, gaming by scammers who sign other accounts from one honest account, poor UX and trade delays.
- The Fiat Payment Witness (the seller signs the buyer's profile ID and the oracle publishes it) and the burned BSQ route through a Burning Man output, both proposed in discussion 3555 in 2025. Not adopted: the 2026-03-05 two-factor statement superseded them for the limits, and no later statement or code uses them.

## Residuals

Each residual below has a cause that this branch cannot remove now, because the removal needs the GA design and a decision of its owner.

- Buyer-only enforcement in BETA. A modified client can skip the tier. It does not bind in BETA, because the rail cap equals the tier.
- Aggregate exposure. The tier bounds each trade, not the number of trades. Until the trade rate limit exists, a buyer with a stolen account can take trades from many sellers in parallel (ADR-0008 Open point 11).
- The rate check is skipped when no oracle answers. The owner's design retries once and then skips the check, to keep trades available. An oracle outage or a denial of service on the oracles removes the rate limit for that period. The amount tier is not affected.
- Oracle trust and backdating. The account age of a Bisq 2 account relies on the oracle clock; the age of an imported account relies on Bisq 1 seed nodes. Colluding oracles defeat the rate limit.
- Per-account salt sybil and griefing. The owner's fix (the first entry per `fingerprintHash` wins) has no code. A peer who knows a victim's payment details could register them first; the owner's answer is a reset by a moderator and a bonded security manager, roles that do not exist for this purpose yet.
- The binding of the fingerprint to the real payment details is checked only after the deposit (Enforcement, GA step 4).
- The two factors use different keys (account hash and profile ID). A wrong join would give a higher tier to the wrong buyer.
- The numbers of the trade-limits simulator are a draft (see GA gates).

## GA gates

- ADR-0008 INV-0008-09: the seller's node refuses a trade above the buyer's tier before it signs the DepositTx, in both roles.
- The trade rate limit is implemented (ADR-0008 GA criterion 3).
- The owner confirms the factor set (including that the reputation score is not an input), that the design of comment 15950369 is current, which setup message carries the attestation, and the tier numbers.

The trade-limits simulator (`MuSigTradeLimitsSimulationController`, line 115) is a draft for these numbers. Its curve is relative to the GA cap: a base of 10% of the rail cap, up to 9 times the base more for an imported witness, up to 9 times the base more for the account age, and a rate limit of `max(1, floor(limit / 1000))` trades. The simulator takes the rail cap of the current release phase (`PaymentMethodBasedAmountLimitsProvider.evaluateLimitInUsd`, lines 172-175). In BETA its base is therefore 10% of the BETA rail cap, 50 USD for SEPA, and not the enforced new-user tier of 500 USD. The numbers belong to discussion #4164.
