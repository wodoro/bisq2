# Trigger price of an own MuSig offer

Status: Proposed (needs maintainer ratification). This specification records the decision of the MuSig completion work for bisq2#4137 (decision record BT-30, part B). Rules 1 to 18 and 21 to 23 describe the domain code of this branch. Rule 20 (My offers) is implemented; the create offer field (rule 19) is not implemented yet.

## Terms

* **Trigger price**: a price which the maker sets for one of their own MuSig offers. When the market price crosses it, the offer is deactivated.
* **Fresh market price**: a `MarketPrice` of the offer market which is at most 5 minutes old (`MarketPrice.isStale()` is false) and has a positive value (`MarketPrice.hasPositivePrice()`).
* **Bitcoin side direction**: whether the maker of the offer sells or buys Bitcoin. In a market whose base currency is Bitcoin it is the direction of the offer. In a market whose quote currency is Bitcoin it is the mirrored direction of the offer.
* **Met**: the trigger price is met when the rule of the semantics table holds for a fresh market price.
* **Deactivated**: the state of an own offer which stays in My offers, is removed from the network and cannot be taken (`MyMuSigOffersService.claimActivatedOffer` accepts activated offers only).

## Rules

### Semantics

1. The rule is the rule of Bisq 1 (`TriggerPriceService.wasTriggered`). The comparison is strict: a market price equal to the trigger price does not meet it.

   | Market | Bitcoin side direction | Met when |
   |---|---|---|
   | Bitcoin is the base currency (for example BTC/USD) | sell | market price < trigger price |
   | Bitcoin is the base currency | buy | market price > trigger price |
   | Bitcoin is the quote currency (for example XMR/BTC) | sell | market price > trigger price |
   | Bitcoin is the quote currency | buy | market price < trigger price |

   Example: a BTC/USD offer which sells Bitcoin with the trigger price 60,000 USD is met at 59,999 USD, and not at 60,000 or 60,001 USD.
2. The rule uses the Bitcoin side direction of the offer, never the direction which a screen shows.
3. The rule compares the raw market price, not the price of the offer after its markup.
4. The rule refuses a market price or a trigger price of another market than the offer market, and a price which is not positive (`IllegalArgumentException`). A caller treats such a refusal as "not decided" and never as "not met" at the maker's trust boundary (rule 15).

### Scope

5. A trigger price is allowed only on an offer with a market-based price: `MarketPriceSpec` or `FloatPriceSpec`. Bisq 1 also offers it only for a market-based price. On a fixed price offer the rule of Bisq 1 protects nothing: a fixed price selling offer is harmed by a rising market, which the rule never catches.
6. An offer has at most one trigger price.

### Locality

7. The trigger price is a local setting of the maker. It is not part of `MuSigOffer`, its hash or any network message, as it would reveal the strategy of the maker. Two observations still reveal a part of it. When the trigger price is met, the offer leaves the offerbook, which shows the trigger price to the granularity of the price updates, as in Bisq 1. While the maker has no fresh market price, the maker refuses a take of an offer with a trigger price (rule 15) and goes on with a take of an offer without one, so a taker who sends a valid take request learns whether the offer has a trigger price. Both are accepted: the first is inherent to the feature, and the second needs an outage of the maker's price feed and costs a full take attempt per offer.
8. `MyMuSigOffersStore` persists the trigger prices as field 3, `repeated MuSigOfferTriggerPrice triggerPrices`, with the offer id (field 1) and the `PriceQuote` (field 2). A store without the field loads without trigger prices.
9. At load the store drops a trigger price whose offer is not one of the own offers, whose offer has a fixed price, whose quote is of another market than its offer, or whose value is not positive. An entry which cannot be parsed is skipped, as for the offers. A dropped trigger price of an own offer is logged as a warning with the offer id and never with its value, as the offer is then published without the protection which the maker set; an orphaned entry which can be read is only counted. An entry which cannot be read is skipped before it is matched with the offers, so it is logged as a warning with its offer id whether or not the offer is one of the own offers. The store is written without drop (`WriteWithoutDropPersistenceClient`, see "Own MuSig offers store" in [`store-write-results.md`](../../persistence/store-write-results.md)). A deactivation and a removal of an own offer are written at once with an ordered write, as a lost one would make the start publish the offer again, and takes of it would be accepted. Every other change, for example an activation or a trigger price, is written at once, or one second after the last write when it comes sooner. A write runs on the persistence thread after the call has returned, so a kill or a crash before the write still loses the change. A deactivation or a removal lost this way is published again at start. A trigger price lost this way leaves the offer published at start without it. A lost activation leaves the offer deactivated.
10. Removing an own offer removes its trigger price in the same lock. The trigger price of a deactivated offer stays set, so the maker can see why the offer is deactivated.

### Set time

11. `MuSigOfferTriggerPriceService.setTriggerPrice` refuses with a reason (`MuSigTriggerPriceException`) and stores nothing when the offer is not one of the own offers, when the offer has a fixed price, when the trigger price is of another market or not positive, or when the trigger price is already met by a fresh market price. Otherwise the offer would be deactivated at once.
12. Without a fresh market price the trigger price is accepted. It is evaluated at the first fresh market price.
13. `clearTriggerPrice` removes the trigger price. Clearing a missing trigger price changes nothing.

### Evaluation

14. `MuSigOfferTriggerPriceService` observes the market prices (`MarketPriceService.getMarketPriceByCurrencyMap()`). On each change it evaluates every activated own offer which has a trigger price, with the fresh market price of its market. When the trigger price is met, the service deactivates the offer through `MuSigOfferService.deactivateOffer` and notifies its listeners once for that deactivation, after the evaluation has released its lock. An offer whose flag flipped is notified also when its removal from the network failed. A missing or stale price never deactivates and never activates an offer. A deactivated offer is not evaluated, so a later price change gives no second deactivation and no second notification. A fixed price offer is skipped. A failure for one offer is logged with the offer id, with its stack trace once in a row, and does not stop the evaluation of the other offers.

### Maker check at take time

15. The maker refuses a take offer request for an offer with a trigger price when the fresh market price meets it, and also when the market price is missing, not positive, or older than 5 minutes (fail closed). The check runs right after the offer is claimed (`MuSigTakeOfferRequestValidator.validateOffer`), before any trade, key, deposit or daemon call exists. The taker gets `OFFER_NOT_AVAILABLE`, as for a deactivated offer. The maker logs the offer id only: a met or undecided trigger price as a warning, a missing fresh market price at info, as it repeats for every take while the price feed is down. An offer without a trigger price keeps the existing 12 hour tolerance of the market price.
16. Rule 15 closes the time between a price change and the deactivation of rule 14, a market price between 5 minutes and 12 hours old, and the start of the node, where the activated own offers are published again before the first fresh market price arrives.

### Activation

17. `MuSigOfferService.activateOffer` is the one method which every activation of an own offer reaches. Its first statement refuses the activation with `MuSigTriggerPriceMetException` while the trigger price is met by a fresh market price. The flip of the activated flag checks the trigger price again under the lock of the evaluation of rule 14, so a price which meets the trigger price after the first check is either seen by this second check, which refuses in the same way, or evaluated after the flip, when rule 14 finds the offer activated and deactivates it. The flip also refuses an offer which is no longer one of the own offers, as the maker can remove it between the first check and the flip. The activation then publishes nothing, and its future fails. The publish runs after the flip and outside that lock, so the removal of such a deactivation, of a deactivation by the maker or of a removal of the offer after the flip can be sent while the publish is in flight. Once the publish is done, the activation removes the offer from the network again when it is no longer among the activated own offers. Two cases are not covered. First, two activations of one offer at the same time: when the one which flipped the flag fails its publish after the other one succeeded, the rollback deactivates the offer, and no removal follows, so the successful publish stays on the network until its TTL. The maker who saw the second activation succeed finds the offer deactivated, with a warning in the log only. Second, a failed publish of which a part reached the network leaves that part until its TTL. In both cases takes are refused, as the offer is deactivated. A count of the activations of each offer, which the rollback checks, and a removal when the rollback leaves the offer deactivated would remove the first case; the screens disable the switch while an activation is pending (MB04), so the developers decide whether it is needed. The refusal changes no state and publishes nothing. Clearing the trigger price, or a market price which no longer meets it, lifts the refusal.
18. Without a fresh market price the activation is allowed. Rule 15 refuses takes until a fresh market price arrives, and rule 14 then deactivates the offer if the trigger price is met.

### Screens

19. Create offer: an optional trigger price field on the price step, shown only for a market-based price and cleared when the maker selects a fixed price. Not implemented yet.
20. My offers: a trigger price column, a marker for a deactivated offer whose trigger price is met, a hint while no fresh market price exists, one notification per deactivation of rule 14, and the text of the refusal of rule 17. The marker sits next to the Active switch and shows while a fresh market price meets the trigger price; the hint shows below the trigger price while the offer has a trigger price and its market has no fresh price, and the marker of an activated offer then names this reason too, as its takes are refused (rule 15); a deactivated offer gets no marker for it, as its activation is allowed (rule 18; create-offer.md, "Activate and deactivate"). Both are derived on every market price change and every 30 seconds, as a price turns stale without a change; nothing is stored. The notification goes to the desktop only (`NotificationService.dispatchNotification` with `mobileEligible` false): its text names the trigger price, which is a local setting of the maker (rule 7). `MuSigService` registers its listener as the first step of its `initialize()`, before it observes the activation setting, whose first evaluation can start the offer service at once on another thread; so a deactivation at the first evaluation is notified too.

## Reasons and scope

21. A stale price never decides, as a false deactivation and a false acceptance of a take both come from an old price. Bisq 1 accepts a price of up to 30 minutes. bisq2 uses the 5 minutes of `MarketPrice.isStale()`, the bound which the market price service already defines. A price whose timestamp lies ahead of the local clock counts as fresh, as everywhere `MarketPrice.isStale()` is used; a bound for clock skew would belong to the market price service and not to this rule. A feed outage longer than 5 minutes makes the offers with a trigger price untakeable until a fresh price arrives. This is the safe default, and the maker can clear the trigger price.
22. Not covered: a change of the trigger price of an existing offer (the edit offer design, bisq2#4133, decides it; until then the maker clears it and sets a new one) and a trigger price for a fixed price offer (rule 5). Constraint on the edit offer design: an edit which changes the price to a fixed price must clear the trigger price.

## Compatibility

23. Nothing about the trigger price is published: no offer, contract or network message changes. Field 3 of `MyMuSigOffersStore` is a new field number; the last release (v2.1.15) uses fields 1 and 2. An older node which reads a store with field 3 ignores the field and drops it when it writes the store again. The maker refuses more take requests (rule 15). No released node ever traded MuSig: MuSig runs in dev mode only (rule 20 of [`activation.md`](../../trade/mu-sig/activation.md)).

## Tests

* Rules 1 to 4: `TriggerPriceTest`.
* Rules 8 to 10: `MyMuSigOffersStoreTriggerPriceTest`.
* Rules 11 to 14, 17 and 18: `MuSigOfferTriggerPriceServiceTest`. Rule 17 through the activation of `MuSigService`: `MuSigServiceActivateOfferTest`.
* Rules 15 and 16: `MuSigTakeOfferRequestValidatorTest` (the trigger price cases) and `MuSigTradeServicePendingMessageHandoffTest` (the trigger price cases, through the take of the service).
