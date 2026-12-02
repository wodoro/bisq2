## Specification for the take offer process

Status: the following rules were added by the MuSig completion work. They are Proposed (needs maintainer
ratification):

* under [Offer as root input](#offer-as-root-input): the release phase policy among the checks of the offer, the payment method rule among the checks of the offer and of the maker validator, and the used trade IDs of the trade store
* under [Payment method](#payment-method) and [Amount](#amount): the links to the amount step of a payment method
* under [Price](#price): the reason of a rejection for a missing market price, the age limit of a usable market price, the price bound (its envelope, the refusal at initialization, the block at hand-off) and the offerbook rule which hides the offers of other users outside the bound
* under [Shared offer policy](#shared-offer-policy): the one-way dependency of the take offer package on the create offer package
* under [User-specific trade amount limit](#user-specific-trade-amount-limit): the value and the residual of the limit, the factors of higher tiers, the inputs which no limit or rule uses, and the role of the maker's profile
* under [Wallet affordability check](#wallet-affordability-check): the whole check
* under [Review](#review): the trade fee and the two outcome rules
* under [Handoff to the trade protocol](#handoff-to-the-trade-protocol): the burningman snapshot and trade fee checks; the link to the trigger price

### Offer as root input

The taken `MuSigOffer` is the root input of the take-offer process. It fixes:

* the market
* the `offerDirection`
* the price specification (fixed price, floating price with its percentage, or market
  price; the create-offer process stores a floating price of 0% as a market price, see
  [`create-offer.md`](create-offer.md))
* the amount specification (fixed amount or amount range)
* the payment method specifications for both sides: the Bitcoin side carries a single
  Bitcoin main-chain specification (created by the offer itself), the other side carries
  the maker's selected payment methods
* the offer options. A MuSig offer produced by the current create-offer process
  contains exactly two kinds: one `AccountOption` per maker payment method
  (auto-derived from the maker's account: salted account id, country code, accepted
  country codes, bank id, accepted banks, salted account payload hash) and one
  `CollateralOption` defining the buyer and seller security deposit percentages
  (currently static 25%/25%, not maker-editable). The take wizard reads both kinds:
  the `CollateralOption` (security deposit display on the review step) and the
  `AccountOption` compatibility data (taker account eligibility filtering, see Payment
  method).
  `AccountOption` is additionally consumed at handoff: contract creation embeds the
  maker's salted account payload hash for the selected payment method from it — one
  reason the shape validation below requires one `AccountOption` per selectable
  method. The domain model also carries option kinds the take process does not
  consume (e.g. `FeeOption`); those are ignored. Offers containing option kinds unknown to this
  client fail at protobuf deserialization before any take flow exists — a wire-level
  constraint outside this specification. The shape rules in the validation list below
  apply to the known kinds.

The offer originates from the P2P network and is untrusted input. At initialization the
use case validates it at the trust boundary (per `docs/dev/input_validation_policy.md`):

* the price specification must be resolvable against the selected market (a missing
  market price prevents the take process from starting, see Price)
* a floating price specification must carry a percentage within the create-offer bounds
  (−10% to +50%); an offer outside them could not have been created legitimately and is
  rejected
* a fixed price specification must carry a price quote whose market equals the offer's
  market. This is an integrity rule of every offer (see
  [`../fixed-price.md`](../fixed-price.md)): an offer which breaks it fails at parsing and
  does not reach the take process. The use case keeps its check as a second check.
* a fixed price must lie inside the price bound of the current market price (`FIXED_PRICE_OUT_OF_BOUNDS`, see Price)
* the taker-selectable side (the non-Bitcoin side) must contain between one and four
  payment method specifications, matching the create-offer bounds
* the offer options must contain exactly one `CollateralOption`, with equal buyer and
  seller security deposit percentages within sane bounds (0–100%) — asymmetric deposits
  are not supported by the current protocol and are rejected — and exactly one `AccountOption`
  per taker-selectable payment method (duplicates for a method are rejected — contract
  creation must resolve the maker's account hash unambiguously); offers violating this
  shape are rejected
* the offer must be allowed in this client's release phase (`MuSigOfferPolicy`): in BETA
  and GA only Bitcoin-Fiat markets (`MARKET_NOT_SUPPORTED`; see the create-offer
  specification, "Markets and release phases"), and the security deposit fraction
  must be a whole number of basis points, exactly 25% in BETA and 25% to 50% otherwise
  (`SECURITY_DEPOSIT_NOT_SUPPORTED`). Such an offer still parses and stays listed, but no
  trade is created from it. The maker validator applies the same policy
* the **Bitcoin side** must contain exactly one `BitcoinPaymentMethodSpec` whose payment
  rail is `BitcoinPaymentRail.MAIN_CHAIN`. MuSig settles the Bitcoin leg through its own
  on-chain transactions, so no other Bitcoin settlement rail (e.g. Lightning) is valid
  for this protocol.
* each payment method of both sides must support the currency of its side of the market (rule 1 of [`../payment-methods.md`](../payment-methods.md), `INVALID_PAYMENT_METHOD_SPECS`). An offer which breaks this rule fails at parsing and does not reach the take process. The use case keeps its check as a second check. The maker validator applies the same rule.

In addition to the trust-boundary validation, the take process checks preconditions at
initialization:

* the offer must not have been created by any of the user's local user profile
  identities (own offers are rejected regardless of the currently selected profile).
  The identity is found by the ID of the maker's key (`IdentityService.findAnyIdentityById`),
  not by the whole network ID: the addresses of an identity's network ID change when the
  user adds a transport, while the offer keeps the network ID of its creation
* the offer must list the MuSig protocol among its supported protocol types, otherwise
  it is rejected. `MuSigOffer.verify` enforces this whenever a MuSig offer is read
  (offerbook message, stored own offer, contract, mediation case), so such an offer never
  reaches the take flow (Proposed, needs maintainer ratification)
* if the user has already taken this offer before, taking is still allowed but requires
  an extra confirmation (mirrors Bisq Easy's already-taken dialog; each take creates a
  distinct trade since the trade id includes the take date). "Already taken" means any
  currently persisted trade of this user for this offer id, regardless of trade state —
  open and failed attempts both count; a trade the user has closed is removed from the
  trade store and deliberately no longer triggers the confirmation

The MuSig trade store keeps the id of every trade it had, also after the trade was closed
and removed (`MuSigTradeStore.tradeIds`, field 2). A take offer request whose trade id was
used is a resend or a late copy: the maker drops it before any other check and sends no
error report. The taker does not create a trade with a used id. The "already taken"
confirmation above still counts only the persisted trades.

The offer's amounts are deliberately not validated against the absolute limits at
initialization. The absolute limits are USD-defined and converted at the current market
price, so an honestly created offer can drift outside them through price movement alone.
Instead, the amount limits domain intersects the offer range with the current limits
(see Amount limits), which narrows the takeable range gracefully instead of rejecting
the offer at the door.

If a validation fails, the take process is rejected at initialization: no wizard step is
shown, an error is surfaced to the user, and no partially initialized take state
remains. The Bitcoin side check guards against malformed or malicious offers received
over the network; offers created by the current code satisfy it by construction.

Unlike the create-offer process, market, direction, and price are **not selectable**.
They are derived once at initialization and do not change for the lifetime of the take
process — for price this means the price *specification* is fixed; the *resolved quote*
still follows market price updates (see Price). The only user selections are the
**payment method/account** and, for range offers, the **trade amount**.

#### Shared offer policy

The take offer process uses the rules of the create offer process instead of copies of them: the take offer package (`bisq.offer.mu_sig.use_case.take_offer`) uses the sub-packages `amount`, `amount.limits`, `payment_method` and `price.limits` of the create offer package (`bisq.offer.mu_sig.use_case.create_offer`). The dependency is one way: the create offer package does not use the take offer package. A rule which both processes apply, such as the price bound (`PriceLimits`), therefore has one definition. The offerbook policy (`bisq.offer.mu_sig.MuSigOfferbookPolicy`) also uses `price.limits`, so that the offerbook and the take decide the price bound with the same rule.

Status note: Altcoin-Bitcoin markets are specified throughout this document for congruence with the create-offer specification and are supported by the domain model, but only DEV (dev mode) allows them: BETA and GA allow Bitcoin-Fiat markets only (`MuSigOfferPolicy.isMarketAllowed`). The exit criteria before such a market may open outside DEV are listed in the create-offer specification, section [Markets and release phases](create-offer.md#markets-and-release-phases). They include the per-asset validation of crypto-asset accounts and a fresh market price for the USD based limit conversions.

---

### Direction

The taker direction is the mirror of the maker offer direction. For the taker,
`displayDirection` is the taker's own direction as shown in the take-offer UI, i.e. the
mirror of the maker's `displayDirection`.

* A taker who takes a **SELL** offer in a Bitcoin-Fiat market buys Bitcoin
  (`displayDirection` **BUY**).
* For Altcoin-Bitcoin markets, the same mirroring applies to the Bitcoin-side
  `offerDirection` as defined in the create-offer specification.

The direction determines whether the taker is the **Bitcoin buyer**. The
**user-specific trade amount limit** applies only when the taker is the Bitcoin buyer in
a Bitcoin-Fiat market (i.e. the taken offer has `offerDirection` **SELL**).

#### Dependencies / update triggers

* Direction is derived from the offer at initialization and never changes afterwards.
* No runtime update triggers.

---

### Market

The market is fixed by the offer.

The market determines:

* which side of the offer's payment methods the taker selects from
* account eligibility (accounts must support the market's relevant currency code)
* the conversion rules between USD-defined limits and trade amounts

#### Dependencies / update triggers

* Market is derived from the offer at initialization and never changes afterwards.
* No runtime update triggers.

---

### Payment method

The taker selects exactly **one** payment method out of the methods offered by the maker:

* In **Bitcoin-Fiat markets** the taker selects from the offer's **quote side** (fiat)
  payment method specifications. The base side must contain exactly one specification.
* In **Altcoin-Bitcoin markets** the taker selects from the offer's **base side**
  payment method specifications.

Account rules:

* Only accounts matching the required currency code are eligible. User defined
  (free-form) fiat accounts are not eligible.
* Accounts must also satisfy the compatibility data of the offer's `AccountOption` for
  the method (accepted country codes, accepted banks): an account from a country the
  maker does not accept, or held at a bank the maker does not accept, is not eligible.
  A dimension applies only when the offer's `AccountOption` carries entries for it: an
  empty accepted-countries or accepted-banks list imposes no restriction for that
  dimension (non-country and non-bank payment methods store empty lists by
  construction). Bisq 1 applies the same kind of filtering (offers restricted to
  specific banks, for example for lower transfer fees).
* If no eligible account exists for a chosen payment method, a popup prompts the user
  to create one. The method stays clickable — choosing it triggers the account-creation
  prompt — but the take cannot proceed with it until an eligible account exists. This
  applies in every path, including a single-method offer where the taker has no
  account yet. The disabled-with-reason rule below stays amount-range-scoped: methods
  failing the amount rule are disabled, methods lacking only an eligible account are
  not.
* If multiple eligible accounts exist for the selected method, a dropdown is shown.
* If exactly one eligible account exists, it is selected automatically.
* If exactly one eligible account exists in total across the offered methods, its
  payment method and account are preselected (as in the create-offer specification; the
  payment step is still shown unless the bypass below applies).

Step bypass:

* If both side specification lists of the offer contain exactly one payment method,
  the taker-side method is determined (quote side in Bitcoin-Fiat markets, base side in
  Altcoin-Bitcoin markets). If exactly one eligible account exists for that method, the
  payment step is skipped and the method and account are applied automatically. In all
  other cases the payment step is shown.

Payment method selection affects the **payment-method-specific amount limit**: for range
offers, the effective maximum is bounded by the rail limit of the **selected** method
(not by the strictest method of the offer, which already bounded the maker's range).

A payment method is selectable only if choosing it yields a non-empty effective amount
range (for fixed amount offers: only if it admits the fixed amount). Methods failing
this are shown disabled with the reason. Only if no offered method qualifies is the
offer untakeable (see Amount limits). A method with an amount step (HalCash) whose step
admits no amount of the offer is disabled in the same way. Proposed (needs maintainer
ratification), see [`payment-method-amount-step.md`](payment-method-amount-step.md).

The selection is constrained to the offer's payment method specifications. Downstream,
contract creation accepts the spec as passed and the peer verification only compares
the two parties' contracts for equality — neither checks membership against the offer —
so the use case is the enforcement point for the membership guarantee stated in
Handoff.

#### Dependencies / update triggers

* The selectable methods and eligible accounts are derived from the offer and the
  account service at initialization.
* Changing the selected payment method or account requires updating the
  payment-method-specific amount limit.
* When the payment-method-specific amount limit changes, the effective amount limits and
  the clamped trade amount must be recomputed.

---

### Price

The price is fixed by the offer and not selectable.

The offer's price specification is resolved to a **price quote** at initialization:

* **Fixed price**: used as stored in the offer.
* **Floating price**: current market price adjusted by the stored percentage.
* **Market price**: current market price.

A current market price is required for every take process, regardless of the price
specification kind: fixed price offers need no market price for quote *resolution*, but
the USD-defined limit conversions and the trade handoff require one. If no market price
is available, the take process cannot proceed and an error state is surfaced instead of
a partially initialized flow. A market price, the one of the offer market as well as the
BTC/USD price of the USD-defined limits, counts as available only while it is positive and
younger than 12 hours (`MarketPrice.isValidDate`, the age which the maker validator accepts
for both): the store also holds persisted prices of any age, which can be far from the market
after the node was offline. Without a usable price of the offer market the reason is the
missing market price (`NO_MARKET_PRICE`). With a usable price of the offer market and a missing
or too old BTC/USD price the reason is the missing BTC/USD price (`NO_BTC_USD_MARKET_PRICE`):
the header and the review then show a current price of the offer market, so the text of that
reason says that the amount limits cannot be checked without a current BTC/USD reference price.
The age is counted from the timestamp of
the price itself. The network accepts a timestamp up to two hours ahead of the local clock
(`NetworkDataValidation.validateDate`), so a price can stay usable for up to about 14 hours
after it arrives. An offer whose amounts cannot be
computed for another reason (an unknown amount specification, or an overflow at the
resolved price) is rejected as an invalid offer.

The resolved price quote is used to calculate the **passive amount** from the active
amount and to convert USD-defined limits.

The take process applies two price rules, the deviation warning and the price bound:

* The take process shows a **deviation warning** when the resolved price quote deviates from the current market price by more than a configurable threshold, a user setting with a 10% default. The mechanism mirrors Bisq 1's deviation warning (Bisq 1 defaults to 15%); the 10% default is the product choice here. The setting is distinct from the existing max-trade-price-deviation setting (Bisq Easy's peer-price tolerance, 5% default); implementations must not reuse that knob. The warning is keyed on the resolved quote, so it applies regardless of price-specification kind. The warning informs; it does not block the take.
* The **price bound** is the envelope of the create offer process: from -10% to +50% of the current market price, both ends inclusive (`PriceLimits.rangeFor`, the same range which the create offer process uses for the price it lets the maker choose). A floating price outside the percentages -10% to +50% violates the bound for every market price and is rejected as described in [Offer as root input](#offer-as-root-input). A fixed price is checked against the range of the current market price of the offer market. `PriceLimits.evaluate` is the only check which depends on the market price, and every caller uses it:
  * At initialization the take process rejects a fixed price outside the bound (`FIXED_PRICE_OUT_OF_BOUNDS`) with a text which names the bound and says that the offer can be taken again when the market price comes closer. No take state remains.
  * The market price is client-local and can change while a take is open, so the bound is evaluated again at every hand-off with the market price of that moment. While a fixed price is outside it, the confirmation is blocked with the same text and the hand-off is empty; the block lifts when the market price comes back, following the background-change rules in Amount limits. The price block takes precedence over an amount block, and a missing market price blocks with its own reason. A take process without an offer (not initialized, or closed) blocks as an invalid offer.
  * Without a usable market price (none, a price which is not positive or is 12 hours old or older, or one whose range does not fit the monetary type) the bound is not decided. The take fails closed with the missing market price reason, at initialization and at every hand-off; the hand-off checks the age of the offer market price and of the BTC/USD price itself, as a price can become too old while no newer one arrives. A missing or too old BTC/USD price blocks with the missing BTC/USD price reason, after the check of the offer market price and before the price bound. The offerbook does not hide the offer for that reason.
* The price bound takes precedence over the warning: an offer outside it is rejected or blocked outright, with no warning dialog; the warning covers deviations between the user threshold and the bound.

The MuSig offerbook applies the same bound (`PriceLimits.evaluate` with the current market price of the offer market) to its offer table and to the offer counts of its market list and of the market table of the create offer wizard:

* An offer of another user whose price is outside the bound is not listed, as the take refuses it. It is listed again when the market price comes closer. The market list counts only the listed offers.
* The user's own offers (of any of the user's identities, as the own offer check above) are always listed. An offer of an active (not retired) own identity, found by the key ID as well (`IdentityService.findActiveIdentityById`), is shown as the user's offer, with the row actions of an own offer instead of a take button; outside the bound it carries a marker whose tooltip says that the clients of other users hide it and refuse to take it, and that a modified or older client can still take it.
* Without a usable market price (as defined above, including its age) the bound hides no offer.
* The offerbook decides the bound, including the age of the market price, when a market price arrives and when an offer is added or removed; the offer table also when the shown market or a filter changes. A price which becomes 12 hours old while none of these happens keeps the earlier decision until the next one. This can keep an offer hidden longer, never list one too early, and the take checks the age itself and fails closed.

The price bound is a rule of the taking client. The maker validator does not check it for a fixed price: `MuSigTakeOfferRequestValidator.validatePriceTolerance` uses the fixed price as it is and reads no market price for it. A modified or older client can therefore take an offer outside the bound, at the price which the maker set. The texts state this and do not promise more. A check by the maker would remove this, but it changes what a maker accepts (a maker without a fresh market price, or with a market price on the other side of an edge, would refuse takes of fixed price offers), so it is an open decision for the maintainers.

The values -10% and +50% are the proposal of this specification; the final values are a product confirmation item.

#### Dependencies / update triggers

* Price resolution depends on the offer's price specification and the current market
  price at initialization.
* If the market price updates while the take process is open, the resolved quote for
  floating and market price offers is refreshed and passive amounts and USD conversions
  are recomputed. The entered (active) amount is treated as the stable value.
* Market price updates re-evaluate the deviation warning and the price bound while the process is open. The offerbook evaluates the bound again at every market price update.

---

### Amount

For **fixed amount** offers no amount selection exists. The trade amount is the offer
amount; the passive side is derived from the resolved price quote. The amount step is
skipped. If the fixed amount lies outside the effective amount limits (for example above
the taker's user-specific trade amount limit), the offer **cannot be taken**: the take
process is rejected and the reason is surfaced to the user. The amount of a fixed offer
is never clamped, as that would change the maker's offer.

For **range amount** offers the taker selects the trade amount within the effective
amount limits:

* Input via text or slider.
* When the amount step opens, the trade amount is initialized to the midpoint of the
  effective range (rounded on the non-Bitcoin side in Bitcoin-Fiat markets).
* Input can use the **Bitcoin side** or the **non-Bitcoin side**; the passive amount is
  calculated automatically from the resolved price quote.
* Changing the active input side requires recomputing input amount limits and slider
  mapping.

The taker never changes the range bounds; the selection is always a single value inside
the computed effective range. If that computed range collapses to a single value —
either because the intersection with the limits squeezes it to a point, or because
minimum and maximum become indistinguishable at display precision (compared on the
rounded non-Bitcoin side value in Bitcoin-Fiat markets) — there is nothing to select:
the amount is treated as fixed at that value and the amount step is skipped.

While the selected payment method has an amount step (HalCash), the trade amount is a
multiple of it on the non-Bitcoin side. Proposed (needs maintainer ratification), see
[`payment-method-amount-step.md`](payment-method-amount-step.md).

#### Dependencies / update triggers

* Amount depends on the offer's amount specification.
* Amount depends on the resolved price quote.
* Amount depends on the effective amount limits.
* Changing the selected payment method affects the amount indirectly through the
  effective amount limits.

---

#### Amount limits

The take-offer amount limits sub-domain consists of:

* `offer amount range` (the base range; per Offer as root input, the offer amounts are
  deliberately not re-validated against the absolute limits at initialization — drift
  is handled by this intersection)
* `absolute amount limits` (the same USD-defined bounds as in the create-offer
  specification)
* `payment-method-specific amount limit` (rail limit of the taker's selected method)
* `user-specific trade amount limit`
* `effective amount limits`

The effective range is the intersection of the offer amount range with the absolute
limits, the payment-method-specific limit and, when applicable, the user-specific
limit.

If the intersection is empty at initialization, the offer **cannot be taken**: the
take process is rejected and the reason is surfaced to the user. If a background
update empties it while the process is open, confirmation is blocked instead (see
below) — the flow is never closed automatically. For fixed amount offers the same
rules apply when the fixed amount lies outside the effective limits (see Amount).

These rules also apply while the take process is open. Changes fall into two classes:

* **User-initiated changes** (switching the payment method or the active input side):
  the selected amount is clamped visibly into the new effective range — the user acted
  and sees the result immediately. This is what the "clamped trade amount"
  recomputation in the Payment method triggers refers to.
* **Background changes** (market price updates): the selected amount is never silently
  clamped. The recomputation re-validates the selected amount and the effective range;
  if they become invalid (empty range, or a fixed amount falling outside the limits),
  confirmation is blocked and the reason is surfaced; the block lifts if a later update
  restores validity. The flow is never closed automatically. The maximum price
  deviation bound is re-validated under the same rules (see Price).

##### Dependencies / update triggers

* the `offer amount range`'s USD and passive-side conversions require recomputation on
  market price updates; the range as stored in the offer's amount specification itself
  never changes.
* `absolute amount limits` require update on market price updates (USD conversion).
* `payment-method-specific amount limit` requires update when the selected payment
  method changes and on market price updates.
* `user-specific trade amount limit` requires update on market price updates
  (direction and market are fixed for a take process).
* `effective amount limits` require update when any of the above change.

The USD conversions use the current market price directly, so these triggers fire for
every price specification kind — including fixed price offers, whose resolved quote
never changes.

The absolute, payment-rail, and user-specific limits are internally defined in **USD**
with the same conversion rules as the create-offer specification. The offer amount range
is denominated as stored in the offer's amount specification and is converted via the
resolved price quote where needed for the intersection.

##### User-specific trade amount limit

Applies when the **taker is the Bitcoin buyer in a Bitcoin-Fiat market** (taken offer
direction **SELL**). Not applied in Altcoin-Bitcoin markets or when the taker sells.

The absence of a seller-side cap is deliberate: MuSig buyer limits protect against
buyer bank chargebacks, unlike Bisq Easy where reputation protects buyers from
malicious sellers. Do not reintroduce a seller-side reputation cap here.

Rules (based on the create-offer specification, with the offer range as the base; the
below-minimum case deliberately diverges from the create side — the maker can adjust
their range, the taker cannot):

* If the user-specific limit lies between the pre-user minimum and the pre-user maximum
  (the bounds of the offer ∩ absolute ∩ payment-method intersection), it becomes the
  effective maximum.
* If above the pre-user maximum, it has no effect.
* If below the pre-user minimum, the intersection is empty and the offer cannot be
  taken (see above) — the limit is never relaxed to meet the minimum.

UI behavior:

* The slider's base range is the intersection of the offer range with the absolute and
  payment-method limits (the pre-user range); hard limits are never displayed as
  reachable.
* A **restricted slider track** indicates the user-specific limit within that base
  range.
* Slider interaction is capped at the user-specific limit.
* Under the amount, an info line names the limit ("You can trade up to ...") with a
  "Learn more" link which opens the limit overlay. The overlay content follows the create
  offer overlay (create-offer.md, User-specific trade amount limit): it names the limit,
  says that it follows the chargeback risk of the payment method and that the age of the
  payment account does not raise it in this release
  (`MuSigTradeAmountLimitsPolicy.ACCOUNT_AGE_TIERS_ACTIVE` is false), and offers no
  reputation button and no link to the reputation wiki page, as the reputation does not
  change this limit. The value is the domain value
  (`TakeOfferAmountService.getUserSpecificTradeAmountLimit`) in the active input currency,
  formatted as the info line formats it. Without a user-specific limit (a seller, or a
  market which is not a Bitcoin-Fiat market) the info line, the link and the overlay text
  are empty.
* The amount step, and with it the info line and the overlay, exists only for a range
  offer whose effective range stays open after the user-specific limit
  (`TakeOfferUseCase.shouldShowAmountStep`). A fixed amount offer and a range which
  collapses to one amount skip the amount step. The review step then shows the amount
  but no user-specific limit. If the amount is outside the effective limits, the
  confirmation is blocked with the validation warning of the amount limits (see
  Amount limits), and with the one of the amount step for a fixed amount which is no
  multiple of it (rule 9 of [`payment-method-amount-step.md`](payment-method-amount-step.md)).

Value: without an attested account age the limit is the new-user tier, 10% of the GA
rail cap of the selected payment rail; without a selected rail it is the tier of the most
restrictive fiat rail (fail closed). It never exceeds the rail cap. In BETA the phase cap
equals this tier on every rail.

The data source for higher tiers is the buyer trade-limit concept discussed in [discussion #4164](https://github.com/bisq-network/bisq2/discussions/4164) (trade-rate and amount limits derived from the payment rail, the account age and the imported Bisq 1 signed account age witness, backed by oracle attestations; a security deposit boost appears in the concept overview but is not yet part of the technical rule set). The buyer limit follows the rail class and the account age (ADR-0008 D4). Until that concept is finalized the code uses only the new-user tier, shared with the create-offer side. The factors, their stores and the planned enforcement are in [`chargeback-protection.md`](chargeback-protection.md).

The reputation score is not an input of any MuSig amount limit, take rule or maker validation (this follows the owner statement of 2026-03-05 and is not yet confirmed, see [`chargeback-protection.md`](chargeback-protection.md#factors)); the peer's profile and reputation on the offerbook, pending trade and closed trade screens are informational only.

The maker's user profile is part of the offer (`makersUserProfileId`). The ban and ignore checks use it: the take flow refuses a maker whose profile is banned or ignored (`MuSigService`), and the offerbook shows an offer of an ignored profile dimmed with a take button that explains why it cannot be taken (`MuSigOfferListItem.isMakerIgnored`).

Residual: the tier is enforced by the buyer's own client only. The maker checks the rail
cap of the release phase, not the tier, so a modified buyer client can take up to the
rail cap; seller side enforcement is GA work (ADR-0008 D4). The tier is converted with
the last known rate of the market; before any rate of the market is known no tier is
set (fail soft, `AmountLimitsProvidersFailSoftTest`).

##### Wallet affordability check

Affordability is deliberately not an amount-limits provider: the amount step never
bounds the taker by the spendable balance, so a user without funds can walk through the
whole flow. The check runs at the very end instead, at confirmation, before the trade is
created:

1. `MuSigTakerFunding.requiredSats` computes the funds which the taker commits to the
   deposit transaction: the taker's security deposit, the taker's trade fee and, when the
   taker is the Bitcoin seller, the trade amount. The mining fee of the deposit
   transaction is not included, as its size depends on the coins which musigd selects;
   musigd refuses a deposit which the wallet cannot pay.
   The check adds the taker's Redirect reserve (ADR-0003 D4 (e)): the deposit
   transaction creates it in the taker's wallet, and it stays held until the trade ends.
   Before the fee rate agreement the taker does not know the prepared tx fee rate, so the
   review counts the least reserve which the take can need:
   `MuSigTradeService.getMinimumRedirectReserveOfANewTake`, the reserve at its minimum rate
   (12,500 sat/kwu) for the receiver bound of the newest usable burningman snapshot, the one
   which the take fixes (`MuSigRedirectReserve`, a copy of bisq-musig `fees.rs`
   `reserve_amount`). So the check refuses only a take which musigd would refuse. The minimum
   is the exact reserve while the agreed prepared rate stays below 3,125 sat/kwu
   (12.5 sat/vB), as the reserve rate is four times the prepared rate. Above it the reserve
   grows linearly with the rate: for n = 5 receivers and a prepared rate of 10,000 sat/kwu it
   is 79,120 sat, against 24,725 sat at the minimum. A wallet between the two passes the
   review, and musigd refuses the take at `GetNonceShares` (step-failures.md rule 5, the
   hour of `UNFUNDED_SETUP_GRACE`). The upper end of the taker's own prepared range would
   give an upper bound, but the review has only the constant `MuSigFeeRateProvider`; the
   developers decide whether the review reads a live rate.
2. The wallet must be open and must have reported its balance. Otherwise confirmation is
   blocked with a popup which asks the user to open the wallet.
3. The spendable balance (`BalanceBreakdown.spendable`) must be at least the required
   funds and the reserve. Otherwise confirmation is blocked with a popup which names both amounts and
   links to the wallet receive screen.
4. Until the wallet reports that it completed its sync (`WalletService.getWalletSynced`,
   see `wallet-state.md` rule 9), confirmation is blocked also when the balance is enough.
   A wallet which
   has not scanned the chain to its end may still count a coin which a later block spent;
   musigd could fund the deposit with it, and the DepositTx would never confirm. The popup
   says that the balance may not be complete and that some coins may be spent already,
   names both amounts and asks the user to wait for the sync. The trade service holds the
   same rule itself: `MuSigTradeService.takerCreatesProtocol` refuses the take with
   `MuSigTakeOfferRefusedException` reason `WALLET_NOT_SYNCED` before any trade exists, so
   no other caller can take from a wallet which has not completed its sync. The review
   reaches that refusal only when the wallet changed after its check (it closed or was
   opened again), and shows the popup of rule 2.
5. Without a wallet service (wallet disabled) the check is skipped, and musigd refuses an
   unfunded deposit.
6. An amount whose funds cannot be computed (not positive, or an overflow) is refused with
   the amount limits popup. `MuSigTakerFunding.check` decides rules 2, 3, 4 and 6; the review
   controller only maps its refusal to a popup.

##### Maker funds check

The maker checks its own funds when it admits a take offer request
(`MuSigTakeOfferRequestValidator.validateMakerFunds`), after the sync check of
step-failures.md rule 16, the economics and the fee rate ranges, and after it validated the
burningman snapshot and the offer, before it creates the trade, any key or any daemon call:

1. The required funds are what the maker commits to the deposit transaction, computed from
   the maker's own offer which the offer validation returned, not from the copy in the
   taker's contract (`MuSigTakerFunding.committedSats`: its security deposit, its trade fee
   and, when it is the Bitcoin seller, the trade amount), and its Redirect reserve at the lowest prepared tx
   fee rate of the taker's range in message A, for the receiver bound of the validated
   snapshot. The agreed rate lies in that range and the reserve grows with the rate, so this
   is the least reserve which the setup can need.
2. The spendable balance which the wallet reported last must be at least the required funds.
   Otherwise the maker rejects the request with `OFFER_NOT_AVAILABLE`, as for the sync, and
   logs it without amounts.
3. Without a reported balance (no wallet service, or no report yet) the maker does not
   refuse; musigd refuses an unfunded deposit at `GetNonceShares` (step-failures.md rule 5).
4. The balance is the last one which the wallet reported. It is used only while the wallet
   counts as synced: a closed wallet or a new musigd instance sets the sync report to false,
   and the maker then refuses every request by the sync check first (step-failures.md
   rule 16). After a new sync the balance of the last report counts until the next balance
   poll changes it. The balance is not cleared at a sync loss: the wallet reports a balance
   only when it changes, so a cleared balance would stay empty for a maker whose balance
   did not change, and the check would never run again.

Reasons: musigd refuses a maker which cannot fund the setup only at `GetNonceShares`, and
the setup then waits `UNFUNDED_SETUP_GRACE` before the taker hears of it. The check at
admission answers the taker at once and creates no trade. It runs once per trade ID, so a
rerun of `GetNonceShares`, which musigd answers from the coins which it already reserved,
is never refused by it. The generic failure tells the taker no more about the maker's
balance than a setup which does not go on.

Privacy: the answer comes at once, so a taker learns from it whether the maker's spendable
balance covers the commitment of the requested amount plus the reserve at the bottom of the
taker's prepared range. Both inputs are the taker's choice: with requests for other amounts
of a range offer, or other prepared ranges, a taker can narrow down the maker's spendable
balance, and see when other setups hold the maker's coins. Requests cost nothing but a user
profile. Without this check the same answer came only after the hour of
`UNFUNDED_SETUP_GRACE` and cost a waiting setup.
- Why it is not removed now: a rate limit per profile does not hold, as profiles are free,
  and a delay hides the time of the answer, not the answer.
- What removes it: a check whose inputs the taker cannot choose, for example the
  commitment of the offer's minimum amount plus the reserve at the minimum rate (the bound
  of the taker review). The answer is then one bit per offer and snapshot. It costs the
  fast answer for a larger take and for a high prepared rate, which fall back to the hour
  of `UNFUNDED_SETUP_GRACE`.
- Who decides: the developers; recommended: the fixed check before BETA.

Limitations:

- The balance is the one which the wallet reported last. Two requests which the maker
  admits before musigd reserved the coins of the first one both pass; musigd then refuses
  the second at `GetNonceShares`.
- The maker's user does not see a rejected request. An offer which the wallet cannot fund
  stays published, and each taker gets `OFFER_NOT_AVAILABLE`. What would remove it: a
  notice to the maker, or a funds check when the maker publishes the offer and when its
  balance changes. Who decides: the developers.

Residual: the check uses the balance which the wallet reported last. An older daemon (it
sends no `open` field) reports the sync only through `ready`, so its `ready` false refuses
the take by rule 4 (`wallet-state.md` rule 9).

---

### Review

The review step summarizes the trade before confirmation:

* trade amounts on both sides (to send / to receive from the taker's perspective)
* the resolved price and its details, and for a market whose market price may be a street rate
  (`StreetPriceMarkets`, currently BTC/ARS; the price node can fall back to the official rate) a notice that the
  market price may be based on the street rate and can differ from the official rate; the notice is information only
  and changes no check
* the taker's payment method and account
* the security deposit derived from the offer's collateral option
* the taker's trade fee and the mining-fee payer (the Bitcoin seller pays the mining
  fee)
* one sentence on what the taker locks in the multisig escrow until the trade is
  completed: the security deposit when the taker buys Bitcoin, and the sum of the
  trade amount and the security deposit when the taker sells Bitcoin

The security deposit row and the escrow sentence follow the trade amount and the price
while the review is shown. The escrow sentence comes from `MuSigTakerFunding.escrow`, the
rule of the wallet affordability check, so it agrees with the funds the check requires.
The row comes from `OfferAmountUtil.findSecurityDepositAsBTC`. Both compute the deposit
with `MuSigSecurityDeposits.computeDeposit` from the offer's deposit fraction, and the
review opens only for an offer whose buyer and seller deposits are equal, so the row and
the sentence show the same deposit. An amount whose escrow cannot be computed shows no
sentence; the handoff refuses it.

The review shows the taker's trade fee from `MuSigTradeFee.compute` for the selected
Bitcoin amount, the rule the protocol pays in the DepositTx (see
`docs/specifications/trade/mu-sig/trade-fee.md`), so the review never shows a value
the trade does not pay. The fee follows the actual trade amount of range offers. An
amount without a valid fee (fees above the cap) shows `N/A`, and the handoff refuses
it. With the current, unratified schedule the fee is 0. The trade details show each
trader's own fee and its share of the Bitcoin amount from the same rule.

The confirm action starts the trade. The review step owns the take-offer outcome
handling: send timeout, success state, error and peer-error reporting, and the expected
rejection flows (banned or rate-limited profiles, no mediator, no arbitrator). Their
concrete UX is controller behavior and not specified here, but every synchronous or
asynchronous failure must leave the flow in a state where the taker can retry or close.

Two rules of the outcome are specified:

* The take counts as sent from the moment the confirmation passed its checks, before the
  trade is created, so that a second confirmation cannot create a second trade. A
  failure before the protocol started makes the take confirmable again.
* The success state means that the maker answered: the taker's trade left
  `TAKER_INITIALIZED_TRADE` for a state which is not final
  (`MuSigTradeState.isTakeOfferAnsweredByMaker`), which happens only with the maker's
  message B. Without an answer within 150 s the review warns that the maker may be
  offline and leaves the take; a request which went to the mailbox can still get its
  answer later, and the trade then continues in the open trades. The 150 s are the
  bound of `ConfidentialMessageService` for a direct send (connection timeout 120 s)
  before it stores the message in the mailbox.

---

### Handoff to the trade protocol

The take-offer use case ends when the taker confirms on the review step. At that point
the use case hands the trade domain (`MuSigService.takerCreatesProtocol`) a fully
validated input set:

* the taken offer
* the trade amounts on both sides, consistent with the resolved price quote and inside
  the effective amount limits
* the taker's selected payment method specification — the offer's specification object
  passed on as-is (all fields, e.g. `saltedMakerAccountId`), never reconstructed from
  the payment method; selection picks one of the offer's specification objects, so
  equality with the offer holds by construction
* the taker's selected account, which belongs to the selected payment method and
  satisfies the account eligibility rules (currency support, not user-defined,
  compatible with the offer's `AccountOption` data — see Payment method)
* the offer's price specification, passed through unchanged, plus the market price at
  take time (both stored in the contract); the resolved price quote is use-case-internal
  — it drives the amount and limit calculations but is not handed off and is never
  converted into a different price specification. The market price handed off must be
  the same snapshot against which the amounts were last validated at confirmation;
  fetching a fresh price inside the handoff can store a price inconsistent with the
  contract's own amounts

The trade domain adds the reference to its newest usable burningman snapshot to the
contract (see `docs/specifications/trade/mu-sig/burningman-receivers.md`) and checks the
trade fee setup guard and the SwapTx coverage rule (see
`docs/specifications/trade/mu-sig/trade-fee.md`). If either fails it refuses the take
with `MuSigTakeOfferRefusedException` (`NO_BURNINGMAN_SNAPSHOT` or
`TRADE_AMOUNTS_NOT_SUPPORTED`) before any trade exists, and the review shows the reason.

The trade sends each trader's account payload whole to the peer, and it is part of the
contract hash. A payload which carries a secret that must not go to the peer
(`AccountUtils.canShareWithPeer` is false: a Monero account which stores the private view
key of its wallet, as an account imported from Bisq 1 with subaddresses can) is refused
on both sides before any trade exists:

* The taker: `MuSigTradeService.takerCreatesProtocol` refuses the take with
  `MuSigTakeOfferRefusedException` (`ACCOUNT_SECRET_NOT_SHAREABLE`), and the review shows
  a popup which names the stored private view key as the cause and asks the user to create
  a new Monero account, which stores no private view key.
* The maker: when the maker admits a take request, it refuses the request if its own
  account for the offer's payment method carries such a secret. The taker gets the same
  generic answer as for a removed account (`OFFER_NOT_AVAILABLE`), and the maker logs the
  cause without the payload. No trade and no setup admission is stored.

The rule applies when a trade is created. A trade which an earlier development build
created with such a payload, and which has not yet sent its account payload, still sends
it. MuSig has not been released, so no released build can hold such a trade.

The maker also refuses a take request for an offer with a trigger price while a fresh
market price meets it, or while no fresh market price exists, with the same generic
answer (`OFFER_NOT_AVAILABLE`). The trigger price is a local setting of the maker, so the
take process cannot check it. Proposed (needs maintainer ratification), see rule 15 of
[`trigger-price.md`](trigger-price.md).

These guarantees are established at the use-case boundary; the trade protocol and the
musigd backend are outside the scope of the take-offer process and must not need to
re-derive or correct any of these values. The trade fee is not part of the handoff
data: both traders derive it from the contract (see Review).
