# Wallet state of the desktop app

Status: Proposed (needs maintainer ratification)

The desktop app uses the user wallet which the MuSig daemon (`musigd`) serves as the gRPC service `wallet.Wallet`. The wallet proto in bisq2 is a copy of the daemon's `bmp_wallet.proto`. This specification defines which state the app shows for this wallet, when the app may create a wallet, how it backs up the seed words, how it shows reserved funds and how it handles a failed broadcast.

## Inputs

* The wallet record: a flag which the app persists once it has created or opened a wallet on the daemon. The app sets it only after a successful `OpenOrCreateWallet`.
* `IsWalletReady`: the daemon reports `open` (the wallet is open) and `exists` (the wallet directory holds a wallet database, open or not). The call needs no password. The daemon leaves `exists` unset when it cannot check the directory. An older daemon reports neither field.
* A failing call: the error which a wallet call returns.

## States

| State | Meaning | What the user can do |
|---|---|---|
| `NOT_SET_UP` | No wallet exists for this installation | Run the setup wizard |
| `LOCKED` | A wallet exists and is not open | Enter the wallet password |
| `OPEN` | The wallet is open | Use the wallet screens |
| `UNAVAILABLE` | The daemon cannot be reached or does not serve the wallet | Retry |
| `MISSING` | The wallet record exists, but the daemon reports that its wallet directory holds no wallet | Fix the daemon's wallet directory, then retry |

## Rules

1. The app derives the state from `IsWalletReady` and the wallet record:
   * `open` is true: `OPEN`. This also holds while the wallet syncs, so `ready` is not used.
   * `open` is true and `exists` is false: `OPEN`, and the app warns on the wallet dashboard. The daemon reports this when the wallet database was removed from its wallet directory while the wallet is open. The open wallet keeps working until the daemon stops; afterwards the state becomes `MISSING` with a wallet record. The app does not show `MISSING` at once, because the open wallet may be the last way to back up the seed words or to move the funds.
   * `open` is false and `exists` is true: `LOCKED`, also without a wallet record. A wallet on the daemon which this installation did not record is opened with its existing password, not created again.
   * `open` is false and `exists` is false: `MISSING` with a wallet record, `NOT_SET_UP` without one.
   * `open` is false and `exists` is unset: `LOCKED` with a wallet record, `NOT_SET_UP` without one.
2. An older daemon reports neither field. Then the wallet record decides: without a record the state is `NOT_SET_UP`; with a record the app calls `GetBalance`, which needs an open wallet, and success means `OPEN`.
3. With a wallet record the app calls `OpenOrCreateWallet` only while the daemon reports `exists` true. On an empty wallet directory that call creates a new, empty wallet. The user would take it for the wallet which holds their funds and could send funds to it.
   * `exists` false: the app fails the open with the reason "wallet missing" and shows `MISSING`.
   * `exists` unset while `open` is set: the daemon cannot check its wallet directory, so the open could create a wallet as well. The app fails the open with the reason "wallet directory unchecked" and keeps the state.
   * An older daemon reports neither field. Then the app opens the wallet as before.
4. A failing probe:
   * Without a wallet record, the state is `NOT_SET_UP`.
   * With a wallet record, an unreachable daemon or a daemon without the wallet service gives `UNAVAILABLE`, and a wallet that is not open gives `LOCKED`. Any other error keeps the state, except that an installation with a wallet record never stays at `NOT_SET_UP`; it becomes `UNAVAILABLE`.
5. While MuSig is activated, the app polls. In `OPEN` it polls the balance and `IsWalletReady`, so a removed wallet database shows up as the warning of rule 1, and a restored one clears it. The warning follows the newest `IsWalletReady` answer; a late answer of an earlier call is ignored, and a failed call keeps the warning as it is. In `UNAVAILABLE` and `MISSING` it probes the state again, so a restarted daemon or a restored wallet directory shows up without a user action.

## Seed words backup

1. The app records a verified backup when the user completes the verify step: the user answers the questions about the positions of their seed words correctly. The app records it with the last correct answer, before it shows the success screen, so that closing the app on that screen keeps the record. The record is persisted with the wallet record.
2. The setup wizard is offered only while no wallet exists. The wallet settings therefore offer the backup at any time: the user enters the wallet password, the app shows the seed words which the daemon returns for that password, and then the verify step follows.
3. While no verified backup is recorded, the wallet dashboard reminds the user to back up the seed words.
4. The texts state only what holds today: the seed words back up the funds of the wallet, restore from seed words is not available in Bisq, and the user should not rely on the seed words alone for funds locked in an open trade. Whether the keys of a MuSig trade can be derived from the wallet seed is not specified yet; it depends on the key backup design of the MuSig protocol.
5. Cancelling, finishing or leaving the backup drops the entered password from the screen model. Leaving the step which shows the seed words drops its list of words, and leaving the verify step drops its questions and answers, which are seed words as well. An answer of the daemon which arrives after the step was left is ignored. The words are requested from the daemon again for every display. A Java string cannot be wiped, so "drops" means that the app no longer holds a reference; the memory is freed by the garbage collector.

## Reserved funds

1. The dashboard shows as reserved funds the `locked` amount of `GetBalance`: the outputs which the daemon reserved for trades.
2. The transaction list filter for reserved funds selects the transactions which own a UTXO that `ListUtxos` reports with `isLocked`.
3. The app does not yet link wallet transactions to trades. It therefore hides the "locked in trades" amount and filter instead of showing zero. A persisted "locked in trades" filter shows all transactions.

## Broadcast failure of a send

1. When a send fails because the broadcast failed, the daemon returns `INTERNAL` with the response metadata `x-broadcast-failed-txid`. The transaction then stays recorded in the wallet, and its inputs are spent from the wallet's view.
2. The app accepts the txid only as 64 lowercase hex characters. Any other value makes the error an ordinary daemon error.
3. With a valid txid, the app clears the send form and warns that a second send can pay twice. It refreshes the balance and the transactions, because the recorded transaction changes both. It logs the txid. It offers `RebroadcastTransaction` for the recorded transaction and refreshes the balance and the transactions after a successful rebroadcast.
4. A failed rebroadcast shows the error and offers the rebroadcast again.
5. The transaction list offers `RebroadcastTransaction` for every sent transaction without a confirmation. This is the way back to a recorded transaction after the user closed the popup of the send. The result is shown also when the user left the transaction list while the daemon worked. While a rebroadcast of a transaction runs, another click for the same transaction sends no second request.
6. The app does not offer `AbandonTransaction`: an abandoned transaction can still confirm.
7. A send can also fail without a known outcome. The app treats every failure of a send in this way, except the refusals it can identify: a wrong password, an invalid request, a locked wallet, a call which the daemon does not serve, a call which did not leave the app, and the failed broadcast of rule 1. The request may have reached the daemon before the failure, so the payment may be signed and broadcast. This includes an error with a description. The daemon reports a refused send, for example for insufficient funds, as `INTERNAL` with a description, and the gRPC client library reports some broken connections in the same way, so the app cannot tell the two apart. The daemon never sends `CANCELLED` or `UNKNOWN`; the gRPC client library sets them, so the app ignores their description. The app keeps the form, because most such failures happen before the request leaves, and asks the user to check the transaction list before sending again. After every send, failed or not, the app refreshes the balance and the transactions, so the list which the user checks is current.

## Known limits

* Rule 3 checks `exists` before the open. The daemon may lose the directory between the check and the open. Closing that gap needs an open call which never creates a wallet on the daemon side.
* Restore from seed words is not available: the daemon has no restore call yet.
* The app talks to the daemon over a plaintext gRPC channel without authentication. The app accepts only a loopback host, so the channel does not leave the machine, but any local process can call the wallet service, and the wallet password of the calls which need it crosses that channel in clear text. This must be resolved before a release (SR-23, ADR-0009); it needs an authenticated channel on both sides.
* The wallet record is a flag per installation. It is not bound to the identity of a wallet, for example a fingerprint of the wallet's public keys. If the daemon's wallet directory holds another wallet than the one the app set up, the app treats it as its wallet. The same holds for the seed backup record: it says that a backup of the wallet which was open at that time was verified. Binding both needs a wallet identifier from the daemon, which `bmp_wallet.proto` does not offer yet.
* `MISSING` has no way out inside the app. The user has to restore the daemon's wallet directory, or, to start over with a new wallet, remove the wallet record by deleting the app's store file `db/private/WalletStore` in the data directory while the app is stopped. A new wallet does not hold the funds of the lost one.
* The app needs a daemon which serves the wallet proto in this repository (bisq-musig ccb66f0, see the header of `wallet.proto`): `IsWalletReady` with `open` and `exists`, `RebroadcastTransaction`, `isLocked` on `ListUtxos`, and the `x-broadcast-failed-txid` metadata. With an older daemon, rule 2 decides the state and the rebroadcast fails with `UNIMPLEMENTED`. Such a daemon reports a failed broadcast as an error with a description and without the label of broadcast failure rule 1. The app then shows only the hint of rule 7: it keeps the form and does not offer the rebroadcast, so a user who ignores the hint and sends again can pay twice.
* The amounts of the dashboard do not add up. The available amount excludes the reserved outputs and the immature and untrusted pending amounts, while the total includes them, and the reserved amount can include pending and immature outputs as well. The dashboard shows no row for the pending and immature amounts yet.
* Whether the keys of an open MuSig trade can be recovered from the wallet seed is not specified (seed words backup rule 4).
