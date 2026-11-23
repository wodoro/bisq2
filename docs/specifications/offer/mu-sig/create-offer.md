## Specification for the create offer process

Status: the following rules were added by the MuSig completion work. They are Proposed (needs maintainer
ratification):

* under [Payment method](#payment-method): the new-user tier of the user-specific trade amount limit, the absolute
  maximum per MuSig release phase, and the refusals to publish (`MuSigOfferPolicyException`,
  `NoUsableBurningmanSnapshotException`)
* under [User-specific trade amount limit](#user-specific-trade-amount-limit): the content of the limit overlay
* under [Direction](#direction): the roles paragraph (Bitcoin-side buyer and seller on every market)
* under [Market](#market): the section [Markets and release phases](#markets-and-release-phases) and its exit criteria, including the payment method rule of Bitcoin-Fiat offers and the market lists of the offer screens. Its subsection [UX shape options for non-fiat markets](#ux-shape-options-for-non-fiat-markets) lists options and sets no rule
* under [Amount](#amount): the section [Amount display precision](#amount-display-precision)

The list of the three stored price specifications under [Price](#price) was also added. It records the existing
behavior of `PriceSelection` and adds no rule.

### Direction

The user can select **BUY** or **SELL**.

Terminology:

* `displayDirection` is the direction shown to the maker in the create-offer UI.
* `offerDirection` is the direction stored in the offer and is always expressed from the Bitcoin side.
* For Bitcoin-Fiat markets, `displayDirection == offerDirection`.
* For Altcoin-Bitcoin markets, `offerDirection == displayDirection.mirror()`.

Examples:

* In Bitcoin-Fiat markets, `displayDirection` **BUY** means buying Bitcoin with Fiat.
* In Altcoin-Bitcoin markets, `displayDirection` **BUY** means buying Altcoin with Bitcoin. The stored `offerDirection` is therefore **SELL** from the Bitcoin side.

For takers, the direction is mirrored from the maker offer direction. A taker who wants to buy Bitcoin from a Fiat offer is looking for maker offers with direction **SELL**.

Roles: the buyer and the seller of a MuSig trade are the Bitcoin buyer and the Bitcoin seller on every market. `offerDirection` and the trade roles derive from it; `displayDirection` is a label only. In an Altcoin-Bitcoin market the user who buys the altcoin pays with Bitcoin, so this user is the Bitcoin seller: they lock the trade amount plus the seller deposit in the escrow and receive the altcoin (INV-0007-08 of ADR-0007). The mapping is `Direction.displayDirectionToOfferDirection`. The side which carries the Bitcoin main-chain payment method is derived from the market (bisq2#4398): the base side when Bitcoin is the base currency, otherwise the quote side. Altcoin-Bitcoin markets stay unreachable outside DEV, because `MuSigOfferPolicy` allows BTC/fiat markets only in BETA and GA.

Tests: `MuSigOfferTest`, `MuSigOfferWireTest` (exchanged side lists are rejected at parsing).

The selected direction impacts the **user-specific trade amount limit** only when `offerDirection` is **BUY** in a Bitcoin-Fiat market.

#### Dependencies / update triggers

* Direction is a root input and does not depend on another create-offer sub-domain.
* Changing direction requires updating the **user-specific trade amount limit**.
* When the effective amount limits change because of direction, amount slider restrictions and user-specific limit visualization must be refreshed as well.

---

### Market

The user can select either a **Bitcoin-Fiat market** or an **Altcoin-Bitcoin market**.

The selected market affects:

* available payment methods
* default price quote
* trade amount limits
* whether a user-specific trade amount limit can apply

#### Dependencies / update triggers

* Market is a root input and does not depend on another create-offer sub-domain.
* Changing market requires updating payment-method eligibility and auto-selection.
* Changing market requires updating price state.
* Changing market requires updating price limits.
* Changing market requires updating amount limits.
* Changing market requires resetting the default trade amounts and refreshing derived amount input limits.

#### Markets and release phases

Which markets a MuSig offer may use depends on the release phase (`MuSigReleasePhase`). `MuSigOfferPolicy.isMarketAllowed` is the one source for the create flow, the take flow and the maker validator (INV-0008-07 of ADR-0008), and every phase first requires a Bitcoin leg.

| Phase | Allowed markets |
|---|---|
| BETA (the phase the release ships with, `MuSigReleasePhase.RELEASE`) | Bitcoin-Fiat markets only (`Market.isBtcFiatMarket`) |
| GA | Bitcoin-Fiat markets only |
| DEV (dev mode only) | every market with a Bitcoin leg, so that Altcoin-Bitcoin and stablecoin markets can be tested |

The rule fails closed: a release that moves `MuSigReleasePhase.RELEASE` from BETA to GA opens no altcoin or stablecoin market. Opening one needs a change of the policy, its tests and an ADR. A stablecoin market such as `BTC/USDT` is not a Bitcoin-Fiat market, because its quote currency is not an ISO fiat currency. The reason is ADR-0008 D1 (musig repository, `concept/decisions/0008-limits-deposits-activation.md`): outside Bitcoin-Fiat markets no user-specific limit applies and a non-fiat rail gets the full cap. The MuSig completion work amended ADR-0008 D1 to "BETA and GA allow BTC/fiat markets only" and resolved its Open point 12 (GA altcoin markets stay excluded); the amendment is a proposal that needs ratification.

Tests: `MuSigOfferPolicyTest` (`betaAndGaAllowOnlyBtcFiatMarkets`, `devAllowsEveryMarketWithABitcoinLeg`, `betaAndGaRefuseAnAltcoinOfferWithATypedRejection`), `MuSigTakeOfferRequestValidatorTest.betaAndGaRefuseAMarketThatIsNotBtcFiat`, and `MarketTest` for the markets that are not Bitcoin-Fiat markets.

Outside DEV, the fiat side of a Bitcoin-Fiat offer carries fiat payment methods only (`MuSigOfferPolicy.arePaymentMethodsAllowed`, rejection `PAYMENT_METHOD_NOT_SUPPORTED`). The trade amount limits are defined per fiat rail, so a non-fiat rail on that side would get the full cap. The create flow refuses to publish such an offer, the take flow rejects it at initialization, and the maker validator refuses its take request. Rule 1 of [`../payment-methods.md`](../payment-methods.md) already refuses the non-fiat methods of today, because their currency is their own asset; this rule also holds for a future non-fiat method which lists a fiat currency.

The offerbook and the create offer wizard list only the markets which the phase allows (`MuSigAllowedMarkets`, which applies `MuSigOfferPolicy.isMarketAllowed`):

* With Bitcoin-Fiat markets only (BETA and GA), the offerbook shows the market type as a plain title: no menu, no chevron, no "Other markets" item. The wizard shows no market type table.
* A stored market or market type which the phase does not allow falls back to the last selected Bitcoin-Fiat market, or to the default Bitcoin-Fiat market when none is stored.
* DEV shows both market types as before.

Tests: `MuSigOfferPolicyTest` (the payment method rule in BETA, GA and DEV), `TakeOfferUseCaseTest.nonFiatPaymentMethodOnTheTakerSideIsRejectedOutsideDev`, `MuSigTakeOfferRequestValidatorTest.betaAndGaRefuseANonFiatPaymentMethodOnTheTakerSideOfABtcFiatOffer`, `MuSigOfferbookMarketPhaseTest` and `MuSigCreateOfferDirectionAndMarketPhaseTest` (market lists, plain title, fallback, BETA and DEV).

Exit criteria before any market that is not a Bitcoin-Fiat market may open outside DEV:

1. Concept bisq2#4135 is final, including the stablecoin model (an own market, or a fiat payment method; for the fiat payment method a deliberate chargeback risk class and rail factor).
2. Each market has a price source with staleness handling. The MuSig create and take paths already refuse without a fresh market price; BSQ has no price source yet.
3. Each listed asset has an address validator, and the account form uses it.
4. A new ADR sets the altcoin cap and a rule for new accounts (ADR-0008 Open point 12).
5. A signed asset ban or an equivalent emergency stop exists.
6. The Bitcoin-side buyer and seller mapping of Altcoin-Bitcoin markets is tested. The offer domain part is tested (`MuSigOfferTest` and the roles paragraph under [Direction](#direction)). The desktop offer screens (offer list, payment step of the take wizard, offer details dialog) take the taker side from `MuSigOffer.takerSidePaymentMethodSpecs`; `MuSigOfferDetailsHelperTest` covers an XMR/BTC offer. The trade screens are not yet reviewed for this mapping.
7. A decision exists on the user-specific limit for markets that are not Bitcoin-Fiat markets.

##### UX shape options for non-fiat markets

This subsection lists options for showing non-fiat markets once one may open outside DEV. It sets no rule and records no choice of the maintainers. Each option has a cost on the MuSig side, because the limits of ADR-0008 (musig repository, `concept/decisions/0008-limits-deposits-activation.md`) and the guards above (the market rule and the payment method rule, maintenance action BT-28) treat each kind of market differently.

* **Own markets**: altcoins and stablecoins get markets of their own, as `XMR/BTC` or `BTC/USDT` today in DEV. MuSig-side cost: each market needs a price source with staleness handling, its own cap (exit criterion 4) and the user-specific limit decision (exit criterion 7); a stablecoin market is not a Bitcoin-Fiat market, so the fiat limits do not apply.
* **Stablecoins as fiat payment methods**: a USD stablecoin is a payment method of `BTC/USD`, with a filter in the offerbook to find those offers. MuSig-side cost: the payment method rule above refuses it today; it needs a rail factor and a deliberate chargeback risk class (exit criterion 1), and the per-rail limits then apply to it.
* **A separate "USD Stablecoin Markets" entry**: the market type menu gets a third entry which lists the stablecoin markets apart from the other markets. MuSig-side cost: as for own markets, plus a third market type in the offerbook and the wizard.

With every option the labels "Fiat markets" and "Other markets" stay. While a phase allows one market type only (BETA and GA today), the offerbook shows that type as a plain title. Bisq Easy lists Bitcoin-Fiat markets and fiat payment methods only, and none of the options changes Bisq Easy.

---

### Payment method

The user can select one or more payment methods.

* If no account exists for a selected payment method, a popup is shown prompting the user to create one. The method cannot be selected until an account exists.
* If multiple accounts exist, a dropdown is shown to choose the desired account.
* If exactly one account exists for the selected payment method, no dropdown is displayed.
* If exactly one market-eligible account exists in total, its payment method and account are preselected.

The user can select up to **4 payment methods** (as defined by `CreateOfferPaymentMethodUseCase.MAX_NUM_PAYMENT_METHODS`).

Payment method selection affects the payment-rail based maximum trade amount. If multiple payment methods are selected, the method with the lowest maximum amount determines the effective payment-rail maximum.

The user-specific trade amount limit depends on the selected payment methods: without an attested account age it is the new-user tier, 10% of the GA rail cap of the most restrictive selected rail (500 USD for SEPA). With no method selected it is the tier of the most restrictive fiat rail, so a missing input never raises it. It can further reduce the effective maximum in Bitcoin-Fiat buy offers. Account-age tiers above the new-user tier wait for the concept in discussion #4164.

The absolute maximum depends on the MuSig release phase (`MuSigReleasePhase.current()`): 1,000 USD in BETA and 10,000 USD in GA and DEV, times the rail factor. The phase is DEV only in dev mode; otherwise it is the phase the release ships with (`MuSigReleasePhase.RELEASE`, BETA, never DEV), so a build that activates MuSig outside dev mode cannot run with the DEV limits by default. `MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(phase)` is the one source of the cap for the create flow, the take flow and the maker validator.

Publishing an offer is refused with `MuSigOfferPolicyException` when the release phase does not allow it (`MuSigOfferPolicy`): in BETA and GA only Bitcoin-Fiat markets are allowed (see [Markets and release phases](#markets-and-release-phases)), and the equal security deposit fraction must be a whole number of basis points, exactly 25% in BETA and from 25% to 50% otherwise. This is acceptance policy, not a protocol rule; parsing still accepts every fraction in [0, 1]. Every phase refuses a market without Bitcoin on one leg: deposits, fees and the musigd amounts are sats of the Bitcoin side.

Publishing is also refused with `NoUsableBurningmanSnapshotException` while the client holds no usable oracle burningman snapshot (ADR-0007 D4): every taker would be refused with `NO_BURNINGMAN_SNAPSHOT`, so the offer could not be taken.

Publishing is also refused with an `IllegalArgumentException` when a payment method does not support the currency of its side of the market, before the offer is added to My offers (rule 2 of [`../payment-methods.md`](../payment-methods.md)). The create flow offers only payment methods of the selected market, so its own output passes; the check stops a crafted offer.

The maker refuses every take request whose maker account carries a secret that must not go to the peer, such as a Monero account which stores the private view key of its wallet (take-offer.md, Handoff to the trade protocol). So the create offer review does not publish an offer for which one of the selected accounts fails `AccountUtils.canShareWithPeer`, and it shows a popup which names the stored private view key as the cause and asks the user to create a new Monero account, which stores no private view key. Open point: only the create offer review applies this rule. Activating a stored offer in My offers (`MuSigOfferService.activateOffer`) and a publish which does not come from the create offer review (`MuSigService.publishOffer` does not check it) do not apply it yet, so such an offer can be listed, and every take of it is refused with `OFFER_NOT_AVAILABLE`. No secret goes to the peer in that case. The rule belongs in the offer domain at publish and activation.

#### Dependencies / update triggers

* Payment-method availability depends on the selected market.
* Changing the selected payment methods or accounts requires updating the payment-method-specific amount limit and the user-specific trade amount limit.
* When the payment-method-specific amount limit changes, the effective amount limits and clamped trade amounts must be recomputed.

---

### Price

The user can define the offer price using either:

* a **floating price** (percentage based on market price), or
* a **fixed price**

The offer stores the price as one of three price specifications (`PriceSelection.createAndGetPriceSpec`):

* a fixed price as `FixPriceSpec`,
* a floating price of 0% as `MarketPriceSpec` (the current market price),
* any other floating price as `FloatPriceSpec` with its percentage.

Input can be done via:

* text input
* slider

Both inputs are synchronized.

Allowed floating-price percentage range: **-10% to +50%**.

Changing the price affects:

* trade amount limits
* trade amounts

The entered amount is treated as the **stable value**, while price changes are applied to the **passive value**.

For a market whose market price may be a street rate (`StreetPriceMarkets`, currently only BTC/ARS: the Bisq price
node usually converts the ARS price to the blue dollar rate, and falls back to the official rate when the blue dollar
gap is unavailable), the price column shows a notice under the price input that the market price may be based on the
street rate and can differ from the official rate. The notice is information
only: it changes no price, limit or check. It is set again each time the step is shown, so it follows a market change.

#### Dependencies / update triggers

* Price depends on the selected market.
* Changing market requires reloading the persisted price mode and the last persisted percentage for that market.
* Changing price requires updating amount limits.
* Changing price requires updating trade amounts by recalculating the base side amount against the new quote.

#### Price limits

Price limits are a sub-aspect of the price use case.

* The floating-price percentage is clamped to **-10% to +50%**.
* The allowed price-quote range is derived from the selected market and its current market price.
* Percentage input and quote input are synchronized and both are clamped through the same price-limit rules.

##### Dependencies / update triggers

* Price limits depend on the selected market.
* When market changes, the minimum and maximum allowed price quotes must be recomputed.

---

### Amount

The user can choose:

* **fixed amount** or **range amount**
* If input controls are using the **Bitcoin side** or the **non-Bitcoin side**

Input methods:

* text input
* slider

The **passive amount** (counterpart of the active amount) is calculated automatically based on the selected price quote.

Constraints:

* Minimum and maximum allowed amounts are determined by the payment method with the **highest chargeback risk**
* An optional **user-specific trade amount limit** may further reduce the maximum

#### Dependencies / update triggers

* Amount depends on the selected market.
* Amount depends on the selected price quote.
* Amount depends on the effective amount limits.
* Changing the active input side requires recomputing input amount limits and slider mapping.
* Direction and payment method affect amount indirectly through the effective amount limits.

#### Amount display precision

An offer stores its amounts in the amount specification. A Bitcoin-Fiat offer of the create flow stores Bitcoin amounts in satoshis (`BaseSideFixedAmountSpec` or `BaseSideRangeAmountSpec`). The offer list (offerbook, My offers and offer details, through `MuSigOfferListItem`, `MuSigOfferListItem.java:151-157`) derives the fiat amount from the Bitcoin amount and the price when it shows the offer. Rounding for display never changes the stored and signed amounts.

Rules:

1. The fiat amount is shown at the display precision of the currency, 2 decimals (`OfferAmountFormatter.formatQuoteSideFixedAmount`, `formatQuoteSideMinAmount` and `formatQuoteSideMaxAmount` format with the low precision, `OfferAmountFormatter.java:227`, `:248` and `:290`). The formatter rounds an exact half cent to the even cent (the default of `DecimalFormat`).
2. Each end of a range is rounded on its own. Example: the ends 34,767.761 USD and 34,767.768 USD are shown as `34767.76 - 34767.77`.
3. The Bitcoin amount of a fixed offer is shown with 8 decimals. The ends of a range are shown with 4 decimals, the low precision of Bitcoin (`formatBaseSideMinAmount` and `formatBaseSideMaxAmount`).
4. The create flow creates a Bitcoin-Fiat range offer only when the two fiat amounts differ at the display precision. Otherwise it creates a fixed offer with the maximum amount (`AmountSpecFactory.createBaseSideAmountSpec`, `AmountSpecFactory.java:56-60`; the rule of bisq2#4865, for issue bisq2#4410). Without this rule, price conversion could leave two satoshi amounts that differ by a few units for one shown fiat amount.

Known limitation, not guarded: rule 4 compares the fiat amounts at the price of creation. The offer list converts with the current price. After the price falls, the fiat ends of a narrow range can differ by less than a cent and are then shown as equal ends, for example `34767.76 - 34767.76`. The Bitcoin ends of a range that differ by less than 0.0001 BTC are shown as equal ends at 4 decimals unless they lie on two sides of a rounding step, for example `0.3477 - 0.3477` for 34,767,761 and 34,767,768 satoshis. The developers decide whether to guard it; a comparison of the two formatted ends in `MuSigOfferListItem` would show such a range as one amount.

Tests: `MuSigOfferListItemTest` (`aFixedOfferShowsTheQuoteAmountWithTwoDecimalsAndTheBitcoinAmountWithEight`, `aRangeOfferShowsBothQuoteEndsRoundedToTheCent`, `anExactHalfCentRoundsToTheEvenCent`).

---

#### Amount limits

Amount limits are a sub-aspect of the amount use case. They define the minimum and maximum allowed trade amount.

The amount-limits sub-domain consists of:

* `absolute amount limits`
* `payment-method-specific amount limit`
* `user-specific trade amount limit`
* `effective amount limits`

##### Dependencies / update triggers

* `absolute amount limits` require update when market or price changes.
* `payment-method-specific amount limit` requires update when market, price, or selected payment method change.
* `user-specific trade amount limit` requires update when market, direction, or price changes.
* `effective amount limits` require update when any of the above limit sub-aspects change.

The effective maximum is determined by the payment method with the **highest chargeback risk** and can be further reduced by the optional user-specific trade amount limit.

The limit calculations are based on:

* selected payment methods
* market price
* offer price quote

If no payment method is selected yet, the unrestricted system maximum is used.

All limits are internally defined in **USD** to reduce the impact of market volatility.

Conversion rules:

* **Bitcoin-Fiat markets**:
  USD → Fiat using market price (Fiat is the stable reference)
  Bitcoin amount is adjusted using the offer price

* **Altcoin-Bitcoin markets**:
  USD → Bitcoin (Bitcoin is the stable reference)
  Altcoin amount is adjusted using the offer price

Bounds:

* Minimum: **10 USD**
* Maximum: **10,000 USD**

Depending on the payment method, the maximum may be reduced by up to **50%** (i.e., down to **5,000 USD**).

##### User-specific trade amount limit

For **Bitcoin buyers in Bitcoin-Fiat markets**, an additional limit based on the account age is applied (see "User-specific trade amount limit" above: without an attested account age it is the new-user tier).

* Not applied to Altcoin-Bitcoin markets
* Not applied to Bitcoin-Fiat sell offers
* Can reduce the maximum allowed trade amount

Rules:

* If between the minimum and the system maximum, it becomes the effective maximum.
* If above the system maximum, it does not reduce the effective maximum.
* If below the minimum, it is clamped to the minimum, so the effective range collapses to the minimum amount.

Summary:

* Only affects **Bitcoin buyers in Bitcoin-Fiat markets**
* Always reduces (never increases) the allowed trade amount

UI behavior:

* The full trade range (e.g., **10 USD – 5,000 USD**) is shown as the slider range
* A **restricted slider track** indicates the user-specific limit
* Slider interaction is capped at that limit

Additionally:

* Contextual information is shown in the UI
* A detailed explanation can be opened in an overlay view. It names the limit and that it follows the account age
  and the selected payment methods. It offers no reputation button and no link to the reputation wiki page, as the
  reputation does not change this limit.
* The take offer amount step shows the same overlay content for a taker who buys Bitcoin, but only for range offers
  whose range stays open (take-offer.md, User-specific trade amount limit).
