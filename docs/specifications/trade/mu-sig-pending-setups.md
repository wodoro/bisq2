# Pending MuSig setups

Status: Proposed (needs maintainer ratification). Source: bisq2 PR #4992, adapted to the order of
[take offer request validation](take-offer-request-validation.md) (bisq2 PR #5124) and to the trade executor rules of
[step failures](mu-sig/step-failures.md) (BT-08).

This specification defines how many setups of a MuSig trade a maker runs at the same time for one offer and one taker.
It applies to the maker of a MuSig trade.

## Terms

- The setup of a MuSig trade starts with the take offer request of the taker (`SetupTradeMessage_A`).
- A setup of the maker is pending while its trade is in the state `INIT` or
  `MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES`. In the second state the maker has answered the request and waits
  for the next setup message of the taker. The setup is no longer pending when the trade reaches a later state or when
  the trade fails. A trade fails by a failure of the maker and by a failure report of the taker.

## Rules

1. For one offer and one taker the maker runs at most one pending setup. While a setup is pending, the maker rejects a
   take offer request of the same taker for the same offer which has another trade ID. The failure is
   `SETUP_ALREADY_PENDING`. The report carries the trade ID of the rejected request. The request creates no trade.
2. Rule 1 counts only trades in which the node is the maker. A pending setup does not affect a request of another
   taker, a request for another offer, or a trade in which the node is the taker. When the setup is no longer pending,
   the taker can take the offer again.
3. The maker checks rule 1 in one step with the check for a used trade ID, the validation and the creation of the
   trade (see [take offer request validation](take-offer-request-validation.md)). It handles two requests which
   arrive at the same time one after the other, so two requests of one taker with different trade IDs cannot both
   pass rule 1. A request with a used trade ID is dropped before rule 1 and gets no report.
4. A pending setup counts for rule 1 only for `SETUP_TTL` (24 h, [step failures](mu-sig/step-failures.md)) after the
   maker admitted it, measured by the clock of the maker: the take offer date is chosen by the taker. The time of
   admission is kept in memory only; a setup stored before the start of the trade service counts from that start.
   An older pending setup does not end by this rule; it only no longer blocks a new request of its taker.

## Reasons

- Rule 1: the trade ID contains the take offer date, and the taker chooses this date (rule 1 of
  [Trade ID](trade-id.md)). So the check for a used trade ID does not limit how many setups one taker runs for one
  offer at the same time. Each setup costs the maker a stored trade, a protocol and calls of the MuSig daemon, and the
  user of the maker does not see the trade before it has a trade chat channel.
- Rule 2: a taker can take the same offer several times, so the limit is not one trade for an offer and a taker. It
  holds only as long as the earlier setup is pending.
- Rule 3: without one step, two requests of one taker with different trade IDs could both pass rule 1.
- Rule 4: a setup which waits for the taker has no end yet (first limitation). Without rule 4 a taker whose earlier
  setup stalled could not take the offer again until the maker removed the trade, which the bound itself would have
  caused. `SETUP_TTL` is the time after which a failed setup step ends the setup, so after it the pending setup is
  unlikely to complete. A taker can so hold at most one pending setup per offer in each `SETUP_TTL`.

## Compatibility

- `SETUP_ALREADY_PENDING` is the value 10 of `TradeProtocolFailure`. A node which does not know the value reads
  `UNKNOWN` and shows the text of the report as an unexpected failure.
- The persisted format does not change. A taker stores the failure of a report with its trade, so a store can contain
  the new value. A node of an earlier version reads it as `UNKNOWN`.
- MuSig is not released, so no released node sends or receives the new value.

## Limitations

- **A pending setup has no time limit.** A trade of the maker which stays in one of the two states blocks its offer
  for its taker for `SETUP_TTL` (rule 4): the taker gets `SETUP_ALREADY_PENDING` for every new request for this offer
  in that time. The trade itself, and in the MuSig daemon the coins which `GetNonceShares` reserved for the half
  deposit, stay until the trade is removed. So rule 1 limits a rate, not a total: one taker can leave one stalled
  setup per offer in each `SETUP_TTL`, and each one keeps its coins reserved. Several offers or several user
  profiles of the taker multiply it.
  - The trade stays in `INIT` when the trade service shuts down, or the node stops, after the maker stored the trade
    and before its protocol handled the request. After the restart nothing passes the request to the protocol again,
    and the maker drops a new delivery of the request, as its trade ID is used (rule 3). The stored trade is also in `INIT` when the node stops after the
    protocol handled the request and before the write after the request completed. The trade store no longer drops
    that write ([Store write results](../persistence/store-write-results.md), "Trade stores"), so only a kill or a
    crash before the write completed leaves this case. In this case the maker has already answered the taker.
  - The trade stays in `MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES` when the taker does not send its next setup
    message.
  - The user of the maker cannot end such a setup. A trade in `INIT` without a trade chat channel is not in the list
    of the open trades, because the list shows a trade only together with its channel. For a trade in the list, the
    desktop offers the closing only after the trade failed or was completed.
  - The maker can publish the offer again. The new offer has another ID, so the taker can take it.
  - The setup time limit of [step failures](mu-sig/step-failures.md) (`SETUP_TTL`) applies only to a setup with a
    kept step (rule 5 there). A setup which waits for a message of the taker does not fail by it.
  - What would remove it: a time limit for the two states which the maker measures and which ends the setup, and at
    startup the removal or the failure of a maker trade which is still in `INIT`; in the daemon, the release of the
    reserved coins of an ended setup.
  - Who decides: the developers (BT-04, with ADR-0005 D7 and the coin release of the daemon).
- **An unfunded taker and a taker which never answers (BT-56).** The maker's daemon reserves the coins of the half
  deposit at `GetNonceShares` on message A, before the taker has shown any funds: message A carries only the taker's
  key shares, and the taker's own `GetNonceShares` follows message B. A taker whose wallet cannot fund its deposit ends
  its setup one hour after its first refused `GetNonceShares` (`UNFUNDED_SETUP_GRACE`, rule 5 of
  [step failures](mu-sig/step-failures.md)) and reports `INSUFFICIENT_FUNDS`, so the maker's trade fails at the peer
  then, not after 24 h, and the taker can take the offer again. A taker which never sends message C, for example a
  modified client, sends no report: the maker's trade waits (first limitation), and its coins stay reserved until the
  daemon restarts. A taker does not need to stay silent either: a taker which sends message A and then a failure
  report ends the maker's trade, which then no longer counts as a pending setup (next limitation), and it can take
  the offer again at once. Each such cycle lets the maker's daemon reserve fresh coins, and the coins of the ended
  setup stay reserved too. So one taker profile, without funds and without a time bound, can reserve all coins of
  the maker's wallet in as many cycles as the wallet holds half deposits; the maker's other setups then fail with
  `INSUFFICIENT_FUNDS` at its own `GetNonceShares`, and the maker funds check refuses every further take, honest
  ones included. `MuSigTradeServicePendingMessageHandoffTest.aTakerWhoseEarlierSetupsOfTheOfferEndedWithItsReport-
  CanTakeItAgain` pins the cycle.
  - Status: an open release blocker, not an accepted limitation. It is BETA criterion 12 of
    [activation](mu-sig/activation.md). The one hour end above covers only a taker which follows the rules.
  - Why it is not removed now: an end of the maker's setup releases no coin, only a daemon restart does (bisq-musig
    `TODO(RP-04)`). A bound of the pending setups of an offer across taker profiles would let a few profiles hold the
    offer for every taker. A bound of all pending setups of the maker does not help either while a waiting setup has
    no end: the silent setups fill the bound and keep it full, so honest takes are refused as they are now by the
    maker funds check of [take offer](../offer/mu-sig/take-offer.md). How a waiting setup ends is BT-04, which the
    maintainers decide. A bound of the number of setups which one taker profile starts in a time window does not
    change the outcome: the attack needs only as many setups as the maker's wallet holds half deposits, usually a
    few, so a bound only multiplies the needed profiles, and profiles cost nothing. Such a bound would also need an
    admission date which the maker records; today it is kept in memory only, and the take offer date of the contract
    is chosen by the taker. So bisq2 adds no bound. The maker funds check refuses a take at once when the coins are used
    up, and `MuSigTradeServicePendingMessageHandoffTest.aSilentTakerLeavesTheMakersSetupWaitingAndAnotherTakeNeeds-
    FundsOfItsOwn` pins the residual.
  - What would remove it: for the report-and-retake cycle, a musigd call which aborts a setup and releases its coins
    at once (bisq-musig RP-04), which bisq2 makes when a setup ends before the commit point; the abort at
    `SETUP_TTL` alone (ADR-0004 D5) keeps each reported setup's coins for 24 h. For the silent taker, the maker side
    end of a setup which waits for the taker (BT-04 action 1) or the daemon side abort at `SETUP_TTL` (ADR-0004 D5,
    bisq-musig RP-03 and RP-04). For both, a proof of the taker's funds before the maker's daemon reserves coins (a
    protocol change). At bisq-musig 9678f94 none of the daemon parts exists, and bisq2 makes no such call (criterion
    12 of [activation](mu-sig/activation.md)).
  - Who decides: the developers and the maintainers.
- **The rule limits the setups at the same time, not their number.** A taker can end its pending setup with a failure
  report, which fails the trade of the maker in any state, and then take the offer again. Each of these trades stays
  a stored, failed trade of the maker.
  - What would remove it: a limit of the take offer requests of one taker for one offer in a time span. It bounds the
    stored trades; for the coins which each setup lets the maker's daemon reserve it is not enough (BT-56 above).
  - Who decides: the developers.
- **Rejected requests are not remembered.** The MuSig trade store keeps the IDs of its trades, also of closed trades
  (see [take offer request validation](take-offer-request-validation.md)), but no IDs of rejected requests. When a
  request which the maker rejected, by rule 1 or by the validation, is delivered again and passes then, the maker
  creates the trade. The trade of the taker with this ID has failed on the report, so the new trade of the maker waits
  for a setup message which does not come (first limitation).
  - What would remove it: a stored record of the IDs of rejected requests.
  - Who decides: the developers.
- **A report can follow an accepted request.** Two copies of one request can get different results, and the maker
  sends the report of a rejected copy after the step of rule 3. The limitation "Copies of a take offer request with
  different results" of [Pending trade messages](pending-trade-messages.md) describes it.
