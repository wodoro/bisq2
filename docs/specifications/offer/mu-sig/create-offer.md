## Specification for the create offer process

Status: the following rules were added by the MuSig completion work. They are Proposed (needs maintainer
ratification):

* under [Payment method](#payment-method): the new-user tier of the user-specific trade amount limit, the absolute
  maximum per MuSig release phase, and the refusals to publish (`MuSigOfferPolicyException`,
  `NoUsableBurningmanSnapshotException`)
* under [User-specific trade amount limit](#user-specific-trade-amount-limit): the content of the limit overlay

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

Publishing an offer is refused with `MuSigOfferPolicyException` when the release phase does not allow it (`MuSigOfferPolicy`): in BETA only Bitcoin-Fiat markets are allowed, and the equal security deposit fraction must be a whole number of basis points, exactly 25% in BETA and from 25% to 50% otherwise. This is acceptance policy, not a protocol rule; parsing still accepts every fraction in [0, 1]. Every phase refuses a market without Bitcoin on one leg: deposits, fees and the musigd amounts are sats of the Bitcoin side.

Publishing is also refused with `NoUsableBurningmanSnapshotException` while the client holds no usable oracle burningman snapshot (ADR-0007 D4): every taker would be refused with `NO_BURNINGMAN_SNAPSHOT`, so the offer could not be taken.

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
