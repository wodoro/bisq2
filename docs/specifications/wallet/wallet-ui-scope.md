# Wallet UI scope

Status: Proposed (needs maintainer ratification)

This specification answers the three open design questions of the wallet UI epic bisq2#3445 and sorts the items of its wallet UI plan (comment of 2025-06-11) into what the app has, what another task owns, and what waits for a daemon field. The rules of the wallet screens are in [wallet-state.md](wallet-state.md). Its section [Decisions of epic #5037](wallet-state.md#decisions-of-epic-5037) answers the ten design decisions of the follow-up epic; this file links to its rows instead of restating them.

The answers describe what the code does. bisq2 was read at ca31a1d909, the daemon at bisq-musig f423201. Each cite names its repository: "bisq2" or "bisq-musig". Line numbers refer to these commits.

## Q1: wallet engine and chain source

The epic asked whether MuSig uses a BDK wallet or the earlier bitcoind and Electrum wallets of bisq2.

1. The wallet engine is BDK inside the daemon (`musigd`), with BIP39 seed words and BIP86 taproot keys ([Decisions of epic #5037](wallet-state.md#decisions-of-epic-5037), row 2). bisq2 holds no wallet of its own; it calls the daemon's `wallet.Wallet` gRPC service.
2. Three chain jobs use different sources. They must not be confused:
   * Wallet sync (balance, unspent outputs, transactions) runs over BIP157 and BIP158 compact block filters from the peers given with `--wallet-peer`. No network gate applies to it. Without a peer the wallet does not sync, and the calls which need no chain data still work (bisq-musig `rpc/src/bin/musigd.rs:88-89` option, `bmp_wallet` at `:502`; `sync_cbf` at bisq-musig `chain/src/lib.rs:189`).
   * The daemon broadcasts through the local Bitcoin Core node of `--bitcoin-rpc-url` (bisq-musig `rpc/src/bin/musigd.rs:67`). When the trade chain engine runs on compact filters, a transaction which the node does not take goes to the filter peers as well (`CoreThenPeersChainApi`).
   * The trade chain engine watches the deposits and resubmits trade transactions. It runs on Bitcoin Core RPC with `--chain-watch`. Without that option it runs on compact filters only on regtest, because `bip157` 0.6.3 keeps no headers on disk and would download every header and filter from genesis at each start (`chain_backend` and `genesis_sync_is_cheap`, bisq-musig `rpc/src/bin/musigd.rs:176-203`).
3. The daemon refuses trades on mainnet. It allows them on regtest, signet, testnet and testnet4 only (`trades_allowed_on`, bisq-musig `rpc/src/server.rs:909`).
4. The daemon has no Electrum chain source. The daemon builds its wallet with compact filters and Bitcoin Core only. The wallet crate keeps an Electrum-based in-memory wallet (`MemWallet`, bisq-musig `wallet/src/protocol_wallet_api.rs`) for tests and the protocol adaptor, and the daemon does not build it. Deviation: the last plan of a bisq2 maintainer (bisq2#1213, 2025-12-08) said that the first version would likely use an Electrum backend for chain data. A maintainer accepts or changes this deviation.
5. Unverified: whether the wallet's own filter sync downloads the headers from genesis again on each sync on mainnet. `sync_cbf` builds a new `bip157` client per call (bisq-musig `chain/src/lib.rs:194`), and the wallet scan starts at the wallet's checkpoint, but the header persistence of the wallet path was not traced. It is on the follow-up list as a check, not as a claim.

## Q2: HD wallet and key bag

The epic asked whether the user has one HD wallet or an HD wallet plus a key bag for the MuSig keys, which must not be HD keys.

1. Both exist inside the one daemon wallet. The user funds are the BIP86 HD keys of the 24 seed words ([Decisions of epic #5037](wallet-state.md#decisions-of-epic-5037), row 2).
2. The trade payout keys are imported single keys, not HD keys (`import_private_key`, bisq-musig `wallet/src/bmp_wallet.rs:549`). The seed words do not derive them. The seed only derives the database key of the imported keys (`IMPORTED_WALLETS_KEY_TAG`, bisq-musig `wallet/src/bmp_wallet.rs:223`).
3. A restore from the seed words therefore brings back the HD keys only, and `RestoreWalletResponse.importedKeysRestored` is false in every case (bisq-musig `rpc/src/main/proto/bmp_wallet.proto:265-270`). The warning of the app is restore rule 5 of [wallet-state.md](wallet-state.md).

## Q3: how the two wallets appear to the user

The daemon merges both into one wallet. The user never manages the imported keys.

1. `GetBalance` reports the HD balance plus the imported balance, split only by lock state (`full_balance`, bisq-musig `wallet/src/bmp_wallet.rs:944`).
2. `ListUtxos` and `ListTransactions` include the imported outputs (`list_utxos`, bisq-musig `wallet/src/bmp_wallet.rs:1017`; `list_transactions`, which sums over the HD wallet and every imported key, `:1063`). The wire `Utxo` has no field which marks an imported output (bisq-musig `rpc/src/main/proto/bmp_wallet.proto:326-335`, bisq2 `wallet/src/main/proto/wallet.proto:320-329`).
3. The daemon chooses the coins of a send. Unlocked, mature and confirmed imported coins which are worth more than their input costs at the fee rate become required inputs of the next send or deposit, largest first, up to a weight cap of 100 000 wu, before BDK's default selection adds more (`AlwaysSpendImportedFirst` and `required_with_imported`, bisq-musig `wallet/src/coin_selection.rs:16` and `:31`). An imported coin worth less than its input stays in the balance of rule 4, and no send picks it. Unconfirmed outputs on addresses which a trade holds are not spent. Trade funding with its own policy is an open item of the daemon (RW-09, bisq-musig `protocol/src/psbt.rs:47`). The text of that TODO is older than the code: it says that unconfirmed coins are not excluded, while trade funding takes confirmed coins only (`create_psbt`, bisq-musig `wallet/src/bmp_wallet.rs:1679-1687`).
4. So the user sees one balance, one coin list and one transaction list. This rests on reading the code: no end-to-end test imports a key yet. Reserved funds are the daemon's `locked` outputs (wallet-state.md, Reserved funds).

## Gap table of the wallet UI plan

Classes: present (nothing to do), owned elsewhere (another task or decision owns it), deferred (the daemon has no field for it). Paths below `w/` are in bisq2 `apps/desktop/desktop/src/main/java/bisq/desktop/main/content/wallet`.

| Plan item | Class | Evidence or missing field |
|---|---|---|
| Setup wizard: password, backup, verify, restore | present | `w/setup_wallet_wizard`, `w/RestoreWalletPopup.java` |
| Seed words backup later | present | `w/settings/WalletSettingsView.java` |
| Change of the wallet password | present | `w/settings/WalletSettingsView.java` (BU-29), to the rules of [password-protection.md](../security/password-protection.md), Change of the wallet password |
| Wallet details (xpub, derivation path) | deferred | no such field in `bmp_wallet.proto` |
| Overview: available, reserved, total, send and receive | present | `w/dashboard/WalletDashboardView.java` |
| Overview: locked in trades with a trade table | owned elsewhere | the daemon links no transaction to a trade (wallet-state.md, Reserved funds rule 3) |
| Send: address, amount, password | present | `w/send/WalletSendView.java` |
| Send: fee slider and estimate | owned elsewhere | `SendToAddressRequest.feeRatePerKwu` exists, but no fee estimate call; the rate source off regtest is open (BT-21, bisq-musig ADR-0003). A free fee field without a quote risks a too high fee. |
| Send: coin selection | deferred | no inputs field on `SendToAddressRequest`; the daemon spends imported coins first (Q3, rule 3) |
| Send: replace-by-fee default and setting | deferred | no flag on `SendToAddressRequest` |
| Send: label, amount switch, send all | deferred | no label, subtract-fee or drain call on the wire; the drain of the imported balance exists only in the daemon's wallet crate |
| Send: BIP21 paste, QR scan | owned elsewhere | UI only; the plan's author said it can come later |
| Receive: address, copy, QR code | present | `w/receive/address/WalletReceiveAddressView.java`, `w/receive/qrcode`. Under the address the screen says that a payment appears in the wallet after it has one confirmation, which usually takes about 10 minutes and sometimes longer (RW-26), because compact block filters do not show unconfirmed incoming payments (`wallet.proto`, comment of `SubscribeWalletEvents`) |
| Receive: label | present as a local note | `w/receive/address/AddressNoteInputBox.java`; not sent to the daemon |
| Receive: addresses with balance | present | address table of `w/dashboard/WalletDashboardView.java` |
| Transactions: date, type, amount, tx id, confirmations, filter | present | `w/txs/WalletTxsView.java`; no explorer link, no label column (no label on the wire) |
| Coin management tab | present | `w/coin_management/WalletCoinManagementView.java` (BU-06, after ca31a1d909): a read-only list of the coins from `ListUtxos` with address, output, amount, confirmations and status (Reserved for a coin which the daemon locked, Unconfirmed for another coin without a confirmation, else Available). A coin without a confirmation is not called Available, because the daemon's payment coin selection also leaves out unconfirmed outputs on addresses which a trade holds (rule 3); the wire `Utxo` has no spendable flag, so the app cannot tell those apart. The tab is labelled "Coins", as it offers no action on a coin, without selection, because no daemon call takes selected inputs (Q3, rule 3). An output without address shows "Non-standard output" in the muted text style. Long addresses and outputs are cut in the middle with the full text in a tooltip; the context menu of the selected row copies the full address or output, and "Copy address" is disabled for an output without address. A right click opens the menu; for the row selected with the arrow keys the view itself opens it on the context menu key or Shift+F10, independent of the platform's own context menu request, and Shortcut+C copies the output of the selected row, also on a Mac keyboard, which has neither key; the "Copy output" item shows the shortcut as text (Ctrl+C, or Cmd+C on macOS), not as a menu accelerator, which would act on the whole scene. The list refreshes at every block (wallet-state.md, rule 6) and then holds new rows; the row of the selected output stays selected, so an open menu keeps its row. While `getWalletSyncing` is true, a line above the list says that the list may be incomplete (Known limits), in the warning color (`bisq-text-yellow`) of the other wallet cautions, as the sync line of the password card. |
| Settings: replace-by-fee, recommended fee | deferred | see the send rows |
| Images of the setup wizard (bisq2#3746) | owned elsewhere | the image swap of a design hand-over; `WalletWizardImageAssetsTest` pins the sizes which the cards need |

## Known limits

* The wire `Utxo` does not mark imported outputs, so the app cannot show which coins are trade payouts.
* The daemon chooses the coins of each send, imported coins first; the user cannot choose.
* The app has no fee quote; a send uses the daemon's fixed default rate of 500 sat/kwu (2 sat/vB), which can be too low off regtest ([Decisions of epic #5037](wallet-state.md#decisions-of-epic-5037), row 5).
* The daemon stores no label; notes of the app stay local.
* A list of coins or transactions may be incomplete while the wallet syncs, for example during the scan after a restore (wallet-state.md rule 8).
* Mainnet is not supported for trades, and the trade chain engine on mainnet needs Bitcoin Core (Q1, rules 2 and 3).

## Follow-up list for the daemon owners

Each line names the missing field or call. None of these is built in the app before the daemon has it, because a screen without the field would be a mock.

* Coin control: an inputs field on `SendToAddressRequest`.
* Replace-by-fee: a flag on `SendToAddressRequest`.
* Label: a label on a send, kept by the daemon.
* Send all and amount switch: a subtract-fee flag or a drain call on the wire.
* Wallet details: xpub and derivation path.
* Fee: a fee estimate call.
* Imported coins: an `imported` field on `Utxo`.
* Locked in trades: a link from wallet transactions to trades.
* Check: whether the wallet's filter sync keeps its headers on mainnet (Q1, rule 5).
