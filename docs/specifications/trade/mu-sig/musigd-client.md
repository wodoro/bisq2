# The bisq2 client of musigd

Status: Proposed (needs maintainer ratification). Source: ADR-0009 (daemon interface, D3 errors, D5 daemon info, D8
launcher) and ADR-0001 D3 (d) of bisq-musig `concept/decisions`.

This specification defines how bisq2 talks to its local MuSig daemon (musigd): which interface definitions it uses, how
it keeps them in step with musigd, and which fields it must carry between the traders.

## Interface definitions

1. bisq2 uses the musigd protos of one pinned bisq-musig commit. The pinned commit is `8cb2c8e191542ae3f5a78636362c91882426974e` (the head of the bisq-musig MuSig completion pull request, with the forced closures, the Redirect reserve, the Swap Tx sent when due and the deposit timeout, the disputes and custom payouts: `PreviewCustomPayoutTx`, `TradeStatus.customPayout`, the reserve shortfall of `INSUFFICIENT_FUNDS` and the reason `DEPOSIT_RECLAIMING`, the stored send outcome of a custom payout, so that `CustomPayoutStatus.sendState` reads after a daemon restart as before it, the setup abort, the proven password re-key and the send wait limit, and the 60 s limit of a new custom payout signature with the status `unsettled`). Its daemon reports API 1.1 (`apiMajor` 1, `apiMinor` 1) and has every call this client uses; so does a daemon which first reported API 1.1, whose protos are identical to those of the pinned commit. The check of rule 11 requires API 1.1 or a later 1.x, so it refuses the earlier bisq-musig builds, which report API 1.0. The rules for a daemon without a call, which answers it with `UNIMPLEMENTED` (the fallbacks of `docs/specifications/wallet/wallet-state.md`), stay for a later 1.x daemon which lacks one. No musigd is released, so API 1.1 is the baseline.

   The pinned commit changes no proto against the pin before it, `33ee8f82d22e31ead7e6b524b4aad89c3e7858ea`; it adds ADR summaries only. Against its own predecessor, `33ee8f8` changes proto comments only: internal tracking ids removed and comments reworded in `rpc.proto`, `daemon.proto` and the wallet proto, no message, field, number or reason. That earlier pin changed against its own predecessor:
   - in the protos: comments of `rpc.proto` and `daemon.proto` only, no message, field, number or reason. They state what a minor version means and what minor 1 adds (`GetInfoResponse`), the 60 s limit of a new signature of `SignCustomPayoutTx` from its arrival and the 50 s wait for the wallet or the trade store (`DAEMON_NOT_READY`), what an answer of `GetTradeStatus` without `customPayout` tells, the status value `unsettled` of `TradeStatus.status`, and that `unloadable` and `TRADE_QUARANTINED` also cover a row whose trade id cannot be read; the comments of the deposit timeout and of `AbortTradeSetup` are worded more exactly.
   - without a proto change: the daemon reports API minor 1 and has the behaviours of minor 1, on which rule 11 and `step-failures.md` rule 11c rely.

   The pin before it (the proven re-key and the send wait limit) changed against its predecessor:
   - in the protos: two comments of `bmp_wallet.proto`, no message, field or reason. The comment of `SendToAddress` states the wait limit below; the comment of `SubscribeWalletEvents` states that the stream ends with OK when a password change of unknown outcome closes the wallet, and that `sequence` keeps increasing across the close.
   - without a proto change, so that the sync test cannot notice them:
     - `ChangePassword` proves the new key on a fresh connection to the wallet file (`PRAGMA quick_check`) before it commits the new salt, because SQLCipher 4.5.3 reports a failed re-key as success. A key which does not prove undoes the change, or, when neither key proves, leaves both salt files and closes the wallet. Both fail with `STORE_FAILURE` (`MAYBE_APPLIED`). A closed wallet answers `WALLET_NOT_OPEN` to every call, `IsWalletReady` reports it as not open, and open event streams end, until `OpenOrCreateWallet` loads it with the password which the file is on (`password-protection.md`, Change of the wallet password). The daemon syncs the wallet directory around the salt rename, refuses a change while the staged salt of an earlier change is on disk (`ILLEGAL_STATE`), and lets a change wait for a send or a trade publish in flight.
     - `SendToAddress` waits at most 60 s from its arrival for the locks of other wallet operations. A send which has not recorded its payment by then never records it and fails with `UNAVAILABLE`, reason `DAEMON_NOT_READY`, outcome `NOT_APPLIED_RETRYABLE`.
     - The gRPC server sends an HTTP/2 keepalive every 10 s and closes a connection whose answer does not come within 10 s, which drops the handlers that wait on it. A call which waits for a lock behind a connection that went silent therefore ends, where before it could wait for the lock and then take effect.

   The pin which added `AbortTradeSetup` changed against its predecessor: in the protos the call `AbortTradeSetup` with its messages `AbortTradeSetupRequest` (`tradeId`) and `AbortTradeSetupResponse` (`alreadyAborted`, `releasedCoins`, `pendingCoins`), and the reason `TRADE_COMMITTED` (48, FAILED_PRECONDITION, permanent: the abort of a trade whose own `SignDepositTx` committed, which changes nothing), which bisq2 calls for a setup which ends before the commit point (rule 34) and reads as a daemon error; without a proto change, musigd aborts each setup which its own `SignDepositTx` has not committed 24 h after its `InitTrade` (`SETUP_TTL` on the daemon's wall clock, checked every 60 s), and at a restart, and unlocks the coins which the setup reserved at `GetNonceShares` (a setup row lists those coins, so a restart releases them also while another stored record does not load; start times are kept in memory only, so a restart aborts every setup at once; an older daemon released the coins of a setup only at a restart); every later step of an aborted setup is refused with `SETUP_ABORTED`, and so is `InitTrade` with its id, and a `SignDepositTx` which waited for the abort is refused before it signs; the daemon marks the setup aborted before it writes the abort, so after an abort whose write failed (`STORE_FAILURE`) the steps are refused too, while `GetTradeStatus` still reads `setup` and the coins stay reserved until a repeated abort, the next sweep after `SETUP_TTL` or a restart completes it, and the store refuses to turn an aborted row live; a coin which another trade's deposit, another setup or a queued tx spends is never unlocked by an abort, and while such a record cannot be read nothing is (the coins stay in `pendingCoins`, which the daemon retries at every sweep and at its next start).

   The pin which added `warningObligationsEnded` changed against its predecessor: in the protos the field `TradeStatus.warningObligationsEnded` (rule 33) and comments which state two refusals, a `CloseTradeRequest` that sets `swapTx` (bisq2 never sets it) and a `SendToAddress` payment that the node refused, which the daemon no longer records; without a proto change, a wallet whose stored seed words do not give its descriptors refuses every signing with a permanent `ILLEGAL_STATE`, where an older daemon answered `INTERNAL_ERROR` (Known limitations); `AbandonTransaction` of a tx that spends a coin which a trade holds is refused with `ILLEGAL_STATE` (bisq2 does not call `AbandonTransaction`); and with `--chain-watch` the daemon refuses a pruning Bitcoin Core node at start with exit code 78 (`MusigdLauncher` does not pass `--chain-watch`).

   The copies are:
   - `rpc.proto` (service `musigrpc.Musig`) is in the trade module.
   - `bmp_wallet.proto` (service `wallet.Wallet`) is `wallet.proto` of the wallet module.
   - `daemon.proto` (service `musigd.Daemon`, `ErrorDetail`) is in the wallet module.
   - `bmp_protocol.proto` (service `BmpProtocolService`, the rounds `Initialize` to `ExecuteRound5`) and the
     upstream `wallet.proto` (service `walletrpc.Wallet`, the older wallet API with `WalletBalance` and
     `NewAddress`) are not copied. bisq2 calls none of their RPCs, so the sync test does not cover them. A client of
     one of these services must copy its file under the same rules first. The bisq2 `wallet.proto` is the copy of
     `bmp_wallet.proto`, not of the upstream file with the same name.
2. A bisq2 copy may differ from the upstream file only by edits that are listed, with a reason, in the sync test
   (`MusigdProtoSyncTest`). The listed edits are:
   - `rpc.proto`: the bisq2 license header; the `java_package` and `java_multiple_files` options; and
     `reserved 1; reserved "swapTx";` in `SwapTxSignatureResponse` in place of the upstream comment for the removed
     field. v2.1.15 persists that message with field 1, so bisq2 keeps the number and the name reserved.
   - `wallet.proto`: one em dash in a comment is replaced, because bisq2 files are ASCII only.
   - `daemon.proto`: no edit.
3. The sync test removes the listed edits and compares the SHA-256 of each result with the hash of the upstream file at
   the pinned commit. It needs no network and no bisq-musig checkout. It fails when a copy changes without a new pin,
   when a listed edit is missing, or when a listed edit occurs more than once.
4. To move to a new musigd commit, a developer copies the upstream files, applies the listed edits, updates the commit
   and the hashes in the sync test, and adapts the bisq2 wrappers of every changed message in the same change. A new
   upstream field that bisq2 does not carry yet is recorded in the change description. The developer also compares
   the trade state names in the comment of `TradeStatus.state` with the names that bisq2 reads
   (`MuSigDaemonTradeStatus.WARNING_PATH_STATES`, `TradeClosed:Forced`, the prefix `TradeClosed`): a new state of
   the Warning path that is not in the list takes the normal path without an alert. The names are in the proto
   text, so a new name changes the upstream hash, and a move to that commit always passes through this step. The
   sync test proves only
   that each copy equals the pinned upstream text; it cannot notice that upstream moved on, so moving to a new commit
   stays a manual step. The developer also compares the
   constants of `MuSigRedirectReserve` (the multiplier 4, the minimum rate 12,500 and the cap 250,000 sat/kwu, the
   weights 444, 172 and 674, the bound 1 to 229 and the rounding up) with bisq-musig `fees.rs` (`reserve_amount`) of
   the new commit, and the vectors of `MuSigRedirectReserveTest` with its tests. These constants are not in a proto, so
   the sync test does not notice their change.
5. A copy must also stay compatible with the protos of the last bisq2 release (see `docs/dev/backward-compatibility.md`).
   When an upstream change would break that rule, bisq2 keeps a listed edit and reports the change to bisq-musig.

## Connection and authentication

6. bisq2 finds musigd through the cookie that musigd writes into its data directory. The data directory is
    `musigd/data` in the bisq2 app data directory, so the cookie is `<app data dir>/musigd/data/musigd.cookie`. No
    configuration selects another host or port; former `grpcServer` and wallet `host`/`port` keys are ignored, with
    one warning in the log that names the cookie path.
7. bisq2 reads the cookie only if it is a regular file and not a link. Where the file system has POSIX permissions,
    the file must belong to the user of the bisq2 process and must give no permission to group or others. bisq2 takes
    that user from the owner of a file it creates, not from the user name, which a wrapper or a container can set
    to another or an unknown user. On other
    file systems (Windows) musigd applies no owner-only mode, so bisq2 checks only the file type there.
8. The cookie must have exactly the keys `version`, `pid`, `port`, `instance-id` and `token`, each once, in the
    format of musigd: version 1, a positive pid, a port from 1 to 65535, 16 bytes of hex for the instance id and 32
    bytes of hex for the token. bisq2 refuses any other cookie and never logs its content.
9. bisq2 dials only `127.0.0.1` on the port of the cookie, and every call carries `authorization: Bearer <token>`.
    The channel is plaintext; this is acceptable only because it does not leave the host.
10. A call that musigd refuses as UNAUTHENTICATED, or that finds no daemon at the port (UNAVAILABLE without
    musigd's error detail), makes bisq2 read the cookie again for the next call, as a restarted daemon has a new
    port and token. Without a readable cookie bisq2 sends nothing, and the call fails as UNAVAILABLE.

11. On every connection bisq2 first calls `GetInfo` and sends nothing else on that connection until the daemon's
   instance id equals the cookie's, its API major version is 1 and its API minor version is at least 1. A daemon that
   fails the check gets no other call, and the next call reads the cookie again. Minor 1 stands for two behaviours
   which the schema does not show: `SignCustomPayoutTx` makes no new signature later than 60 s after the call arrived
   in musigd, and `GetTradeStatus` reports a trade whose stored row is in doubt as `unsettled` instead of `live`. The
   trade service takes a status without a payout as proof only because of them, so an older daemon is incompatible,
   as one of another major is (ADR-0009 D5, INV-0009-18); an update of musigd ends it. The GetInfo answer (network,
   protocol versions, readiness) is an activation criterion (`activation.md`).
   - The check is bound to the connection, not to the port. After a lost connection gRPC connects to the port
     again, and another local process may listen there by then. A call on a new connection therefore waits for a new
     check, so such a process gets GetInfo only and never a request with seed words, a password or a key share.
   - bisq2 identifies a connection by the attributes object that gRPC creates for it. A connection without
     attributes (`Attributes.EMPTY`, shared by all such connections) cannot be identified, so bisq2 sends nothing but
     GetInfo on it. A test on the production transport (Netty, loopback) shows that a new connection of the same
     channel is checked again.
   - A call waits for the check inside gRPC (as call credentials do). Starting a call never blocks the calling
     thread, so a call started on the UI thread or under a lock does not wait for the daemon.
   - Assumptions: another process cannot learn the instance id, because the cookie is owner-only and musigd refuses
     GetInfo without the token. Such a process does get the token of the ended daemon run in the GetInfo header; that
     token opens nothing. The check proves who answered on a connection; it is no cryptographic authentication of
     the daemon (the channel has no TLS).

## Launch (managed mode)

12. `MusigdLauncher` starts musigd with `--data-dir` (`musigd/data` in the app data directory, derived from the app data
   directory so that it always equals the directory of rule 6), `--port 0` (the daemon
   binds a free loopback port itself, so no port is allocated twice), and `--owner-pid` with the bisq2 process id, so
   that musigd exits once bisq2 has ended. Windows gets no `--owner-pid`, as musigd refuses it there (exit 78). Wallet
   directory, network, peers, Bitcoin Core RPC URL and log file are passed when configured.
   Status of this paragraph: Proposed (needs maintainer ratification). A wallet directory without a wallet peer on a
   network other than regtest (`--wallet-network`, regtest when it is not set, as in musigd) stops the launch before
   any start, with the reason `NO_WALLET_PEER` and a text which asks for a wallet peer. musigd refuses the same options
   with exit code 78 (bisq-musig `check_wallet_source`), as such a wallet never syncs: it shows no funds, and
   after a restore or a reload before its first sync it hands out no address and makes no payment. Regtest stays
   allowed without a peer, as musigd allows it for development.
13. The command line holds no secret. The Bitcoin Core RPC credentials reach musigd only as a file
   (`--bitcoin-rpc-credentials-file`), and bisq2 refuses an RPC URL with credentials before any start. Every path must be
   absolute and every other value must match a fixed form, so that no value can be read as an option.
14. musigd gets a reduced environment: only `PATH`, `HOME`, `USERPROFILE`, `SYSTEMROOT`, `TMPDIR`, `TEMP` and `TMP`
   (names compared without case). `RUST_LOG` and every other variable of bisq2 are dropped.
15. After the start bisq2 waits up to 30 s for a cookie whose `pid` is the started process. A cookie of an earlier run is
   ignored. A cookie which is not owner-only, or not a regular file, stops the launch. On every failure bisq2 stops the
   process.
16. bisq2 turns the exit codes of musigd into reasons with a message for the user: 0 stopped, 1 failed (a restart can
   help), 65 data format refused, 75 data directory in use, 78 configuration or usage error; any other code is reported
   with its number. Restarts with backoff and the alert of ADR-0009 D8 are not part of this client yet.
17. No code path calls `MusigdLauncher` yet, so bisq2 runs only against a daemon that the user started. Before the
   launcher gets a caller, three gaps must be closed, as each one exposes keys or credentials to a local process:
   - bisq2 runs the configured binary without checking it (ADR-0009 D7: hash of the shipped artifact);
   - bisq2 does not check that the `--bitcoin-rpc-credentials-file` is owner-only, as it does for the cookie;
   - on Windows musigd gets no `--owner-pid`, so it outlives bisq2 with the open wallet and the token, unless bisq2
     stops it through the authenticated channel on shutdown.
   A fourth point needs a decision when the RPC URL becomes a setting: bisq2 accepts an `http` URL to any host, and
   musigd then sends the Bitcoin Core RPC credentials in clear. Bitcoin Core offers no TLS on its RPC port, so
   requiring `https` would rule out a node on the local network without a TLS proxy. The setting must either accept
   `http` only for a loopback host or warn the user that the credentials cross the network in clear.

## Errors and retries

18. musigd puts a `google.rpc.Status` with one `musigd.ErrorDetail` into the `grpc-status-details-bin` trailer of
   every error (ADR-0009 D3). bisq2 decodes the two wrapper messages itself and reads the reason and the outcome.
19. The detail decides over the status code. A reason that bisq2 does not know is decided by its outcome. An outcome
   that bisq2 does not know is MAYBE_APPLIED.
20. Without a detail (statuses of the gRPC library or the transport, and daemons before ADR-0009):
   - UNAUTHENTICATED is NOT_APPLIED_RETRYABLE; the next call reads the cookie again.
   - UNIMPLEMENTED is NOT_APPLIED_PERMANENT.
   - A call that bisq2 never sent, because it found no readable cookie, is NOT_APPLIED_RETRYABLE.
   - Every other code is MAYBE_APPLIED for a call that changes state and NOT_APPLIED_RETRYABLE for a call that only
     reads.
   - A malformed detail counts as no detail. This never assumes less effect than the detail could state.
21. Wallet calls: only the reason WALLET_NOT_OPEN means that the wallet is not open. Any other FAILED_PRECONDITION
   reason, such as TX_ALREADY_CONFIRMED or INSUFFICIENT_FUNDS, is a refusal with the daemon's description
   (INV-0009-12). A send whose detail states MAYBE_APPLIED asks the user to check the transactions before a second
   send; a stated NOT_APPLIED outcome does not.
22. Where bisq2 retries today:
   - The wallet client does not retry a call. The periodic wallet poll repeats only reads. The wallet event stream
     (SubscribeWalletEvents) is opened again after it fails or ends, after 1 s doubling to 60 s, and at once when the
     wallet opens (`docs/specifications/wallet/wallet-state.md` rules 6 and 7); the stream changes nothing.
   - A failed trade step is kept, retried, reconciled with `GetTradeStatus` or fails the trade by the rules of
     `step-failures.md` (FSM rules R1 to R3). A failed step that fails the trade names the reason and the outcome in the
     trade error.
   - After a restart, bisq2 handles stored and queued trade events and mailbox messages again. That sends the
     identical request of a step a second time; musigd answers a completed step with its stored response, and
     refuses a changed one with CONFLICTING_REPLAY. The repeated request is identical only while its inputs are: the
     fee rates are the ones agreed in messages A and B, stored with the trade or read from the queued message B
     (`fee-rate-agreement.md` rules 6 and 7), never a live estimate.

## Fields carried between the traders

23. The seller's daemon returns `swapTxOutputsHash` (the BIP341 `sha_outputs` of the Swap Tx) in
   `PartialSignaturesMessage`. The seller sends it to the buyer in `PartialSignatures` field 7 together with the other
   partial signatures, and the buyer passes it unchanged to its own daemon. musigd refuses the seller's partial
   signatures without it. The buyer therefore refuses message C or D whose partial signatures lack the sighash or the
   outputs hash when it receives the message, before it calls its daemon or stores anything.
   - Reason: the buyer's daemon checks that the Swap Tx it pre-signs pays the outputs the seller's daemon computed
     (ADR-0001 D3 (d)).
   - The redacted form of `PartialSignatures` keeps the hash; it is no secret.
24. `SignSwapTx` returns no Swap Tx. The P2P `SwapTxSignature` carries only the seller's key share for the buyer's
   output; its field 1 (`swapTx`, released in v2.1.15) is reserved. A response without the key share cannot become a
   `SwapTxSignature`.
25. `CloseTrade` returns optional fields: the key share for the peer's output, the signed Swap Tx (the seller's forced
   close) and the signed Penalty Tx. A cooperative close that returns no key share for the peer fails before bisq2
   stores the response or sends message G. The seller refuses a message G whose key share is not a musigd `Scalar`
   (32 bytes, not zero, below the group order) when it reads the message, before it calls `CloseTrade`; the same
   check applies to the key share of message F.
25a. `CloseTrade` and `CustomCloseTrade` send their closing tx by the daemon broadcast retry contract (the comments in the
    pinned `rpc.proto`): with a chain engine musigd queues the tx and resubmits it at every block; without one it sends
    the tx once per call, so after an error whose outcome is unknown the client must call again with the same
    request. bisq2 meets it by the step rules: MAYBE_APPLIED is reconciled with `GetTradeStatus`, and a live trade,
    closed ones included, runs the kept step again with the request built from stored data
    (`step-failures.md` rules 11 and 12, `MuSigStepFailurePolicyTest`).
26. bisq2 does not set `CloseTradeRequest.penaltyTxFeeRate` yet, so musigd uses its default fee rate for the Penalty Tx.
   The Penalty Tx rate is not part of the fee rate agreement of `fee-rate-agreement.md`.

## Compatibility with released clients

27. A MuSig peer on v2.1.x sends no `swapTxOutputsHash`. A trade with such a seller fails when the buyer receives
    message C or D (rule 23). MuSig trades run only in dev mode, so no released user is affected.
28. This client and a v2.1.x client both use `MuSigProtocol.VERSION` 2.0.0, so the version checks of
    `activation.md` rules 18 and 19 let them trade with each other in dev mode. A v2.1.x seller then fails at
    message C or D (rule 27). A seller of this client sends message F without a Swap Tx (rule 24), and a v2.1.x buyer
    reads an empty Swap Tx there. Such a trade reaches message F after the fiat payment, so any failure of the v2.1.x
    buyer at that point comes late; this client does not check how a v2.1.x buyer handles it. Only the closed
    activation gate keeps such pairs off mainnet today. Activation criterion 7 of `activation.md` (a BETA version
    that differs from every version of a dev mode release) is what keeps them apart on mainnet; the new version must
    be one which musigd lists in `supportedProtocolVersions`, so the bump is coordinated with bisq-musig.
29. The channel, the cookie reader and the error decoding are in the package `bisq.wallet.musigd`, and the trade
    module depends on the wallet module for them. ADR-0009 D8 asks for a module of their own. The package depends on
    nothing else of the wallet module, so that it can move to its own module once the gate of this project runs the
    tests of a new module.

## Trade calls

30. Every call on the `musigrpc.Musig` service has a deadline of 60 s (`MusigdCallDeadlines`, ADR-0009 D3, INV-0009-17).
   A deadline that the caller sets is kept. The two streams which deliver until their owner cancels them,
   `SubscribeTradeChainStatus` and `SubscribeTxConfirmationStatus`, get no call deadline; their owner bounds the wait
   for the first message and cancels the stream when the trade no longer needs it.
31. `PublishDepositTx` is a server stream. bisq2 reads its first message or its terminal status, then cancels the
   stream, so an error of the broadcast reaches the handler before it commits (INV-0009-32). A stream that ends
   without a message fails as UNKNOWN without a detail, which rule 20 makes MAYBE_APPLIED.
32. A trade step calls musigd outside of the monitor of its trade and outside of the lane of its trade
   (`step-failures.md` rules 21 to 25); only the mediation handlers still call it under the monitor. A deadline that
   expires without a detail is MAYBE_APPLIED for a step that changes state (rule 20). No handler waits or loops for a
   retry under the monitor.
33. bisq2 reads `TradeStatus` (`GetTradeStatus`) into `MuSigDaemonTradeStatus`. Names are cut to 64 characters, and
   a status name that bisq2 does not know is `UNKNOWN`. `depositDeadline` and `swapDueTip` are uint32 heights, which
   protobuf hands to Java as a signed int, so bisq2 reads them as unsigned; 0 means none. `depositTimeout` is
   `RECLAIMED` only for that exact value; every other value, an unknown one included, is pending
   (`DepositTimeout.UNKNOWN`), as the proto asks. `warningObligationsEnded` is read as the daemon sends it; a daemon
   without the field (an older musigd) does not send it, and the absent field, like the
   status of a daemon without `GetTradeStatus`, reads false, the fail-closed value. The removal of the account data of
   a finished trade reads it (`MuSigAccountDataRedaction`, `closed-trades.md` rule 13g). State names that bisq2
   compares with are those of the pinned `rpc.proto` (`MuSigDaemonTradeStatusTest`): `TradeClosed:Forced`, the closed
   prefix `TradeClosed`, and the states of the Warning path (`step-failures.md` rule 13).
34. `AbortTradeSetup` asks musigd to end a setup which bisq2 gave up and to unlock the coins which the setup reserved (bisq-musig ADR-0004 D5 and D7). The reconciliation of a refused step at the marker also calls it, before the trade ended, to get musigd's word on the commit point: `step-failures.md` rule 11a says when, with which deadline and what its answer decides. The readings below are those of the release of an ended setup. musigd decides from its own record under the lock of the trade, and refuses a trade whose own `SignDepositTx` committed with `TRADE_COMMITTED`, which changes nothing; so a call never unlocks a coin of a committed trade, whatever bisq2 believes. bisq2 reads the answer:
    - OK without `pendingCoins`: the setup is aborted, now or before (`alreadyAborted`), and no coin of it stays locked. The release is done.
    - OK with `pendingCoins`: the setup is aborted, but the wallet refused an unlock, or a stored record which does not load holds coins back. musigd retries them itself; bisq2 calls again as below.
    - `TRADE_NOT_FOUND`: musigd never had the trade, so it reserved nothing for it. Final only once no call of bisq2 which can create the setup (`InitTrade` in the take offer step or the step of message A) is in flight, as such a call can create the setup after the abort.
    - `TRADE_COMMITTED`: musigd committed the trade's `SignDepositTx`. Nothing was aborted; the coins stay reserved for the trade until its DepositTx or a conflicting spend is final, and musigd's deposit timeout reclaims them (bisq-musig ADR-0005 D7). bisq2 logs it as an error and changes nothing of the trade (`mu-sig-pending-setups.md`, limitations, names when this can happen).
    - Any other error is decided by its outcome (rules 18 to 20, decoded as a call which changes state): `NOT_APPLIED_PERMANENT`, for example `TRADE_QUARANTINED`, `INVALID_REQUEST` or `UNIMPLEMENTED` of a daemon before the pinned commit, ends the release with a warning; `NOT_APPLIED_RETRYABLE` (for example `STORE_LOCKED`, `DAEMON_NOT_READY`, no readable cookie) and `MAYBE_APPLIED` (for example `STORE_FAILURE`, after which a repeat completes the abort, or a deadline) are called again.
    - bisq2 calls again after 1 s, doubling to 60 s, at most 10 calls in a row. After them, and while musigd is not ready for trades (rule 15 of `step-failures.md`), the release waits for the next resume of the trades (rule 14 of `step-failures.md`), which calls again with a new count. The setup expiry sweep, every 10 minutes (`mu-sig-pending-setups.md` rule 5), resumes a waiting release too while musigd is ready, so a daemon which stays up and refuses for a while is asked again within one interval of the sweep. A setup which musigd never releases on a call is still aborted by musigd itself at its `SETUP_TTL` or at its restart (rule 1).
    - bisq2 makes one call per trade at a time, on an executor of its own, so a daemon which does not answer holds no worker of the trade tasks (`step-failures.md` rule 21). A failed or refused call does not change the trade, its state or its failure. The answer's coins are counted in the log, not named; bisq2 decides nothing by them.
    - The trade service makes the call of the release for every setup which ends before the commit point; `mu-sig-pending-setups.md` rule 8 says when, and how a trade with the write-ahead marker asks `GetTradeStatus` first.

## Known limitations

- A stored trade whose peer data fails the structural peer data checks (`Secp256k1Encodings`) is skipped when the
  trade store is read: bisq2 logs the trade id at warn level and the next write of the store drops the trade. The
  checks follow the decoders of musigd (`rpc/src/pb/convert.rs` at the pinned commit) by reading the source; no test
  compares them with values that musigd itself produced. Only data that musigd would refuse is affected, so such a
  trade could not have reached the deposit with honest data. What removes the gap: golden vectors from musigd in the
  tests.
- bisq2 has no mock daemon. The former `MockMusigServer` answered with random bytes, which the structural peer data checks now
  refuse, and it had no cookie, token or `GetInfo`. Running the app needs a musigd built from bisq-musig. The tests
  against a real musigd (`MusigdTradeE2eTest`, `MusigdWalletE2eTest`) run daemons that write a cookie and check the
  token.
- A wallet that a bisq-musig build before 13c2921 (the standard BIP39 seed) created still loads and shows its
  balance, but musigd refuses each of its signings with a permanent `ILLEGAL_STATE` whose text names the cause and
  the remedy: create a new wallet and move the coins by hand (bisq-musig `concept/wallet-notes/pre-fix-seeds.md`,
  awaiting maintainer ratification). `IsWalletReady` reports such a wallet ready, so bisq2 learns of it only
  from the first refused signing, often in a trade step, which then takes the decision of `step-failures.md` rule 4
  for `NOT_APPLIED_PERMANENT`. bisq2 shows no hint of its own. What removes
  the gap: a daemon field that reports the mismatch in `IsWalletReadyResponse` or `GetSeedWordsResponse`, a proto
  change which the bisq-musig maintainers decide. An older musigd refused the same wallet as well, as
  `INTERNAL_ERROR` of unknown outcome.
