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
* under [Price](#price): the link to the trigger price
* under [Amount](#amount): the link to the amount step of a payment method
* the section [Own offers in My offers](#own-offers-in-my-offers): the activation and the deactivation in My offers,
  the accounts which cannot go to the peer, and the rules for a future copy or edit of an offer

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

Roles: the buyer and the seller of a MuSig trade are the Bitcoin buyer and the Bitcoin seller on every market. `offerDirection` and the trade roles derive from it; `displayDirection` is a label only. In an Altcoin-Bitcoin market the user who buys the altcoin pays with Bitcoin, so this user is the Bitcoin seller: they lock the trade amount plus the seller deposit in the escrow and receive the altcoin (INV-0007-08 of bisq-musig ADR-0007). The mapping is `Direction.displayDirectionToOfferDirection`. The side which carries the Bitcoin main-chain payment method is derived from the market (bisq2#4398): the base side when Bitcoin is the base currency, otherwise the quote side. Altcoin-Bitcoin markets stay unreachable outside DEV, because `MuSigOfferPolicy` allows BTC/fiat markets only in BETA and GA.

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
2. Each market has a price source with staleness handling. The MuSig take path refuses without a market price younger than 12 hours (`take-offer.md`), while the create path still reads a market price of any age for its price limits and amount limits; BSQ has no price source yet.
3. Each listed asset has an address validator, and the account form uses it.
4. A new ADR sets the altcoin cap and a rule for new accounts (ADR-0008 Open point 12).
5. A signed asset ban or an equivalent emergency stop exists.
6. The Bitcoin-side buyer and seller mapping of Altcoin-Bitcoin markets is tested. The offer domain part is tested (`MuSigOfferTest` and the roles paragraph under [Direction](#direction)). The desktop offer screens (offer list, payment step of the take wizard, offer details dialog) take the taker side from `MuSigOffer.takerSidePaymentMethodSpecs`; `MuSigOfferDetailsHelperTest` covers an XMR/BTC offer. The trade screens are not yet reviewed for this mapping.
7. A decision exists on the user-specific limit for markets that are not Bitcoin-Fiat markets.

##### UX shape options for non-fiat markets

This subsection lists options for showing non-fiat markets once one may open outside DEV. It sets no rule and records no choice of the maintainers. Each option has a cost on the MuSig side, because the limits of ADR-0008 (musig repository, `concept/decisions/0008-limits-deposits-activation.md`) and the guards above (the market rule and the payment method rule) treat each kind of market differently.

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

Publishing is also refused with `TradeRestrictedException`, before the other create-side checks of the trade service (release phase, payment methods, burningman snapshot, accounts) but after the checks of `MuSigService` that MuSig is activated and of the maker's profile (ban, rate limit), while a halt of trading or a minimum version for trading which this node does not reach restricts the node (rule 1d of [`../../trade/trade-restrictions.md`](../../trade/trade-restrictions.md)). Status: Proposed (needs maintainer ratification). The create offer review and the activation in My offers show the text of the restriction which the take shows (`TradeExceptionHandler.localizedMessage`), not the generic publish error. Nothing is added to My offers, so the user can publish once the restriction has ended.

Publishing is also refused with `NoUsableBurningmanSnapshotException` while the client holds no usable oracle burningman snapshot (ADR-0007 D4): every taker would be refused with `NO_BURNINGMAN_SNAPSHOT`, so the offer could not be taken.

Publishing is also refused with an `IllegalArgumentException` when a payment method does not support the currency of its side of the market, before the offer is added to My offers (rule 2 of [`../payment-methods.md`](../payment-methods.md)). The create flow offers only payment methods of the selected market, so its own output passes; the check stops a crafted offer.

The maker refuses every take request whose maker account carries a secret that must not go to the peer, such as a Monero account which stores the private view key of its wallet (take-offer.md, Handoff to the trade protocol). So the create offer review does not publish an offer for which one of the selected accounts fails `AccountUtils.canShareWithPeer`, and it shows a popup which names the stored private view key as the cause and asks the user to create a new Monero account, which stores no private view key. The offer domain applies the same rule to every publish, republish and activation of an own offer (see "Accounts which cannot go to the peer" below), so the review's check is not the only guard.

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

Proposed (needs maintainer ratification): a percentage which the text input commits always moves the slider to it, also when the slider already has the focus. The focus can reach the slider (for example with Tab) before the text input commits, and an arrow key then moves on from the typed percentage. Other updates leave a focused slider in place, so that it does not jump while the user drags it. Test: `MuSigCreateOfferPriceStepTest#theSliderShowsATypedPercentageWhenItGetsTheFocus`.

Allowed floating-price percentage range: **-10% to +50%**.

Changing the price affects:

* trade amount limits
* trade amounts

The entered amount is treated as the **stable value**, while price changes are applied to the **passive value**.

For a market whose market price may be a street rate (`StreetPriceMarkets`, currently only BTC/ARS: the Bisq price
node usually converts the ARS price to the blue dollar rate, and falls back to the official rate when the blue dollar
gap is unavailable), the amount and price step shows a notice under its headline that the market price may be based on
the street rate and can differ from the official rate. The notice is information
only: it changes no price, limit or check. It is set again each time the step is shown, so it follows a market change.

For a market-based price (the second and third price specification) the maker can set an optional trigger price, which
deactivates the offer when the market price crosses it. Proposed (needs maintainer ratification), see
[`trigger-price.md`](trigger-price.md), rule 19 for the screens of the create offer process.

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
* Proposed: when the price limits change a typed fixed price or a typed percentage, the step shows a notice under the input which names the limit that the offer uses (`muSig.offer.create.price.limited`). The draft reports the limit which it applied (`PriceSelection.onSetPricePercentage` and `onSetFixedPriceQuote`), so the notice and the draft cannot name different limits; a fixed price shows without the market codes, as the price field above it names the market. The notice is information only: it does not block the step, and the next text of the input removes it, also a refused one. It takes one line in the space above the slider and does not change the height of the step; a longer text is cut and shown in full in its tooltip. Without it the user would not see that the offer uses another price than the typed one, which is the same reason why ambiguous text is refused. Tests: `MuSigCreateOfferPriceStepTest#aPriceOutsideTheLimitsIsSetToTheLimitWithANotice`, `MuSigCreateOfferPriceStepTest#aPercentageOutsideTheLimitsIsSetToTheLimitWithANotice`, `MuSigCreateOfferPriceStepTest#theNoticeTakesOneLineWhichTheThumbOfTheSliderDoesNotCover`, `PriceSelectionTest#aTypedPercentageReportsTheLimitOnlyWhenTheDraftAppliedIt`, `PriceSelectionTest#aTypedFixedPriceReportsTheLimitOnlyWhenTheDraftAppliedIt`.
* A fixed price must be a plain number: ASCII digits with at most one decimal point or comma, and spaces around them. Every typed or pasted character stays in the field, and a text which is no plain number (such as `66k`, `6e4`, `$66000` or digits of another script), or whose separator can be a thousands separator in a market with Bitcoin as the base currency (such as `66,000`), or which is too long for a price, or whose price is not above 0, is refused with its reason and is not handed to the draft. A dropped character would leave the rest as another price, and a thousands separator taken as a decimal separator would mean 66; the price limits would change both without a message to a price they allow. The price step keeps the text and cannot be left until it is corrected or cleared, which shows the price of the draft again, or the market-based price is chosen. The rule is the one of the trigger price (rule 19 of [trigger-price.md](trigger-price.md)), so `66k` is not read as 66000 in either field (`MuSigPriceText`).
* A locale whose digits or decimal separator the field does not take shows the fixed price in the US format. The same holds for the percentage, also for a locale whose minus sign is not the hyphen. The percentage field reads its text independent of the language of the system.
* Proposed: a percentage must be a plain number too: an optional hyphen minus, ASCII digits and at most one decimal point or comma, without spaces (`MuSigPercentageText.REGEX`). Every typed or pasted character up to the length of the field stays in it, and a text which is no plain number (such as `5k`, `1e5`, `5d` or a minus sign other than the hyphen, U+2212) shows an error, is not handed to the draft and keeps the step from being left. A dropped character would leave the rest as another percentage: a minus sign which the field drops turns -3 into +3. Unlike the fixed price, spaces around the number are refused. Tests: `MuSigPercentageTextTest`, `MuSigCreateOfferPriceStepTest#aMinusSignWhichIsNoPartOfAPercentageIsShownAndRefused`, `MuSigCreateOfferPriceStepTest#thePercentageTakesNoLetter`.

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
* A selected payment method may allow only amounts which are a multiple of a fixed step (HalCash). Proposed (needs
  maintainer ratification), see [`payment-method-amount-step.md`](payment-method-amount-step.md), rule 10 for the
  amounts which the create offer process then refuses.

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

### Own offers in My offers

My offers lists the own offers of the own offers store (`MyMuSigOffersService`), the activated and the deactivated
ones. The offerbook holds only the published offers, so it is not the source of My offers: a deactivated offer is not in
the offerbook but stays in My offers until the maker removes it.

#### Activate and deactivate

* The first column of My offers is a switch per offer. It shows the state of the store, never the state which a click
  asked for. A click asks for the other state through `MuSigService.activateOffer` or `MuSigService.deactivateOffer`.
  While the call runs, the switch is disabled and a second click does nothing, also after My offers opens again. A busy
  indicator is shown in the place of the marker, so that a running call differs from a switch which is disabled while
  new trades are not allowed.
* A refused activation changes nothing and shows one text per cause: rate limit, new trades not allowed, a restriction of trading (the text of the restriction), release phase
  policy, no usable burningman snapshot, no account for any payment method of the offer, an account which cannot go to
  the peer (see below), and a trigger price which a fresh market price meets (rule 17 of
  [`trigger-price.md`](trigger-price.md)). A refusal can come at once or through the future of the activation; both
  give the same text. A banned profile gets no text. `MuSigService.activateOffer` checks the account which cannot go to
  the peer before it calls `MuSigOfferService.activateOffer`, whose first check is the trigger price: the account
  reason does not go away, so an offer with both reasons is refused with the account text and the maker is not told to
  wait for the market price.
* The switch calls the facade on the JavaFX thread, as the create review does for the publish. The synchronous part of
  the call is its checks and the flip of the flag in the store, under the locks of the trigger price evaluation and of
  the store, and, when the data store of the offers exists, the signing and the local add of the publish
  (`DataService.addAuthenticatedData`), which also notify the listeners of the local store, among them the offerbook.
  None of it is blocking IO: the write of the store and the broadcast run asynchronously. The store notifies inside its
  write, so My offers handles a change of the store on the next render frame and never derives its rows under those
  locks. A change which is handled after My offers was left changes nothing.
* A new offer is in My offers while its publish is in flight. If it is deactivated or removed then, the removal from the
  network can be sent before the publish reaches it, so the offer is removed from the network again once the publish is
  done. The same holds for a successful activation, and for a publish or a successful activation which ends while new
  trades are not allowed. A failed activation of a deactivated offer puts it back to
  deactivated and sends no removal.
* While new trades are not allowed, the switch of a deactivated offer is disabled and its tooltip says why. An active
  offer can still be deactivated, as a deactivation reduces exposure. An active offer is withdrawn from the network
  then and every take of it is refused, while it stays activated (rule 12 of
  [`activation.md`](../../trade/mu-sig/activation.md)): its marker names this reason and "Go to offer" is hidden.
  Whether new trades are allowed is read again at every refresh of the rows, so the switch, the marker and "Go to
  offer" follow a wind-down or a restart of MuSig while My offers is shown.
* Next to the switch, one marker shows that the offer is not taken or cannot be activated. Its tooltip names every
  reason, the permanent one first: no payment method of the offer has an account (the activation is refused with
  `MuSigOfferAccountMissingException` and the maker refuses every take), or else an account which cannot go to the peer,
  then for an active offer that new trades are not allowed, then a trigger price which a fresh market price meets, or
  else, for an active offer, a trigger price without a fresh market price. A deactivated offer is not taken and its
  activation is allowed without a fresh market price (rule 18 of [`trigger-price.md`](trigger-price.md)), so its marker
  names only the reasons which refuse its activation; the trigger price column still shows the missing market price. The
  marker stays next to the switch, as the trigger price column is only reached by scrolling at every supported window
  width. There is one marker per row, so that the fixed Active column never cuts a second one. The trigger price reasons
  are derived on every market price change and every 30 seconds; the account reasons, which depend on neither the price
  nor the state of the offer, when an offer is added to the list and every 30 seconds. Both account reasons use the
  account lookup of the facade (`MuSigService.hasAccountForAnOfferedPaymentMethod` and `canShareAccountsWithPeer`). A
  failure of the account check marks the offer with a text of its own, as the offer domain does not publish it either. A
  failure of the account or the trigger price check which repeats at every refresh is logged as a warning once per offer
  while My offers is shown.
* The tooltip of the switch of an active offer with a marker does not say that the offer can be taken; it refers to the
  marker. The tooltip of the switch of a deactivated offer with a marker says that the offer cannot be activated and
  refers to the marker, without a time frame, as an account reason does not go away. That switch stays enabled: a click
  shows the refusal text of the activation. The switch carries its tooltip and the reasons of the marker as accessible
  text, and the marker its reasons, as a tooltip cannot be reached by keyboard or by a screen reader.
* The trigger price column shows "N/A" for an offer without a trigger price. The CSV export leaves the cell empty.
  The export builds its rows when it runs, so it holds the state and the trigger price which My offers shows then.
* The trigger price column sorts by market and then by the value of the trigger price; an offer without one comes last
  in the ascending order.
* A deactivated row is dimmed, except its switch, its trigger price and its actions. "Go to offer" is hidden for it,
  for an active offer with an account which cannot go to the peer and for every offer while new trades are not
  allowed, as the offerbook holds none of them. It is also hidden for an active offer without an account for any of its
  payment methods: the offer is still published, but every take of it fails.
* Limitation: a deactivation removes the offer from the network. A copy which already reached a peer stays there until
  its TTL ends; the maker refuses every take of it (`MyMuSigOffersService.claimActivatedOffer` accepts activated offers
  only).

#### Accounts which cannot go to the peer

The maker sends the whole account payload of the taken payment method to the taker. A Monero account which stores the
private view key of the wallet would show every incoming payment of the wallet to the peer
(`AccountUtils.canShareWithPeer` is false for it).

* `MuSigOfferService` refuses to publish, to republish and to activate an own offer when an account which one of its
  account options resolves to cannot go to the peer (`MuSigOfferAccountNotShareableException`). The check runs before
  anything is added to My offers or broadcast. The publish of a new offer, also of one with a trigger price, passes
  `MuSigOfferService.publishAndAddOffer`. The republish of the facade, the hourly republish and the restore at start
  pass `MuSigOfferService.republishMyOffers`, which checks the rule and publishes but does not add: the activated offers
  are in My offers already, and an add would bring back an offer which the maker removed while the republish ran,
  without its trigger price. An offer removed or deactivated while its republish is in flight is removed from the
  network again once that publish is done (Proposed, needs maintainer ratification). The activation checks the rule
  itself.
* An account option which resolves to no account has nothing to send. It is not refused by this rule; the account checks
  of the activation and of the take cover it, and My offers marks an offer none of whose options resolves to an
  account (see the marker above).
* The create review refuses such an offer before it calls the publish, with the same text as the offer domain. It
  takes the answer from the offer domain for the offer it built (`MuSigService.canShareAccountsWithPeer`), so the rule
  exists once; the refusal of the publish stays as the guard against a change between the review and the publish.
* My offers names this reason in the tooltip of the marker of such an offer. The offer stays in My offers with its
  state; a refused republish leaves an activated offer activated in the store with nothing broadcast. The maker removes
  the offer and creates a new one with a new Monero account, which stores no private view key.
* An activated offer refused at a republish can still be on the network from an earlier publish, for example by a build
  before this rule. The first republish refused by this rule since the last successful republish of the offer therefore
  sends a removal of the offer (`MuSigOfferService.republishMyOffers`), so that takers do not see an offer whose takes
  all fail. A failure of another cause before it, for example a failed broadcast, does not change this. The next
  refused republishes of the same offer send none once a removal reached at least one peer. A removal which failed or
  reached no peer, for example at the first republish after a start, before the node has peers, is sent again at the
  next refused republish. A refused republish after a successful one, or the first one after the next start, sends one
  again. A republish which fails for another cause sends no removal.
* The trade service refuses a take of such an offer in both roles as before.

#### Copy and edit (not implemented)

My offers and the offerbook do not offer "copy" or "edit" for an own offer (`MuSigOfferActions`, bisq2#4833,
bisq2#4133). A future copy or edit must follow these rules:

* A copy or an edit gives the offer a new offer id. The account options of the old offer cannot be reused: the maker
  finds the account of a take by the salted account id under the offer id
  (`OfferOptionUtil.findAccountFromSaltedAccountId`), so an option made for another offer id resolves to no account, and
  every take fails. The account options must be built again with `OfferOptionUtil.createAccountOption` under the new id.
* The maker accepts a take only for an offer which equals its own activated offer with that id
  (`MuSigTakeOfferRequestValidator.validateOffer`). An edit therefore publishes a new offer and removes the old one; it
  does not change a published offer in place.
* An edit which changes the price to a fixed price clears the trigger price (rule 22 of
  [`trigger-price.md`](trigger-price.md)).
* The new options need the account of every payment method which the copy or the edit keeps. When an account of the old
  offer no longer exists, the copy or the edit does not publish an offer with that payment method: every take of it
  would fail. The maker chooses another account or drops the payment method first.
* A copy or an edit publishes through `MuSigService.publishOffer`, the path of a new offer, so that the publish checks
  of a new offer, among them the account rule above, apply to it.
* `OfferOptionUtilTest.anAccountOptionResolvesOnlyUnderTheOfferItWasMadeFor` documents the rule of the salted account
  id. It does not guard a copy or an edit: a copy or an edit must ship its own test that its options resolve under the
  new id.
