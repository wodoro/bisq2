# Password protection

Status: Proposed (needs maintainer ratification)

This specification defines which passwords the desktop app knows, what each of them protects, and what none of them protects. It answers the scope question of bisq2#4136 ("Add password protection") for MuSig: password protection of funds is the wallet password of the MuSig daemon (`musigd`), and the app password stays off.

bisq2 was read at ca31a1d909 and the daemon at bisq-musig f423201. Each cite names its repository.

## Scope for the user

The app states the scope of the wallet password in one sentence:

"The wallet password protects your wallet, its seed words, every send and the daemon's trade records on this computer; Bisq cannot recover it; the seed words restore the wallet."

The sentence does not cover the trade data which bisq2 itself persists. That data includes the MuSig key shares in the trade store of the app. It was not audited for this specification, and the wallet password does not protect it. Its encryption is an open point of the MuSig design (item A1.10 of the MuSig maintainer review points; bisq-musig ADR-0004 D7 and ADR-0009 Open point 10).

Where the app shows the sentence, it shows three limits with it, as the sentence alone reads wider than it is (Known limits):

* the wallet password does not protect the trade data which Bisq keeps outside the wallet;
* the seed words do not restore the keys of open trades or of trade payouts which were not moved to the wallet;
* while the wallet is open, another program of the same user which can read the daemon's cookie can use the wallet for trades and read its balance and transactions without the password. "Every send" in the sentence means a send from the wallet screen.

Not built yet: no screen shows the sentence today; the screen which shows it follows these rules.

## The passwords

| Password | Who checks it | Protects | Does not protect |
|---|---|---|---|
| Wallet password | the daemon | the wallet database at rest, the export of the seed words (`GetSeedWords`), every send of the wallet service (`SendToAddress` and `AbandonTransaction` require it), the opening of the wallet, and the daemon's trade store through the seed (item 2) | the trade data which bisq2 persists (Scope for the user); the user identities of bisq2; the trade calls and the read calls while the wallet is open (Known limits) |
| App password | bisq2 | the user identity store of bisq2 only: the keys of the chat and offer identities | funds, the wallet, the seed words, trades |
| Tor control password | the Tor process | the control port of the Tor which the node starts (the node sets the password, the user enters none) and of an external Tor configured with `ControlPassword` | anything of the wallet or the app data; see [tor-startup.md](../network/tor-startup.md) |

1. The daemon encrypts the wallet database with a key derived from the wallet password (SQLCipher). Every wallet has a password; the daemon enforces the password rules: at least 8 characters, among them a lower case letter, an upper case letter, a digit and a character which is neither a letter nor a digit (bisq-musig `wallet/src/password.rs`; bisq2 `WalletPasswordValidation` checks the same rule before a call).
2. The daemon's trade store is keyed from the wallet seed, not from the password (bisq-musig `rpc/src/trade_store.rs:1-3`, ADR-0004 D2). The daemon reaches the seed only after the wallet is open, so every trade call fails with `STORE_LOCKED` until then. A password change therefore never makes the trade records unreadable and never re-keys the trade store, and once the wallet is open the store is open with no further check.
3. The app password encrypts the user identity store (`UserIdentityService.encryptDataStore`, bisq2 `user/src/main/java/bisq/user/identity/UserIdentityService.java:127`). The app does not offer it (invariant 2).
4. The Tor control password belongs to the network layer and is out of the scope of this specification. Its handling in logs is in [secrets-in-logs.md](secrets-in-logs.md).

## Invariants

1. The wallet password can be replaced and never removed. The daemon refuses a wallet without a password (`change_password`, bisq-musig `wallet/src/bmp_wallet.rs:1204-1207`: "a password can only be replaced, never removed").
2. The app does not offer the app password. Its tab in the user settings stays off in every MuSig release phase. Reason: it would be a second password with a narrower scope and no recovery, in front of an app whose wallet has its own unlock, and a user could take it for the protection of funds. If a later change offers it, its screen says that it does not protect the wallet. An installation which already encrypted its identity store still unlocks as before.
3. No password appears in a log line, an error message, a popup or a notification, of the app or of the daemon ([secrets-in-logs.md](secrets-in-logs.md)).
4. The daemon verifies the wallet password, not the app. The app checks only the form of a new password before it calls the daemon.

## Non-goals

* Removing the wallet password. The daemon refuses it by design (invariant 1).
* A lock button or an automatic lock after a time. The daemon has no lock call, so the app could only hide the wallet while the daemon keeps it open. A lock belongs to the daemon and is a question for general availability.
* A password prompt per trade step or before a take offer. The open wallet is the gate, and a send already requires the password. A prompt per trade step would delay the defensive reactions of the protocol, which must run within fixed windows (bisq-musig ADR-0002).
* Biometrics and second factors. The daemon verifies a password only.
* A password hint. Nothing can recover a lost password except the seed words, and a hint on the same computer weakens the password.

## Change of the wallet password

Not built yet: the app offers no change of the wallet password today, and a later change builds it to these rules.

The daemon checks the old password, then re-keys the wallet database and rotates the salt of the key derivation (`change_password`, bisq-musig `wallet/src/bmp_wallet.rs:1207`). It writes the new salt to a staged file before the re-key and renames it after, and the next load of the wallet completes a rename which a crash interrupted (`rekey` and its comment, bisq-musig `wallet/src/bmp_wallet.rs:1163-1198`). So a successful call leaves exactly one password in force, the new one. A failed call does not say which one is in force: when the rename fails and the undo of the re-key fails as well, the call returns an error, the running daemon still accepts the old password, and after the next load only the new password opens the wallet (rule 4). The test `change_password_replaces_the_password_in_one_step` in bisq-musig `wallet/src/lib.rs` covers the successful replacement only. The app follows these rules when it offers the change:

1. The change is offered only in the wallet state `OPEN` ([wallet-state.md](../wallet/wallet-state.md)).
2. The app drops the entered passwords from the screen model after a success and when the user leaves the screen.
3. The app tells the user that nothing changed only for an identified refusal or for an outcome which the daemon stated as not applied:
   * identified refusals: a wrong current password, an invalid request such as a new password which breaks the rules, a wallet which is not open, a daemon without the call, and a call which never left the app;
   * a daemon-stated not-applied outcome (ADR-0009 D3), also when the app maps its reason to an unavailable daemon, as it does for `STORE_LOCKED` and `SHUTTING_DOWN`.
4. Every other failure is an unknown outcome. This includes an unavailable daemon, a timeout and a daemon error when the daemon stated no outcome, and a stated `MAYBE_APPLIED`. Reason: a connection lost after the request reached the daemon gives the same reasons as a refusal before it. The app then says that one of the two passwords is in force and that the user keeps both until the next unlock. This is the rule of the send (wallet-state.md, Broadcast failure of a send) applied to the change.
5. The app makes no call to find out which password is in force. Two calls could answer it. `GetSeedWords` would send the seed words over the local channel only to test a password. `OpenOrCreateWallet` on an open wallet checks the password and returns no secret (bisq-musig `rpc/src/bmp_wallet_service.rs:563-571`), but on a daemon whose wallet is not open the same call opens the wallet, or creates a new one when the wallet directory holds none. Reason: after an unknown outcome the app cannot tell whether the daemon restarted and holds no open wallet, so the probe could change the wallet instead of testing a password. The next unlock answers the question with no side effect. Whether the app may probe through `OpenOrCreateWallet` while the state is `OPEN` is a choice for the maintainers.

## Known limits

* Bisq cannot recover a forgotten wallet password. Only the seed words restore the wallet, and the daemon restores only while no other wallet exists in its wallet directory. A user who forgot the password therefore moves the wallet directory aside by hand before the restore ([wallet-state.md](../wallet/wallet-state.md), Decisions of epic #5037, row 7). The user keeps that directory and does not delete it: it also holds the keys which trades imported for their payouts, which the seed words do not restore (the bullet on the seed words below). This matters most while trades are open or payouts were not moved to the wallet.
* The wallet password crosses the local gRPC channel to the daemon in plaintext, as stated in the Known limits of [wallet-state.md](../wallet/wallet-state.md#known-limits). So do the seed words of `GetSeedWords` and `RestoreWallet`.
* While the wallet is open, the daemon asks for no password again. A local process which can read the cookie of the daemon can call the trade service, whose calls sign and publish transactions that spend wallet funds, and the read calls of the wallet service (balance, addresses, transactions). The trade service has no password field (bisq-musig `rpc/src/main/proto/rpc.proto`). On an open wallet the calls which take the password are `GetSeedWords`, `SendToAddress`, `AbandonTransaction`, `ChangePassword` and `OpenOrCreateWallet`, which on an open wallet only checks the password (Change of the wallet password, rule 5). `RestoreWallet` takes a new password and is refused while a wallet exists. The cookie rules are rules 6 to 9 of [musigd-client.md](../trade/mu-sig/musigd-client.md).
* The daemon limits no password attempts: no attempt limit or delay was found in bisq-musig `rpc/src` and `wallet/src` at f423201. A local process which can read the cookie can therefore guess the wallet password online through the five calls above. Each guess costs one Argon2 key derivation while the call holds the wallet lock, so guessing also delays the other wallet calls. The password rules (The passwords, item 1: at least 8 characters of four kinds) are the only barrier. An attempt limit is a change of the daemon.
* The seed words restore the HD keys of the wallet only. They do not restore the keys which trades imported for their payouts, and they do not restore open trades ([wallet-ui-scope.md](../wallet/wallet-ui-scope.md), Q2; [wallet-state.md](../wallet/wallet-state.md), restore rule 5 and seed words backup rule 4).
* Whoever copies the wallet database and its salt file can guess the password offline; the Argon2 key derivation only slows the guessing. At bisq-musig f423201 the daemon creates its wallet directory owner-only (`create_wallet_dir`, `rpc/src/bmp_wallet_service.rs:1617`), and the wallet makes the directory 0700 and the files of its database 0600 when it opens them (`restrict_to_owner`, `wallet/src/persisted.rs:300-338`). The regtest run of `MusigdWalletE2eTest` asserts these modes and passed at bisq-musig 9678f94 and 7b3022b, later commits of the same branch which do not change them; no run at f423201 exists. At bisq-musig 14f58e0, which predates the change, the directory is `rwxr-xr-x` and the database and the salt file `rw-r--r--`, so the run fails there.
* The trade data which bisq2 persists is not protected by the wallet password (Scope for the user).
