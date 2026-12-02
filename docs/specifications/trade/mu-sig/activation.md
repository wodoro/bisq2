# Activation of MuSig trading

Status: Proposed (needs maintainer ratification). Source: ADR-0008 D5 of bisq-musig `concept/decisions`, ADR-0009 D5
(daemon info).

This specification defines when MuSig trading runs on a node and which development shortcuts it allows. It also records
the open activation decision for the maintainers.

## Rules

1. One policy decides activation: MuSig is available only if all of the following hold.
   - The daemon (musigd) is known: it is reachable and reports its network.
   - The daemon supports this client's trade protocol version.
   - The daemon can run trades: it was started with a trade wallet and allows trades on its network (GetInfo
     readiness). Whether the wallet is open or synced does not count: the user opens the wallet in the MuSig UI,
     which exists only while MuSig is available.
   - One of two branches holds:
     - Dev mode branch: dev mode is on, the daemon network is not mainnet, and the user switched MuSig on (the stored
       activation flag).
     - Release branch: dev mode is off, the release phase is BETA or GA, the activation date is set and reached, the
       daemon network is mainnet, and the user's consent for this phase is stored.
2. Every criterion fails closed. An unknown daemon, an unknown network, a missing date, a date in the future and a
   missing consent all make MuSig unavailable.
3. Dev mode with a mainnet daemon is never available, in every phase and at every date. Before a daemon answered
   GetInfo, dev mode assumes a regtest daemon (see "Daemon info until musigd reports it").
4. The stored activation flag counts only in dev mode. Consent counts only for the phase in which the user gave it:
   consent given in BETA does not count in GA.
5. The release phase and the activation date are constants of the release. Only a new release changes them. The date is
   compared with the local clock at each evaluation.
6. The dev shortcuts are allowed only in dev mode with a known daemon on a test network: a trade without mediator or
   arbitrator (on the taker and on the maker) and test network addresses in wallet send. No shortcut skips the deposit
   confirmation (`deposit-confirmation.md`, rule 11).
7. Outside the dev shortcuts every MuSig trade names a mediator and an arbitrator. The taker refuses to take without
   them, and the maker refuses a take request whose contract names none.
8. The dispute agent services run in dev mode, or in a BETA or GA release after the activation date. They do not need a
   daemon (see `docs/specifications/support/mu-sig-dispute-agents.md`).
9. The trade network of the node (burningman receivers) is the network the daemon reports. An unknown daemon gives
   mainnet, which has no test fixture.

## Wind-down

10. The node evaluates the policy at start, when the user switches MuSig on or off, and when an open trade is closed.
11. When MuSig is available, the MuSig services run. New trades are allowed from the moment the node starts the
    services: the trade service replays at its start the take requests that it received earlier in this run, for
    example from the mailbox, and accepts them (`docs/specifications/network/startup-replay.md`). The UI publishes
    offers and takes offers only once the services run. When the start of the services fails, no new offer, take or
    take request is allowed: the node removes its own offers from the network as in rule 12, keeps the services as they
    are, and does not start them again by itself. The user retries by switching MuSig off and on.
12. When MuSig stops being available while MuSig trades are open, MuSig winds down:
    - the own offers are removed from the network and are no longer republished. They stay activated in the node's
      own offer list, so that they are published again when MuSig is available again. A new offer whose publish
      overlaps the start of the wind-down is removed from the network again once its publish is done: at that moment
      the node checks a second time whether new trades are allowed. The removal is best effort: a failed removal is
      logged and not retried, and the offer stays on the network until its data expires. The maker refuses takes of
      such an offer while its services run; after a stop no service answers them;
    - the node publishes no new offer, takes no offer, and refuses every take request as "offer not available" before
      it validates or claims the offer. The maker and the taker check again when they register the new trade, and the
      node stops new trades before it counts the open trades, so every trade is either counted or refused. A take
      request of a trade that exists is a resend or a replay at startup: the maker drops it without an answer before
      this check, so that the open trade on the taker's node receives no error report;
    - every open trade runs on: its messages, user actions, timers and dispute messages are processed as before;
    - the MuSig UI stays visible, so that the user can complete the open trades. The activation button of dev mode
      follows the user's switch, so the user can switch MuSig on again during the wind-down.
13. The services stop when MuSig is not available and no MuSig trade is open, also when the last open trade of a
    wind-down is closed. A running node that stops removes its own offers from the network as in rule 12. When the
    services start again, the offer service publishes the activated own offers, once. The offer service starts only when
    the gate starts the MuSig services, so a node whose MuSig services do not run publishes no own offer.
14. A node whose MuSig services do not run does not start them for stored trades alone. Starting the daemon for stored
    trades is the rule of the daemon launcher (ADR-0009 D7).
15. The emergency alerts (halt of trading, minimum version) are not part of this rule set; see
    `docs/specifications/trade/trade-restrictions.md`.

## Trade protocol version in the contract

16. `MuSigContract` field 11 `tradeProtocolVersion` holds the trade protocol version of the trade. The taker sets it
    from the offer, so both traders sign it as part of the contract hash. The offer's own `tradeProtocolVersion` is
    excluded from the offer hash and from `Offer.equals`, so without field 11 the signed contract would not bind a
    version.
17. `MuSigContract.verify()` refuses a contract whose field 11 is not a valid version string (digits and dots, at most
    11 characters) or differs from the version of the offer in the contract. An empty field, which a contract written
    before field 11 parses to, is refused.
18. The taker refuses to take an offer of another version than `MuSigProtocol.VERSION`
    (`PROTOCOL_VERSION_NOT_SUPPORTED`), before any trade, key or message exists.
19. The maker refuses a take request when the message version or the contract version is not `MuSigProtocol.VERSION`
    (`PROTOCOL_VERSION_MISMATCH`), and when the contract version differs from the version of its own offer
    (`OFFER_NOT_AVAILABLE`).
20. Compatibility. Field 11 is a new field number. The other `MuSigContract` changes since the last release are not
    additive:
    - v2.1.13 has `priceSpec = 6` and `marketPrice = 7`. Before the contract pinned the trade protocol version, this branch added `arbitrator = 6` and moved
      `priceSpec` to 7 and `marketPrice` to 8. A field number of the last release therefore has another type and
      meaning. This is acceptable only because no released node ever traded MuSig: MuSig runs in dev mode only, and
      the last release ships `MuSigProtocol.VERSION` 1.0.0, which this branch refuses. The maintainers decide whether
      this stays or the release numbers are restored (question 4 of the decision record below).
    - Field 11 belongs to the same version change as fields 9 and 10 (ADR-0008 Consequences), which raised
      `MuSigProtocol.VERSION` from 1.0.0 to 2.0.0. Version 2.0.0 was never released, so it is not raised again for
      field 11 (question 6 of the decision record below). Builds of this branch from before field 11 also use 2.0.0. Such a build and this one cannot trade with
      each other, and the failure is a parse or contract verification error, not `PROTOCOL_VERSION_MISMATCH`.
    - Dev mode trades and dispute cases stored by such a build cannot be read. The stores skip them, log the trade id at
      warn level, and the next write drops them. ADR-0008 does not migrate regtest dev trades. BETA criterion 7 makes
      the BETA version differ from every version of a dev mode release.
21. Each setup message (A, B, C, D) is checked against the version which the signed contract pins, and before the
    commit point the pinned version must be `MuSigProtocol.VERSION`, for the taker's take offer step as well. So a trade
    whose app is updated to another version before the commit point ends at its next setup step, before a daemon call
    of that step: it sends no setup message with a version whose rules it does not run (INV-0007-09), and the report of
    the failure carries the pinned version. The failure is `PROTOCOL_VERSION_MISMATCH`, as at the take. A committed trade which runs its queued message C or its kept message D after such an update goes on, and it refuses a message C or D with
    another version than the pinned one. This is the check of the version only: no code selects its rules by the pinned
    version. A release which raises `MuSigProtocol.VERSION` must build the requests of the setup steps of a committed
    trade (message C and D) by the rules of the pinned version (ADR-0008 D5), for example the Redirect receivers of
    `GetPartialSignatures`. Else musigd refuses the repeated request, and the trade raises the alert. The messages which
    a trade sends carry the pinned version: the trade service sets `Trade.protocolVersion`, which is not stored, from the
    contract. Proposed (needs maintainer ratification). As the trade's pinned version must equal
    `MuSigProtocol.VERSION` at the take (rule 19), this is the same check while the node supports one version. The
    mediation settlement messages are compared with the version of the trade, other later trade messages are not
    checked, and the daemon does not receive the version (`InitTrade` of ADR-0009 D3). Both are needed once a node
    supports more than one version (ADR-0008 D5, INV-0008-14).

## Trade protocols page

22. The MuSig card on the trade protocols page says "Coming soon" only while MuSig does not run on the node (available
    or winding down). It names a release date only from `MuSigActivation.ACTIVATION_DATE`, and none while the date is
    not set. The MuSig protocol page names no quarter. Its release text comes from the same date: without one it says
    that no release has enabled MuSig trading yet, with one it names that date. The page text uses its own i18n keys,
    so a locale without a translation of them shows the English text, never an older estimate.

## Daemon info until musigd reports it

The node asks musigd `GetInfo` (ADR-0009 D5) every 10 seconds, independent of the MuSig trade service, and evaluates
the gate again after each changed answer. It asks only where MuSig can become available in this run: in dev mode, or
in a BETA or GA release with an activation date, also before the date (`MuSigActivation.daemonInfoNeeded`). A release
without a date reads no cookie and opens no connection to a daemon; the release that sets the date turns the poll
on. The gate reads the last answer and never calls the daemon. A daemon that
fails the checks of `docs/specifications/trade/mu-sig/musigd-client.md` (instance id of the cookie, API major
version) gives no answer.

- Before a daemon answered in this run, dev mode assumes the local regtest setup with this client's protocol version.
  This keeps UI work without a daemon possible. A dev mode node whose daemon runs on mainnet is refused by rule 3 as
  soon as the daemon answers.
- After an answer the assumption no longer applies. A daemon that stops answering is unknown, also in dev mode, once
  three polls in a row got no answer (no cookie, no daemon at the port, no answer in time). Until then the last
  answer stays. Reason: one lost or slow answer, such as during a daemon restart or a long request, must not close
  the gate and withdraw the user's offers.
- A definite answer takes effect at once: a daemon that answered, a cookie refused for its permissions, owner, type
  or format, a daemon of another run (instance id) and a daemon of another API major version. bisq2 logs a refused
  cookie and another run at warn level, once per changed reason. An unreadable cookie counts as no answer, but is
  logged at warn level once as well, so that a cookie which stays unreadable is visible.
- A daemon of another run is asked once more in the same poll, with the cookie read again: a restarted daemon that
  got the port of the old cookie looks like that until the new cookie is read. Only a second mismatch is a refusal.
- Outside dev mode only an answer makes the daemon known. Rule 2 keeps MuSig unavailable until then.

## Reasons

- Dev mode trusts published development keys for bonded roles, oracle data, alerts and bans. A peer could install its
  own mediator and arbitrator. Rule 3 keeps this trust root off mainnet.
- The stored activation flag defaults to true in every store first written in dev mode. Rule 4 keeps such a store from
  starting mainnet trading without a decision by the user.
- A remote switch would give a bonded role the power to turn MuSig on. The phase and date are constants of the release
  instead (rule 5).
- A trade whose deposit is signed cannot be abandoned without risk to funds. Switching MuSig off or losing a criterion
  must therefore stop only new exposure, never the open trades (rule 12).

## State of the shipped build

The build ships the release phase BETA, no activation date and no consent value. Outside dev mode MuSig is therefore
unavailable, whatever the daemon reports, and the dispute agent services do not run. In dev mode MuSig runs as before:
when the user switches it on.

Outside dev mode the policy only ever sees the phase BETA, so the reason `DEV_PHASE` cannot occur in the shipped build;
it is kept so that the policy is complete for every phase. The shipped build is closed by two facts: the activation date
is not set, and no consent value exists. A release that sets the date starts the dispute agent services without any
consent, as rule 8 says. MuSig trading still needs the consent of the user.

These code paths still read dev mode directly. None of them decides activation, the dispute agent services or the dev
shortcuts:

- `MuSigReleasePhase.current()` selects the DEV limits in dev mode. The gate refuses dev mode with a mainnet daemon, so
  the DEV limits reach no mainnet trade once the daemon reports its network. Until then rule 3 applies.
- `MuSigDaemonInfo.untilReported` assumes the regtest daemon in dev mode (see above).
- `SettingsStore` sets the legacy flag on by default in dev mode, `SettingsService.setMuSigActivated` stores it only in
  dev mode, and `TradeOverviewView` shows the legacy activation button only in dev mode. Rule 4 ignores the flag outside
  dev mode. The consent step replaces all three.
- `MuSigTakeOfferReviewView` uses a shorter timer in dev mode.

## Known limitations

- **No consent value and no risk notice.** The release branch can never be met.
  - Why it is not removed now: the consent step belongs to the release that enters BETA and needs a reviewed risk text.
  - What removes it: a stored consent per phase in the settings and its step in the activation button.
  - Who decides: the developers, together with the activation date.
- **The daemon network is assumed in dev mode until the first answer.** See "Daemon info until musigd reports it".
  - The trade network (burningman receivers) is read from the last answer on every use, so it follows a daemon
    restart on another network.
  - No blocker compares the daemon network with a network of the wallet or the settings, as neither exists yet.
  - Who decides: the developers of bisq-musig and bisq2.
- **The gate is evaluated on a few events only.** The triggers are those of rule 10 and a changed daemon answer. The
  activation date passing and a change of consent do not evaluate the gate. A node that runs across the activation date
  starts MuSig and the dispute agent services (and shows their tabs) only after a restart or the next trigger.
  - What removes it: a trigger from the consent step (ADR-0008 D5) and a timer for the date.
  - Who decides: the developers; whether the date is a start at restart or a live switch is question 5 of the decision record below.

- **Every trade in the store counts as open.** A trade that failed before its deposit was signed keeps MuSig in the
  wind-down until the user closes it.
  - Why it is not removed now: the gate counts every trade of the store (`MuSigService`, `getNumOpenTrades`). The
    persisted marker of a committed trade exists (`MuSigTrade.isCommitted`, the write-ahead marker of ADR-0009 R1),
    and a setup which ends before the commit point is aborted in musigd (`mu-sig-pending-setups.md` rule 8), but the
    count does not read the marker.
  - What removes it: a count of the committed trades only (ADR-0004 D3 and ADR-0008 D6), with a rule for an open
    setup which is not committed when the wind-down starts.
  - Who decides: the developers, with ADR-0004.
- **A restart ends the wind-down.** After a restart without availability the services do not start (rule 14), so the
  open trades wait until MuSig is available again.
  - What removes it: the daemon launcher of ADR-0009 D7, which starts the daemon and the trade service while a committed
    trade exists.
  - Who decides: the developers, with ADR-0009.
- **The test networks are one network for the gate.** `MusigdDaemonInfos` maps testnet3, testnet4 and signet to one
  test network, so in dev mode a signet daemon passes for a node set up for testnet. Outside dev mode every test
  network is refused (`NETWORK_NOT_MAINNET`), so this matters in dev mode only.
  - Why it is not removed now: the node has no configured test network to compare with (see the dev mode item above).
  - What removes it: the finer network of the GetInfo answer in `MuSigDaemonInfo`, compared with such a setting.
  - Who decides: the developers of bisq-musig and bisq2.

## Decision record: activation criteria and date

Status: Proposed (needs maintainer ratification). This record does not set a date. It lists what the maintainers decide.

Release criteria to enter BETA (ADR-0008 D5). All must hold:

1. ADR-0001 is ratified and its release gates are met, or the maintainers explicitly accept the fallback of its D6 (g),
   bounded by the BETA escrow.
2. ADR-0002 to ADR-0007 and ADR-0009 are accepted and implemented, with their own release gates met.
3. The executable invariants of ADR-0008 (INV-0008-01 to -08, -10 to -18) pass, and the arbitrator checks of
   `mu-sig-dispute-agents.md` are implemented.
4. The bisq2 copy of `rpc.proto` matches the shipped daemon.
5. A review of the money-moving paths by a reviewer other than the authors is on record, and a full regtest run of the
   sad paths (Warning, Redirect, Claim, Penalty, SwapTx, custom payout, and a halt during each) is on record.
6. The maintainers have ratified ADR-0008, decided its Open points 5 and 11, and set the activation date.
7. The BETA build's `MuSigProtocol.VERSION` differs from every version shipped in a dev mode release.
8. The daemon allows mainnet trades last, in the daemon release that meets criteria 1 to 7 and 9 to 13.
9. Open trades survive a restart: the daemon launcher of ADR-0009 D7 is called by the app, and the wind-down reads the
   committed marker of ADR-0004 D3, which exists (`MuSigTrade.isCommitted`), so a restart does not end the wind-down
   (see "Known limitations").
10. The MuSig dispute agent views mark every embedded chat message of a request as not verified, or the chat signs its
    messages, so that an agent can tell the lines of a trader from lines added in the trader's name. The chat signs its
    lines and the agents take only signed lines of the traders (`docs/specifications/chat/mu-sig-trade-chat-signature.md`,
    rule 12 of `mu-sig-dispute-agents.md`; Proposed, needs maintainer ratification). The criterion is met once the
    maintainers ratify that design. A signed line is an authentic line of its author, not proof that the peer received
    it, of its time, or of a complete chat (`mu-sig-trade-chat-signature.md`, "What the signature proves").
11. No open MuSig trade lacks one of its two contract signatures when MuSig leaves developer mode. A trade which lost them
    on an earlier developer mode build can request neither mediation nor arbitration, and its trader is not told
    (`mu-sig-dispute-agents.md`, Known limitations).
12. No taker can hold coins of the maker's wallet without an end. Without a release of the coins of an ended
    setup, a taker which sends message A and then nothing keeps the maker's coins reserved until the daemon restarts
    or aborts the setup at its `SETUP_TTL`, and a taker which sends message A and then a failure report can take the
    offer again at once and reserve more coins in each cycle (`mu-sig-pending-setups.md`, limitations). The two cases need different parts:
    - The report-and-retake cycle: musigd has a call which aborts a setup and releases its coins at once (bisq-musig
      `AbortTradeSetup`), and bisq2 makes that call when a setup ends before the commit point, for example on the taker's
      report. The abort at `SETUP_TTL` alone (ADR-0004 D5) does not bound the cycle: each reported setup would keep
      its coins for 24 h, and a cycle takes seconds.
    - The silent taker: the maker's setup which waits for message C ends (the setup expiry sweep,
      `mu-sig-pending-setups.md` rule 5), and its coins are released by that call, or musigd aborts the setup at
      `SETUP_TTL` (ADR-0004 D5).

    The pinned bisq-musig of this build (`musigd-client.md` rule 1) has both daemon parts: the call `AbortTradeSetup`, which aborts an uncommitted setup and unlocks its coins, and an abort at `SETUP_TTL` (24 h after the setup's `InitTrade` on the daemon's clock) and at a restart (`musigd-client.md` rule 1). bisq2 makes that call for every setup which ends before the commit point (`mu-sig-pending-setups.md` rule 8), so a setup which ends early, by a report of the taker for example, releases its coins at its end, and the sweep's end of a silent setup at `SETUP_TTL` releases them too.

    The bound of pending setups (`mu-sig-pending-setups.md` rule 4) holds per offer and taker profile only. Several
    offers of the maker, or several user profiles of the taker, which cost nothing, multiply the setups and so the
    reserved coins. The criterion is met only when all of the following hold:
    - bisq2 calls `AbortTradeSetup` for every setup of either role which ends `FAILED` before the commit point (no
      deposit signing marker, `step-failures.md` rule 2), whatever its failure value. The call is keyed on that state,
      not on a list of failure values. The ends include the setup expiry sweep and the expiry check of a kept step
      (`SETUP_EXPIRED`, `FEE_RATE_NOT_AGREED`, `INSUFFICIENT_FUNDS`), the end of a stored setup which lost its first
      step (`mu-sig-pending-setups.md` rule 7), a report of the peer, and every FAIL of the failure policy before the
      commit point (`step-failures.md` rules 4 and 5). Examples of the last are a refused or obsolete step, a local
      failure, and a daemon error with `NOT_APPLIED_PERMANENT`, which end with the failure of the error, often
      `UNKNOWN`.
    - The call also covers a setup which failed with the reason `SETUP_ABORTED` after its marker was written, as the
      reason tells that musigd did not commit its `SignDepositTx`. The state key above leaves that setup out, because
      the marker counts as committed.
    - A setup which musigd reported as ended (the reason `SETUP_ABORTED`, or the status `aborted` at a resume,
      `step-failures.md` rule 13) does not show that its coins are free. An abort whose write failed
      answers `SETUP_ABORTED` to later steps and keeps the coins until a repeated abort or a restart, and a coin whose
      unlock the wallet refused stays pending. The call is safe there: a repeated call completes an abort whose write
      failed, and every answer names the released coins and the coins which stay pending (`alreadyAborted` when the
      setup was aborted before). The change may skip the call for such a setup only where it shows that musigd released
      its coins.
    - The change which adds the call says how a setup which an earlier build ended gets its coins back.
    - A test against a real musigd shows that a setup which the Java sweep ended releases its coins.

    How each condition holds at this build:
    - Every setup of either role which ends `FAILED` or `FAILED_AT_PEER`: rule 8 keys the call on these states, not on failure values. The only own failure which it leaves out is `DEPOSIT_TIMED_OUT`, the failure of a committed trade whose deposit inputs musigd reclaimed; a report of the peer records the peer's failure, not the own one, so a peer cannot name that value to skip the call.
    - A setup with the marker: rule 8 asks `GetTradeStatus` first and calls for the status `setup` or `aborted`, which covers `SETUP_ABORTED` after the marker and an abort whose write failed in musigd. It skips a setup only when musigd reports it as committed (`live`, `degraded`), does not know it (`TRADE_NOT_FOUND`), or reports a state which this client cannot decide (`unloadable`, or a status unknown to bisq2, which includes a musigd without `GetTradeStatus`); for `unloadable` and a status unknown to bisq2, musigd's own abort at its `SETUP_TTL` and its restart end an uncommitted setup. This is narrower than the condition above for a setup which musigd reported as ended: if its status then reads `unloadable` or unknown, the call is skipped although musigd has not shown that it released the coins, and they stay locked until that abort or restart.
    - A setup which an earlier build ended: rule 8 asks for each stored failed trade at each start; one which the user closed before relies on musigd's own abort (rule 8, item 6).
    - The tests against two real musigd, in `MusigdTradeE2eTest`, show the daemon side of the call through the production client. Stage 17 ends a maker's setup after message A as the sweep does, a setup without the marker in the musigd status `setup`. The call unlocks its coins: the maker's locked balance returns to its value before the setup, musigd reports the setup as aborted, and a repeat answers `alreadyAborted`. Stage 18 asks for the abort of a maker's setup whose `SignDepositTx` committed: musigd refuses with `TRADE_COMMITTED` (reason 48), the maker's locked balance and the status `live` stay, and the release of a committed trade asks the status and makes no call.
    - Stage 23 of the same tests, run against an earlier musigd build of this branch (not necessarily the current pin), holds a maker's setup at the marker, as its musigd refuses a message C with a wrong partial signature, and starts the production `MuSigTradeService` with the stored trade, as a restart of the app does: the trade ends only once musigd reports the setup as aborted (`step-failures.md` rule 11a), the peer gets one report, and the coins of both traders are unlocked. The marker of the stage is written by the harness on its mocked trade service, with the write-ahead of message C (`step-failures.md` rule 24a), and the race itself (another call of the step which waits in musigd while the status is read) is covered by tests against the gRPC test daemon only.
    - The tests against a gRPC test daemon, in `MuSigTradeServiceTest` and `MuSigSetupReleaseTest`, cover when bisq2 makes the call: the state observer, the task in the lane of the trade, the executor of the release, the readiness of the daemon, the retries and the resume, the restart, and the marker path with the status `setup` or `aborted`. The traders of `MusigdTradeE2eTest` run on a mocked `MuSigTradeService`, as the stage harness has no persistence, network, offer or user services. So this part does not run against a real musigd, except for what the restart of stage 23 runs: the resume of a stored trade, the abort at the marker, the end of the trade and its release.

    So the conditions listed above hold at this build, as the author of the change reads them, apart from the skip of a setup in the status `unloadable` or unknown named under the setup with the marker; the maintainers ratify whether the criterion is met.

    What stays open: the end of a silent setup is a bound in time, not a bound of the locked coins. Each silent setup holds its coins for up to `SETUP_TTL` (24 h). Setups over several offers and taker profiles, which cost nothing, can together hold all half deposits of the maker's wallet for that time, and the maker funds check then refuses honest takers (`mu-sig-pending-setups.md`, limitations). The trade amount limits of BETA bound the coins of each setup, not the number of setups. The maintainers decide whether this time bound is enough for BETA. Also open are the bisq-musig items of the trade error states which this criterion does not need, such as the coins of a committed trade whose DepositTx never confirms, which musigd keeps until its deposit timeout reclaims them.
13. A trader who posts the own Warning Tx (`warning-path.md` rules 20 to 26) is not left with a Redirect without a
    return path: either the arbitration path which returns the Redirect funds to the traders is built, or the
    maintainers decide to keep the own Warning Tx button out of BETA. In this build the popup says that the return is
    not available, and one confirmed click can lead to a Redirect of the whole escrow to the Burningman receivers.
    No code checks this criterion: the button is offered in every phase, and the switch which ends developer mode
    only is `MuSigActivation.ACTIVATION_DATE`, whose javadoc names the criterion. Hiding the button would remove the
    trader's only exit when the peer stops answering, so whether to accept that freeze instead of the loss path is the
    maintainers' decision.
14. The buyer's payment step handles a ban of the seller's account data as a MuSig trade: its
    popup does not say that the trade was canceled, and a ban which arrives while the payment question is shown leads
    to that popup, not to the generic error handler. The ban match over the display string does not over-match short
    ban entries in a language dependent way, and it does not miss account data which the seller wrote in another form
    than the ban entry, for example with other spaces, punctuation or invisible characters. In this
    build the trade service refuses the payment on a match (`deposit-confirmation.md` rule 9), the desktop step shows
    the Bisq Easy popup text, and no code checks this criterion.
15. The seller is warned, or the release is refused, before a confirmation of the receipt after the last block at which the seller can release the key share safely (ADR-0002 D4). The hold of `trade-restrictions.md` rule 1a makes this a designed path: a halt, a minimum version or a ban of the buyer which lasts past that block, about 9 days after the DepositTx confirmed, keeps the buyer's message E until after it. A confirmation of the receipt then releases late, and the seller's Swap Tx races the buyer's Warning Tx, which can cost the seller the escrow. This build warns the seller and asks for an acknowledgement of a late release (`seller-release-cutoff.md`), which meets the criterion once the maintainers ratify that specification; no code of `MuSigActivation` checks it.

Criteria to move from BETA to GA: at least 8 weeks of BETA without unexplained loss or freeze of funds; every closure
path observed on mainnet or in a mainnet-parameter signet run; seller-side enforcement of the buyer limit and the trade
rate limit; the residuals of ADR-0001 accepted again at the GA escrow; a decision on watching while bisq2 is closed; and
the maintainers' ratification.

Questions for the maintainers:

1. The activation date (`MuSigActivation.ACTIVATION_DATE`) and the BETA values of ADR-0008 Open point 1.
2. The new date of milestone 2.2.0, which was due on 2026-11-01. The criteria above are not met yet, so 2.2.0 cannot
   activate MuSig outside dev mode. A 2.2.0 release can ship with this gate closed.
3. Whether the release phase BETA stays the shipped phase until then. It selects the BETA limits outside dev mode, but
   it does not activate MuSig without a date and consent.
4. Whether the renumbering of `MuSigContract` fields 6 to 8 against v2.1.13 (rule 20) stays, or the release numbers are
   restored and the new fields get new numbers.
5. Whether the activation date takes effect only at a restart, or the running node switches MuSig on at the date. The
   user can move the local clock forward. For trading, the consent and the mainnet criteria still apply. For the
   dispute agent services (rule 8) the date is the only criterion outside dev mode, so a role holder who moves the
   clock forward starts them before the date. The maintainers decide whether these services need more than the date,
   for example the arbitrator checks of criterion 3 as a condition for setting the date.
6. Whether field 11 is released under the 2.0.0 version change of fields 9 and 10 (rule 20), or gets its own change of
   `MuSigProtocol.VERSION`. Without its own change, branch builds from before and after field 11 fail with a parse or
   contract verification error instead of `PROTOCOL_VERSION_MISMATCH`.
7. Whether the BETA release publishes a minimum version for trading (rule 15, `trade-restrictions.md`) before the
   date, so that older nodes with other trade rules cannot take offers of the new version once it activates.
