# Activation of MuSig trading

Status: Proposed (needs maintainer ratification). Source: ADR-0008 D5 of bisq-musig `concept/decisions`, ADR-0009 D5
(daemon info).

This specification defines when MuSig trading runs on a node and which development shortcuts it allows. It also records
the open activation decision (PM-01) for the maintainers.

## Rules

1. One policy decides activation: MuSig is available only if all of the following hold.
   - The daemon (musigd) is known: it is reachable and reports its network.
   - The daemon supports this client's trade protocol version.
   - One of two branches holds:
     - Dev mode branch: dev mode is on, the daemon network is not mainnet, and the user switched MuSig on (the stored
       activation flag).
     - Release branch: dev mode is off, the release phase is BETA or GA, the activation date is set and reached, the
       daemon network is mainnet, and the user's consent for this phase is stored.
2. Every criterion fails closed. An unknown daemon, an unknown network, a missing date, a date in the future and a
   missing consent all make MuSig unavailable.
3. Dev mode with a mainnet daemon is never available, in every phase and at every date. Until musigd reports its
   network, this rule cannot trigger: dev mode assumes a regtest daemon (see "Daemon info until musigd reports it").
4. The stored activation flag counts only in dev mode. Consent counts only for the phase in which the user gave it:
   consent given in BETA does not count in GA.
5. The release phase and the activation date are constants of the release. Only a new release changes them. The date is
   compared with the local clock at each evaluation.
6. The dev shortcuts are allowed only in dev mode with a known daemon on a test network: a trade without mediator or
   arbitrator (on the taker and on the maker), test network addresses in wallet send, and the skip of the deposit
   confirmation. Without the dev shortcuts the trade view shows no skip button, and the trade service refuses the skip
   before it applies the confirmation event.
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
    - v2.1.13 has `priceSpec = 6` and `marketPrice = 7`. Before WP-16 this branch added `arbitrator = 6` and moved
      `priceSpec` to 7 and `marketPrice` to 8. A field number of the last release therefore has another type and
      meaning. This is acceptable only because no released node ever traded MuSig: MuSig runs in dev mode only, and
      the last release ships `MuSigProtocol.VERSION` 1.0.0, which this branch refuses. The maintainers decide whether
      this stays or the release numbers are restored (question 4 of PM-01).
    - Field 11 belongs to the same version change as fields 9 and 10 (ADR-0008 Consequences), which raised
      `MuSigProtocol.VERSION` from 1.0.0 to 2.0.0. Version 2.0.0 was never released, so it is not raised again for
      field 11 (question 6 of PM-01). Builds of this branch from before field 11 also use 2.0.0. Such a build and this one cannot trade with
      each other, and the failure is a parse or contract verification error, not `PROTOCOL_VERSION_MISMATCH`.
    - Dev mode trades and dispute cases stored by such a build cannot be read. The stores skip them, log the trade id at
      warn level, and the next write drops them. ADR-0008 does not migrate regtest dev trades. BETA criterion 7 makes
      the BETA version differ from every version of a dev mode release.
21. The setup messages B, C and D are checked against `MuSigProtocol.VERSION`. As the trade's pinned version must equal
    `MuSigProtocol.VERSION` (rule 19), this is the same check while the node supports one version. Later trade messages
    are not checked against the pinned version, and the daemon does not receive it (`InitTrade` of ADR-0009 D3). Both
    are needed once a node supports more than one version (ADR-0008 D5, INV-0008-14).

## Daemon info until musigd reports it

musigd has no call that reports its network and supported versions yet (`GetInfo`, ADR-0009 D5). Until it has, one
place stands in for the report:

- In dev mode the daemon is assumed to be the local regtest setup with this client's protocol version. This keeps the
  behavior of earlier builds. The gate therefore cannot see a dev mode node whose daemon runs on mainnet: such a node
  trusts the development keys and allows the dev shortcuts. Until `GetInfo` exists, only the mainnet gate of the daemon
  itself (ADR-0008 D5 criterion 8) keeps such a node from trading on mainnet.
- Outside dev mode the daemon is unknown. Rule 2 then keeps MuSig unavailable.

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
- **The daemon network is assumed.** See "Daemon info until musigd reports it". Rule 3 and the network criterion of
  the release branch cannot trigger from a real report yet, and "musigd reachable" is not checked in dev mode.
  - The criterion "the trade network matches the daemon network" holds only because both come from this one seam.
    It is derived, not checked: `TradeService` reads the trade network once, when it is constructed. Until a second
    network source exists, nothing in this change is evidence that the check works.
  - What removes it: `GetInfo` in musigd and in the bisq2 copy of `rpc.proto` (ADR-0009, bisq-musig WP-07). The seam
    `MuSigDaemonInfoProvider` must use it before the daemon allows mainnet trades (BETA criteria 4 and 8). The same
    change injects the provider into `MuSigTradeService` through its constructor, so that the service paths of rule 3
    can be tested with a mainnet or unknown daemon. It also gives `MuSigBurningmanSnapshotService` the network as a
    value that can change, and adds a blocker for a network mismatch once a wallet or settings network exists.
  - Who decides: the developers of bisq-musig and bisq2.
- **The gate is evaluated on a few events only.** The triggers are those of rule 10. The activation date passing, a
  new daemon report and a change of consent do not evaluate the gate. A node that runs across the activation date
  starts MuSig and the dispute agent services (and shows their tabs) only after a restart or the next trigger.
  - What removes it: a trigger from the daemon client on a new report (ADR-0009 D5), a trigger from the consent step
    (ADR-0008 D5), and a timer for the date.
  - Who decides: the developers; whether the date is a start at restart or a live switch is question 5 of PM-01.

- **Every trade in the store counts as open.** A trade that failed before its deposit was signed keeps MuSig in the
  wind-down until the user closes it.
  - Why it is not removed now: the node has no persisted marker of a committed trade (signed deposit) yet.
  - What removes it: the committed marker of ADR-0004 D3 and ADR-0008 D6; then only committed trades keep the
    wind-down, and setups that are not committed are aborted.
  - Who decides: the developers, with ADR-0004.
- **Outside the dev shortcuts no path confirms the DepositTx.** The trade service does not subscribe to the daemon's
  confirmation status yet, so the skip of rule 6 is the only source of the deposit confirmation event. Outside the dev
  shortcuts a trade therefore waits at the deposit confirmation.
  - Why it is not removed now: the chain observation belongs to ADR-0005.
  - What removes it: the daemon reports the DepositTx confirmation (ADR-0005), and the skip is removed. BETA criterion 2
    requires it.
  - Who decides: the developers, with ADR-0005.
- **A restart ends the wind-down.** After a restart without availability the services do not start (rule 14), so the
  open trades wait until MuSig is available again.
  - What removes it: the daemon launcher of ADR-0009 D7, which starts the daemon and the trade service while a committed
    trade exists.
  - Who decides: the developers, with ADR-0009.

## Decision record PM-01: activation criteria and date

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
8. The daemon allows mainnet trades last, in the daemon release that meets criteria 1 to 7 and 9.
9. Open trades survive a restart: the daemon launcher of ADR-0009 D7 and the committed marker of ADR-0004 D3 are
   implemented, so a restart does not end the wind-down (see "Known limitations").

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
