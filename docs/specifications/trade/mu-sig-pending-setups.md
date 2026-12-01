# Pending MuSig setups

Status: Proposed (needs maintainer ratification). Source: bisq2 PR #4992, adapted to the order of
[take offer request validation](take-offer-request-validation.md) (bisq2 PR #5124) and to the trade executor rules of
[step failures](mu-sig/step-failures.md).

This specification defines how many setups of a MuSig trade a maker runs at the same time for one offer and one taker,
and when a setup which has not reached the commit point ends. Rules 1 to 4 and 6 apply to the maker of a MuSig
trade, rules 5, 7 and 8 to both traders.

## Terms

- The setup of a MuSig trade starts with the take offer request of the taker (`SetupTradeMessage_A`).
- The commit point of a setup is the write-ahead marker of the deposit signing (rule 1 of
  [step failures](mu-sig/step-failures.md)). From the marker on the trade counts as committed.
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
   maker admitted it, measured by the clock of the maker. The bound counts on the admission date alone: not on the
   take offer date, which the taker chooses, and not on the expiry start of rule 5. The time of admission is kept in
   memory only; a setup stored before the start of the trade service counts from that start. An older pending setup
   does not end by this rule; it only no longer blocks a new request of its taker. Rule 5 ends it.
5. A setup of either trader which has not reached the commit point ends `SETUP_TTL` after its expiry start, and the
   trader reports the failure to the peer. The expiry start of a taker is its take offer date. The expiry start of a
   maker is its admission date of rule 4. A stored setup has no admission date; its expiry start is the earlier of
   the take offer date and the start of the trade service. The trade service checks all its trades in a sweep:
   1. once when it starts, after the protocols of the stored trades exist and before it resumes them or receives a
      message;
   2. then every 10 minutes while it runs (`SETUP_EXPIRY_SWEEP_INTERVAL`).

   The sweep selects the trades without a lock: not final, not committed, and expired. For each selected trade it
   submits one task to the lane of the trade. The task waits for the step in flight and checks the trade again under
   the monitor of its protocol (rule 24 of [step failures](mu-sig/step-failures.md)). It ends the setup only if the
   trade is still not final, not committed and expired. The failure is `SETUP_EXPIRED`, an expected failure; a setup
   with a kept step for a fresh fee estimate or for wallet funds ends with `FEE_RATE_NOT_AGREED` or
   `INSUFFICIENT_FUNDS` (rule 5 of [step failures](mu-sig/step-failures.md)). The end drops the pending messages of
   the trade. Neither the sync of the wallet, nor a daemon which is not ready, nor a halt of trading holds the sweep
   back. A task which the full lanes reject waits for the next sweep, as the trade stays selected. The retry and the
   resume of a kept step make the same check (rule 5 of [step failures](mu-sig/step-failures.md)).
6. The maker rejects a take offer request whose take offer date is `SETUP_TTL` or more before its own clock, with the
   failure `SETUP_EXPIRED`. It checks it with the economics of the request, before the trade exists and before any
   daemon call, and reports the rejection to the taker. A copy of the request of an existing trade is dropped before
   this check (rule 3) and gets no report, also when its date is older than `SETUP_TTL`. With this rule the take offer
   date of an admitted request has three bounds:
   - not more than two hours before the date of the offer (the economics of the request);
   - not more than two hours after the clock of the maker (`Contract.verify`, `NetworkDataValidation.validateDate`);
   - less than `SETUP_TTL` before the clock of the maker (this rule).
7. When the trade service starts, a trader ends each stored trade of its own which is in `INIT` without a queued
   message and without a kept step, with the failure `SETUP_EXPIRED` and a report to the peer. Such a trade lost the
   first step of its setup. A maker's trade lost its take offer request: the node stopped after it stored the trade
   and before its protocol handled the request, and nothing passes the request to the protocol again (first
   limitation). A taker's trade lost its take offer step: the node stopped after it stored the trade and before the
   step ran, or during the `InitTrade` call of the step, which stores no problem, and nothing fires the step again. The
   trade service checks it in one task in the lane of each such trade, after the protocols of the stored trades exist
   and before it resumes them or receives a message, and checks the conditions again under the monitor of the
   protocol. A trade with a queued message or a kept step resumes as before; a kept take offer step of the taker is
   fired again ([queued trade messages](queued-trade-messages.md), "Local events"). The rule applies only at the
   start: a trade which a trader creates while the service runs waits in `INIT` for its first step, and a later resume
   of the trades does not check it.
8. A trader asks its musigd to abort the setup of each trade of its own which ends before the commit point, so that the daemon unlocks the coins which the setup reserved at `GetNonceShares` (`AbortTradeSetup`, `musigd-client.md` rule 34). A setup ends before the commit point when its trade moves to `FAILED` or `FAILED_AT_PEER`, whatever its failure. A trade with the marker fails only on musigd's word that its `SignDepositTx` did not commit (rule 11a of [step failures](mu-sig/step-failures.md)), and a report of the peer does not fail it ([peer error reports](mu-sig/peer-error-reports.md)); the one failure of a committed trade, `DEPOSIT_TIMED_OUT`, gets no call (item 2). A peer cannot use that exclusion: a report of the peer records only the peer's failure (`peersTradeProtocolFailure`), and only the trader's own error handler (`MuSigFsmErrorEventHandler`) sets the own failure (`tradeProtocolFailure`) which the exclusion reads. A change which lets a peer's data set the own failure must keep the exclusion out of the peer's reach. The ends include rules 5 and 7, a report of the peer, every FAIL of the failure policy ([step failures](mu-sig/step-failures.md) rules 4, 5 and 7), the end of a setup which musigd reports as aborted (rules 11 and 13 there) and the end by the answer OK of the abort at the marker (rule 11a there).
   1. The trade service asks at the change of the trade's state. One task in the lane of the trade waits for the step in flight and checks the trade again under the monitor of its protocol (rule 24 of [step failures](mu-sig/step-failures.md)). So a marker which that step writes is seen, and an `InitTrade` of that step, which can create the setup in musigd, has returned before the call; a `TRADE_NOT_FOUND` is then final. The call runs after the task, on an executor of its own, so a daemon which does not answer holds no worker of the lanes.
   2. A trade without the marker did not ask musigd for its `SignDepositTx` as far as the trade store which bisq2 loaded shows, so the call is made at once; if musigd's own record shows the signing, musigd refuses the call with `TRADE_COMMITTED` (limitations: a failed trade without the marker which musigd holds as committed). A trade with the marker may have reached musigd with it, so the trader asks musigd's status first (`GetTradeStatus`) and calls only for the status `setup` or `aborted`. This covers a setup which failed with `SETUP_ABORTED` after its marker, also after an abort whose write failed in musigd, a setup which musigd reported as aborted, and one which musigd aborted on the call of the reconciliation (rule 11a of [step failures](mu-sig/step-failures.md)): the release calls again, and musigd answers with `alreadyAborted`. For `live` or `degraded` the trader makes no call and logs a warning: musigd holds the trade as committed and keeps its coins for it. This is not expected, as a trade with the marker fails only on musigd's word that its `SignDepositTx` did not commit (rule 11a of [step failures](mu-sig/step-failures.md)); the stored trade gets the same answer at each start, so it is a warning and not an error. For `unloadable`, a status unknown to bisq2 or `TRADE_NOT_FOUND` it makes no call either. Only musigd's own refusal `TRADE_COMMITTED` is logged as an error, whether the trade has the marker or not (`musigd-client.md` rule 34). It is normally the refusal of a trade without the marker: a trade with the marker is not expected to get it, as it ended on musigd's word that nothing commits. A trade which failed with `DEPOSIT_TIMED_OUT` is a committed trade whose deposit inputs musigd reclaimed and gets no call.
   3. musigd decides the abort from its own record and refuses a committed trade with `TRADE_COMMITTED`, which changes nothing, so the call never unlocks a coin of a committed trade. No answer and no failed call of a release changes the trade, its state or its failure. The call of the reconciliation, before the trade ended, is the one whose OK ends the trade (rule 11a of [step failures](mu-sig/step-failures.md)). It runs on the same executor and is no release: it has no retries of its own, as the timer of the kept step calls again, and a trade restriction holds it back, unlike a release (item 4).
   4. While musigd is not ready for trades the call waits for the resume of the trades (rule 15 of [step failures](mu-sig/step-failures.md)). Neither the sync of the wallet nor a trade restriction holds it back: the abort signs nothing and selects no coin. The retries are those of `musigd-client.md` rule 34.
   5. Across a restart the stored failed trade is the record of the release; nothing else is stored. When the trade service starts, the state observer of each stored trade sees its state, so the trader asks again once per start for each stored trade which ended before the commit point. musigd answers a repeat with `alreadyAborted` or `TRADE_NOT_FOUND`. A failed trade which the user closed or removed is no longer stored, so a later start does not ask for it; a release which runs at the removal goes on until its end in that run. The cost of a start grows with the number of stored failed trades and has no bound of its own: one `AbortTradeSetup` for each, and one `GetTradeStatus` before it for a trade with the marker, one call at a time on the executor of the release, each with the default call deadline. Within a run a trade is asked once, apart from its retries: its state becomes final once, a second request while its release runs is ignored, and a resume calls only for a release which waits. No flag records a final answer across a restart: musigd answers a repeat at once and changes nothing, and a stored flag would need a new persisted field. bisq2 does not launch musigd itself at this build (`MusigdLauncher` has no caller), so musigd can keep running across a restart of bisq2, and the repeat is the only call which releases a setup whose call did not end in the run before.
   6. A setup which an earlier build ended is asked for at the first start of this build while its failed trade is stored. One which the user closed before relies on musigd's own abort at its `SETUP_TTL` or at its restart (`musigd-client.md` rule 1).

## Reasons

- Rule 1: the trade ID contains the take offer date, and the taker chooses this date (rule 1 of
  [Trade ID](trade-id.md)). So the check for a used trade ID does not limit how many setups one taker runs for one
  offer at the same time. Each setup costs the maker a stored trade, a protocol and calls of the MuSig daemon, and the
  user of the maker does not see the trade before it has a trade chat channel.
- Rule 2: a taker can take the same offer several times, so the limit is not one trade for an offer and a taker. It
  holds only as long as the earlier setup is pending.
- Rule 3: without one step, two requests of one taker with different trade IDs could both pass rule 1.
- Rule 4: without it a taker whose earlier setup stalled could not take the offer again until the setup ended. The
  bound must not count on the take offer date or on the expiry start: a taker could date its first take back and so
  open a second setup for the same offer while the first one still waits for the sweep. `SETUP_TTL` is the time
  after which a failed setup step ends the setup, so after it the pending setup is unlikely to complete. As the
  maker's setup expires on the same admission date (rule 5), the sweep does not end it, and so free the bound, before
  that time. A taker can so hold at most one pending setup per offer in each `SETUP_TTL` of the maker's run. Three
  ways still free the bound sooner: the taker's own failure report (see the limitation of an unfunded taker below), the restart fallback (a
  stored setup counts from the start of the service, and expires on the earlier take offer date), and a failed step
  of the maker, whose failure policy counts from the take offer date ([step failures](mu-sig/step-failures.md) rule
  5).
- Rule 5: before the commit point nothing is signed, so an end is safe for both traders. Without an end a setup which
  waits for a message of the peer would keep its trade, its protocol and the coins which the daemon reserved for it.
  - The maker counts from its admission date because the taker chooses the take offer date. A date up to two hours
    after the maker's clock (`Contract.verify`) must not keep the maker's setup open longer, and a date dated back
    must not end it sooner: the end frees the bound of rule 4, so a taker who dates each take back by almost
    `SETUP_TTL` would get a new setup of the offer each sweep interval, and each one lets the maker's daemon reserve
    coins (first limitation). An earlier date only ends the taker's own setup sooner.
  - The admission date is not stored with the trade. After a restart a stored setup counts from the earlier of its
    take offer date and the start of the service: a setup whose node was off for a day does not get another
    `SETUP_TTL`, and the end still comes at most two hours after `SETUP_TTL` of the real admission. That does not
    justify a new field in the persisted trade, at the cost that a take dated back ends soon after a restart.
  - The sweep runs at the start before the resume, so a setup which expired while the node was off ends first in
    its lane, and the resume finds it final and asks the daemon nothing for it. This holds also for a taker whose
    maker has already sent message D: the maker is committed from message C on, the taker is not, so the taker's
    setup ends before the node receives D, and the maker's trade waits for the deposit timeout of its daemon (ADR-0005
    D7). Nothing is lost, as the taker never signed the deposit, but the maker's coins stay locked until that
    timeout. Signing a deposit for a setup older than `SETUP_TTL` instead would break the bound which both traders
    rely on, and the start does not know whether a message D is on its way.
  - The check under the monitor after the step in flight makes the end and the deposit signing exclusive: either the
    signing step set the marker first, and the setup stays committed, or the trade failed first, and the step does
    not start from the final state. A committed trade has a DepositTx which the daemon may have signed; it ends by
    the deposit timeout of the daemon (ADR-0005 D7), not by this rule.
  - The end signs nothing and selects no coin, so no gate of a signing step applies: a setup must also end while the
    wallet syncs, the daemon is not ready or trading is halted.
- Rule 6: a request which is already `SETUP_TTL` old would start a setup which the taker's own expiry, counted
  from that date, ends at the next sweep, often at once (rule 5); the taker's report then ends the maker's setup.
  The rejection answers the taker before the maker reserves coins. A copy of the request of an existing trade keeps
  rule 3, as a report would fail the taker's trade, which rule 5 ends on its side. The rule does not bound the age of
  a request further: a delay of the network or of the maker's mailbox of a few hours is normal, and the maker's setup
  counts from its admission (rule 5), so a late but admitted request still gets its full `SETUP_TTL` on the maker's
  side.
- Rule 7: waiting for `SETUP_TTL` would keep the offer blocked for the taker (rule 4) and leave a trade which the user
  of the maker cannot see (first limitation). The maker may already have answered the taker when the write after the
  request was lost, so the report tells the taker that the setup ended. The take offer request is not stored with the
  trade to replay it instead: nothing is signed before the commit point, so an end costs the taker only a new take,
  while a stored request would add a persisted field and a second way into the setup which the admission checks
  (rules 1 to 4 and 6) would have to guard again.
  - The taker's trade ends as well, not after `SETUP_TTL`: a trade which does not move for a day is worse for the user
    than a failed one, which lets the user take the offer again at once. Nothing was signed and the taker's
    `InitTrade` reserves no coin. The step is not fired again for the user, as without a kept step the node cannot
    tell whether the step ran, and only the user takes an offer. If message A reached the maker, the report ends the
    maker's setup too. A taker's step which was kept is fired again instead, as a retry in a running node would run it
    ([queued trade messages](queued-trade-messages.md), "Local events").

## Compatibility

- `SETUP_ALREADY_PENDING` is the value 10 and `SETUP_EXPIRED` the value 14 of `TradeProtocolFailure`. A node which
  does not know a value reads `UNKNOWN` and shows the text of the report as an unexpected failure.
- The persisted format does not change. A taker stores the failure of a report with its trade, so a store can contain
  the new value. A node of an earlier version reads it as `UNKNOWN`.
- MuSig is not released, so no released node sends or receives the new values.

## Limitations

- **A stalled setup keeps its coins reserved until it ends.** The coins which the daemon of the maker reserved for the half deposit at `GetNonceShares` stay reserved while the setup is pending. Rule 5 ends a stalled setup only at `SETUP_TTL`, and rule 8 then releases its coins. So rule 1 limits a rate, not a total: one taker can leave one stalled setup per offer in each `SETUP_TTL` (the reason of rule 4 names the ways which free the bound sooner), and each one keeps its coins reserved until its end. Several offers or several user profiles of the taker multiply it. After the end the coins can stay reserved for a while: until a later call of rule 8 succeeds (a daemon which is not ready, until the next resume; a daemon which is busy past the retries of `musigd-client.md` rule 34, until the next resume or the next setup expiry sweep, at most 10 minutes later), until musigd unlocks a coin whose unlock the wallet refused (`pendingCoins`), or, where rule 8 cannot release them (a daemon before bisq-musig `c6b980a`, a record which does not load, a failed trade which the user closed before a call succeeded), until musigd's own abort at its `SETUP_TTL`, 24 h after the setup's `InitTrade`, or a restart of musigd (`musigd-client.md` rule 1).
  - A setup of the maker waits for the taker in `MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES` when the taker
    does not send its next setup message. A stored setup is in `INIT` when the trade service shut down, or the node
    stopped, after the maker stored the trade and before its protocol handled the request. After the restart nothing
    passes the request to the protocol again, and the maker drops a new delivery of the request, as its trade ID is
    used (rule 3); rule 7 ends such a trade at the start. The stored trade is also in `INIT` when the node stops after
    the protocol handled the request and before the write after the request completed. The trade store no longer
    drops that write ([Store write results](../persistence/store-write-results.md), "Trade stores"), so only a kill or
    a crash before the write completed leaves this case. In this case the maker has already answered the taker.
  - The user of the maker cannot end such a setup before rule 5 does. A trade in `INIT` without a trade chat channel
    is not in the list of the open trades, because the list shows a trade only together with its channel. For a
    trade in the list, the desktop offers the closing only after the trade failed or was completed.
  - The maker can publish the offer again. The new offer has another ID, so the taker can take it.
  - What would remove it: an end of a stalled setup before `SETUP_TTL`, which needs a proof of the taker's funds before the maker's daemon reserves coins (a protocol change, see the limitation of an unfunded taker below). The release of the coins at the end is rule 8. Its tests in `MuSigTradeServiceTest` and `MuSigSetupReleaseTest` run against a gRPC test daemon, and `MusigdTradeE2eTest` stage 17 shows against two real musigd that a maker's setup which ends as the sweep ends it gets its coins back.
  - Who decides: the developers (with ADR-0005 D7 and the coin release of the daemon).
- **A failed trade without the marker which musigd holds as committed keeps its failure.** For such a trade musigd refuses the abort with `TRADE_COMMITTED`. bisq2 logs it as an error and changes nothing: the trade stays `FAILED`, its deposit observation stays stopped, and the user sees no alert. If the trader's message with its signature of the DepositTx left the node before (message D of the maker), the peer can publish the DepositTx while the node shows a failed trade. The musigd of a taker can have published it itself.
  - When it happens: for a trade which reached `SignDepositTx` in musigd while the trade store which bisq2 loads holds no write-ahead marker of rule 8 item 2. bisq2 then holds the trade as a setup before the commit point, although musigd reports it as `live`, and rule 5 ends it at `SETUP_TTL`, as the setup expiry sweep reads only the marker of bisq2, unless a report of the peer ends it sooner. Three ways lead there; this build writes the marker before every `SignDepositTx`, so the last two need a trade store which misses a completed write:
    - a build before the marker (developer mode builds only; MuSig has no release);
    - a trade store which is older than the write of the marker and which the persistence layer reads when the main file does not read (the backup fallback of `PersistableStoreReaderWriter` and `RestoreService`);
    - a data directory which the user restored from a copy older than the write of the marker, while musigd keeps its own, newer store (bisq2 does not launch musigd itself at this build).
  - Why the funds stay safe: musigd decides the abort from its own record under the lock of the trade and refuses a trade whose own `SignDepositTx` committed with `TRADE_COMMITTED` before it changes anything (rule 8 item 3), so the call never unlocks a coin of the trade, whatever the store of bisq2 holds. musigd keeps the trade and its coins: the coins stay reserved for the DepositTx until it or a conflicting spend is final, and musigd reclaims them at its deposit timeout if the DepositTx is in no block by then. What is lost is the trader's view of the trade, not its funds.
  - Divergence: bisq-musig ADR-0004 D7 (a proposal at `c6b980a`, to be ratified) says that bisq2 must then treat the trade as committed, resume it or wait for the deposit timeout. bisq2 does not: it keeps the failure.
  - Why it is not removed now: the end of such a trade by the setup expiry sweep predates the release, with the same stopped observation; the release only adds musigd's refusal, the one sign that the trade committed, and logs it. Following D7 would need a way back from the final state `FAILED` and a screen of its own for such a trade. A store older than the marker makes this a case of every build with the marker too, not only of a build before it, so it is an input to the decision on D7.
  - Who decides: the developers, with the ratification of ADR-0004 D7.
- **An unfunded taker and a taker which never answers.** The maker's daemon reserves the coins of the half
  deposit at `GetNonceShares` on message A, before the taker has shown any funds: message A carries only the taker's
  key shares, and the taker's own `GetNonceShares` follows message B. A taker whose wallet cannot fund its deposit ends
  its setup one hour after its first refused `GetNonceShares` (`UNFUNDED_SETUP_GRACE`, rule 5 of
  [step failures](mu-sig/step-failures.md)) and reports `INSUFFICIENT_FUNDS`, so the maker's trade fails at the peer
  then, not after 24 h, and the taker can take the offer again. A taker which never sends message C, for example a
  modified client, sends no report: the maker's trade waits until rule 5 ends it, and its coins stay reserved until rule 8 releases them at that end (first limitation). A taker does not need to stay silent either: a taker which sends message A and then a failure report ends the maker's trade, which then no longer counts as a pending setup (next limitation), and it can take the offer again at once. Each such cycle lets the maker's daemon reserve fresh coins; rule 8 releases the coins of each ended setup at its end, so the cycle holds only the coins of the setup which runs, as long as musigd answers the call (first limitation). Silent setups still add up: one per offer and taker profile for `SETUP_TTL` each, and profiles cost nothing, so a taker with enough profiles can hold all coins of the maker's wallet for up to `SETUP_TTL`, in as many setups as the wallet holds half deposits; the maker's other setups then fail with `INSUFFICIENT_FUNDS` at its own `GetNonceShares`, and the maker funds check refuses every further take, honest ones included. `MuSigTradeServicePendingMessageHandoffTest.aTakerWhoseEarlierSetupsOfTheOfferEndedWithItsReport-
  CanTakeItAgain` pins that an ended setup does not count as pending.
  - Status: BETA criterion 12 of [activation](mu-sig/activation.md), whose listed conditions hold at this build (rule 8 and its test against a real musigd), apart from the skip of a setup in the status `unloadable` or unknown to bisq2 (rule 8 item 2), which musigd's own `SETUP_TTL` abort covers; the maintainers ratify it. The silent setups across taker profiles stay as a limitation: they hold coins with an end, at `SETUP_TTL`. The one hour end above covers only a taker which follows the rules.
  - Why it is not removed now: an end of a silent setup before `SETUP_TTL` would need a proof of the taker's funds first. A bound of the pending setups of an offer across taker profiles would let a few profiles hold the
    offer for every taker. A bound of all pending setups of the maker does not help either: the silent setups fill the
    bound for `SETUP_TTL` each, so honest takes are refused as they are now by the maker funds check of
    [take offer](../offer/mu-sig/take-offer.md). A bound of the number of setups which one taker profile starts in a
    time window does not change the outcome: the attack needs only as many setups as the maker's wallet holds half
    deposits, usually a few, so a bound only multiplies the needed profiles, and profiles cost nothing. Such a bound
    would also need an admission date which the maker records; today it is kept in memory only, and the take offer
    date of the contract is chosen by the taker. So bisq2 adds no bound. The maker funds check refuses a take at once
    when the coins are used up, and
    `MuSigTradeServicePendingMessageHandoffTest.aSilentTakersSetupEndsAtTheSetupTtlAndAnotherTakeStill-
    NeedsFundsOfItsOwn` pins the residual.
  - What removed the report-and-retake part: the musigd call which aborts a setup and releases its coins at once (`AbortTradeSetup` of bisq-musig `c6b980a`), which bisq2 makes when a setup ends before the commit point (rule 8). For the silent taker the same call releases the coins when rule 5 ends the maker's setup, and musigd aborts the setup at its `SETUP_TTL` itself (ADR-0004 D5). What would remove the rest: a proof of the taker's funds before the maker's daemon reserves coins (a protocol change).
  - Who decides: the developers and the maintainers.
- **The rule limits the setups at the same time, not their number.** A taker can end its pending setup with a failure
  report, which fails the trade of the maker in any state, and then take the offer again. Each of these trades stays
  a stored, failed trade of the maker.
  - What would remove it: a limit of the take offer requests of one taker for one offer in a time span. It bounds the
    stored trades; for the coins which each setup lets the maker's daemon reserve it is not enough (see the limitation of an unfunded taker above).
  - Who decides: the developers.
- **Rejected requests are not remembered.** The MuSig trade store keeps the IDs of its trades, also of closed trades
  (see [take offer request validation](take-offer-request-validation.md)), but no IDs of rejected requests. When a
  request which the maker rejected, by rule 1 or by the validation, is delivered again and passes then, the maker
  creates the trade. The trade of the taker with this ID has failed on the report, so the new trade of the maker waits
  for a setup message which does not come, until rule 5 ends it (first limitation).
  - What would remove it: a stored record of the IDs of rejected requests.
  - Who decides: the developers.
- **A report can follow an accepted request.** Two copies of one request can get different results, and the maker
  sends the report of a rejected copy after the step of rule 3. The limitation "Copies of a take offer request with
  different results" of [Pending trade messages](pending-trade-messages.md) describes it.
