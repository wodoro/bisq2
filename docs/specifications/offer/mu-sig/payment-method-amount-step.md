# Amount step of a payment method in MuSig trades

Status: Proposed (needs maintainer ratification). This specification records the decision of the MuSig completion work for bisq2#4390 (decision record BT-30, part A). The rules describe the code of this branch.

## Terms

* **Fiat amount**: the quote side amount of a MuSig trade in a Bitcoin-Fiat market. bisq2 stores a fiat amount with precision 4, so 10 EUR is the value 100000.
* **Amount step**: a whole fiat amount which the payment rail requires the fiat amount to be a multiple of.
* **Stepped payment method**: a payment method whose rail has an amount step.
* **Resolved price**: the price at which a take values the offer: the fixed quote of a fixed price offer, the market price with the markup of a float price offer, the market price of a market price offer.

## Rules

### Step table

1. The step table lists the rails which have an amount step. It holds one entry: `HAL_CASH` has the step 10 EUR. HalCash withdrawals are made in multiples of 10 EUR (the HalCash account overlay text). Every other rail has no step, including `PIN_4` (rule 12).

### Rule of the trade

2. A MuSig trade whose selected fiat payment method is stepped has a fiat amount which is a multiple of the step. The Bitcoin amount is derived from the fiat amount at the resolved price.

### Maker validation

3. The maker refuses a take offer request whose contract has a stepped quote side payment method and a fiat amount which is not a multiple of the step. The check runs right after the check that the payment methods of the contract belong to the offer, so it runs before any trade, key, deposit or daemon call exists. The taker gets `OFFER_NOT_AVAILABLE`, as for the other economic refusals. The maker logs the offer id and the fiat amount, and no payment data.
4. The maker is the party which enforces rule 2, because the take screen of a taker is not trusted. Rules 5 to 9 only help an honest taker to build a request which rule 3 accepts.

### Take flow

5. For a stepped method, the take flow narrows the effective fiat range of the offer inward: the minimum is rounded up to the step and the maximum is rounded down to the step. Each narrowed bound is an amount pair: the fiat side is the multiple, the Bitcoin side is derived at the resolved price and then clamped to the Bitcoin bounds of the unnarrowed effective range. The clamp keeps the pair inside the Bitcoin range which the maker checks exactly, and it moves the Bitcoin side by at most one satoshi, which the price tolerance of the maker absorbs.
6. A stepped method whose narrowed range is empty cannot be selected. The take flow reports it as not admissible, and reports the step as the reason (`TakeOfferUseCase.findBlockingAmountStep`), unless the method would not be admissible without its step either. The payment step shows the method disabled, with the reason as its tooltip and as a line below the methods for a method of which the taker has an account. An offer whose methods are all excluded by their steps is refused before the wizard opens with the step as the reason (`NO_MULTIPLE_OF_AMOUNT_STEP`); when the limits exclude the other methods, the text names neither the step nor the limits (`NO_PAYMENT_METHOD_FOR_AMOUNT`). A narrowed range with one multiple is treated as a fixed amount, as for any collapsed range.
7. A fiat amount of the take flow is snapped to the nearest multiple of the step, a half step up, and then clamped into the narrowed range. This applies to the default amount, a typed amount, a slider value, and the amount kept from before a method change. Example: with the range 15 to 95 EUR the narrowed range is 20 to 90 EUR, and a typed 37 EUR becomes 40 EUR. The amount step shows a note which names the method and its step, and an arrow key moves the slider by one step.
8. While a stepped method is selected, the fiat amount is the input side, so a market price change moves the Bitcoin amount and never the fiat amount. The input side preference which the user stored is not changed by this, and it applies again when a method without a step is selected. The toggle of the input side is hidden meanwhile.
9. A fixed amount offer is never changed by the take flow. A stepped method is admissible on it only if its fiat amount at the resolved price is a multiple of the step. Before the take request is sent, the take flow checks again that the fiat amount is a multiple of the step of the selected method, and blocks the handoff otherwise with the step as the reason (`NO_MULTIPLE_OF_AMOUNT_STEP`).

### Create flow

10. With a stepped method selected, the create flow refuses the method for a fixed amount offer, and it requires a range offer to be at least one step wide in fiat, valued at the resolved price. Any closed range at least one step wide contains a multiple. The width is the one of the stored amounts: their rounding to whole satoshis can make a range which was typed exactly one step wide too narrow. If a market-based offer has no market price yet, the guard does not block: the take flow and rule 3 decide. A fixed price offer always has a price, so it is always checked. The stored amount specification is not changed: a Bitcoin-Fiat offer stores a Bitcoin amount, and its fiat value depends on the price at take time. The amount step of the wizard shows a note, or the reason, for the method, and Next to the review is refused with a warning. The maker can choose a wider range, or go back and use other payment methods. The check runs again on the reviewed draft, as the market price can move in between, and the publish is refused then. Only the wizard applies this guard: `MuSigOfferService` publishes an offer which another caller built without it. Such an offer harms no funds, as the take flow and rule 3 refuse an amount which is no multiple of the step, but some or all of its takes are refused.

## Reasons and scope

11. Market-based pricing stays allowed. The HalCash overlay says that market-based pricing cannot be used. That is a rule of Bisq 1, which derives the fiat amount from a stored Bitcoin amount. A MuSig contract holds both amounts, the taker chooses the fiat amount, and the Bitcoin amount follows from the price at take time within the price tolerance of the maker. The overlay text is shared with Bisq Easy and is not changed.
12. Pin4 has no step. Pin4 is a PLN rail, bisq2 has no limits text for it, and bisq2#4390 quotes only the HalCash text. A guessed step would either block valid trades or give a false assurance. Once the rule is known with a source, it is one entry of the step table.
13. Bisq Easy is not covered. Its maintainers decide whether it uses the step table.

## Compatibility

14. Nothing is added to an offer, a contract or a network message. The maker refuses more take requests (rule 3). No released node ever traded MuSig: MuSig runs in dev mode only (rule 20 of [`activation.md`](../../trade/mu-sig/activation.md)). A dev mode offer with HalCash and a range without a multiple at the resolved price cannot be taken with HalCash.

## Tests

* Rule 1: `FiatAmountStepTest`.
* Rule 3: `MuSigTakeOfferRequestValidatorTest` (the amount step cases).
* Rules 5 to 9: `TakeOfferUseCaseAmountStepTest`. The screens of rules 6 to 8: `MuSigTakeOfferPaymentControllerTest`, `MuSigTakeOfferAmountControllerTest` (the note), `MuSigFixAmountControllerTest` and `MuSigFixAmountSliderControllerTest`.
* Rule 10: `AmountStepViolationTest`, `CreateOfferUseCaseTest` (the HalCash cases), `TakeOfferUseCaseAmountStepTest` (the round trip). Its screens: `MuSigCreateOfferAmountStepInfoTest`, `MuSigCreateOfferReviewCheckTest` and `MuSigCreateOfferReviewControllerTest`.
