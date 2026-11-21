### Setup for musig trade protocol

Clone the Bisq MuSig project from https://github.com/bisq-network/bisq-musig, follow the instructions in rpc readme
file.

You need to run 2 instances for the 2 trade peers. Each bisq2 app finds its musigd through the cookie that musigd
writes into its data directory, `<app data dir>/musigd/data` (see
`docs/specifications/trade/mu-sig/musigd-client.md`). Start each musigd with that directory and a free port:

`cargo run --bin musigd -- --port 0 --data-dir <Alice's app data dir>/musigd/data --wallet-dir <dir> ...`
`cargo run --bin musigd -- --port 0 --data-dir <Bob's app data dir>/musigd/data --wallet-dir <dir> ...`

Start Bisq apps with distinct app names:

Alice:

```
-Dapplication.appName=bisq2_Alice
-Dapplication.network.supportedTransportTypes.2=CLEAR
-Dapplication.devMode=true
```

Bob:

```
-Dapplication.appName=bisq2_Bob
-Dapplication.network.supportedTransportTypes.2=CLEAR
-Dapplication.devMode=true
```

Create a sell Bitcoin offer (atm only one protocol pair is implemented).
Let the peer take that offer.
Wait for the first confirmation of the DepositTx. The trade goes on only when musigd reports that confirmation, and
there is no way to skip it, also not in dev mode (`docs/specifications/trade/mu-sig/deposit-confirmation.md` rules 8
and 11). musigd needs its chain watch for this. Without it, the trade view says that the wallet cannot watch the
blockchain (rule 6).
