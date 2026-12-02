# Mediated custom payout settlement for MuSig trades

## Status

This document describes the Java behavior for a mediated MuSig custom payout against musigd with the custom payout of
ADR-0006 (D1 to D5, amendments A1 to A6), which answers the questions of
[issue #4888](https://github.com/bisq-network/bisq2/issues/4888). The answers to the #4888 questions which ADR-0006 gives
are not ratified by the bisq2 maintainers yet: Proposed (needs maintainer ratification).

The Java implementation validates acceptance eligibility, previews the payout (`PreviewCustomPayoutTx`), signs it
(`SignCustomPayoutTx`), persists the local partial PSBT, exchanges result-bound PSBT and rejection messages, and enters
`CUSTOM_PAYOUT_SIGNED`. It can also persist a peer PSBT received before or after local acceptance. Once both PSBTs are
available with matching claimed transaction IDs, it finalizes in a step of its own (`CustomCloseTrade`): musigd verifies
the peer's signatures, stores and sends the transaction and closes its trade, and Java transitions to
`CUSTOM_PAYOUT_CLOSED_TRADE`. Both steps run their musigd calls outside of the monitor of the trade
(`docs/specifications/trade/mu-sig/step-failures.md` rules 22 to 25).

## Scope

This specification covers the flow after a mediator has produced a signed mediation result whose payout distribution
type is not `NO_PAYOUT`, including:

* prerequisites for calling `SignCustomPayoutTx`
* prerequisites for calling `CustomCloseTrade`
* P2P communication between the traders
* custom payout progress and persistence
* first-version retry, failure, and recovery behavior

It does not cover:

* mediator case investigation or payout calculation
* arbitration or non-cooperative recovery
* UI design

## Settlement model

The mediator authenticates a proposed payout split but does not sign a Bitcoin transaction. The custom payout remains
cooperative: both traders must accept the same signed result and sign the same transaction before it can be finalized.

The transaction spends both payout outputs of the fully signed DepositTx. Each output has a Taproot script-path policy
that requires one buyer signature and one seller signature. Each trader therefore creates a PSBT that partially signs
both inputs. Combining the two PSBTs supplies the two required signatures for each input.

The signatures commit to the complete unsigned transaction. A signature cannot be reused with a different payout,
fee, destination, or input set. Independently created PSBTs for the same transaction have the same transaction ID even
though their serialized PSBT bytes differ because they contain different signatures.

### Normal-flow message names

This specification refers to three existing messages from the normal cooperative close flow:

* message E is `PaymentInitiatedMessage_E`, sent from the buyer after initiating the fiat payment
* message F is `PaymentReceivedMessage_F`, sent from the seller after confirming receipt of the fiat payment
* message G is `CooperativeClosureMessage_G`, sent from the buyer while completing normal cooperative closure

## Eligibility and signing window

### Opening mediation

The current trader service checks that the contract has a mediator, the trade channel exists, and the dispute state is
`NO_DISPUTE`. The desktop currently exposes the mediation action for every non-final trade state. It therefore does not
yet enforce the intended prerequisite that the fully signed DepositTx exists and is known locally. DepositTx confirmation
is not required merely to open mediation.

A mediation result may be received and displayed before custom payout signing becomes available. The result does not
prove DepositTx confirmation and must not be used as a substitute for normal transaction observation.

### Results eligible for custom payout

The stored mediation result must be immutable, signed by the contract mediator, valid for the trade contract, and
allocate the full trade pot between buyer and seller.

The result and its mediator signature are write-once for the lifetime of the trade. Reopening mediation changes the
dispute state but does not permit replacing either value.

`NO_PAYOUT` is a valid mediator outcome, but it is not a cooperative custom payout proposal. For `NO_PAYOUT`, the client:

* offers neither `Accept` nor `Reject` for this flow
* records no trader custom payout decision
* creates and sends no partial PSBT
* calls neither custom payout RPC

### DepositTx confirmation prerequisite

Custom payout signing requires the normal transition for the DepositTx to
`MuSigTradeState.DEPOSIT_TX_CONFIRMED`. The daemon's chain status stream fires that event at the first confirmation
(`docs/specifications/trade/mu-sig/deposit-confirmation.md`); there is no development skip. Later eligible normal
states inherit the state transition; custom payout data does not duplicate a separate confirmation flag.

The desktop enables `Accept` using lightweight checks on UI-owned state, including the deposit-confirmed signing window.
An enabled button does not guarantee acceptance: the service performs full signing validation after the click and before
`SignCustomPayoutTx`. Missing prerequisites must not result in a persisted accepted-but-waiting decision.

### Java signing-state allowlist

Immediately before calling `SignCustomPayoutTx`, the local `MuSigTradeState` must be exactly one of:

* `DEPOSIT_TX_CONFIRMED`
* `BUYER_INITIATED_PAYMENT`
* `SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE`

The signing window therefore remains open before and after normal-flow message E, but closes at the local message F
boundary:

| Normal-flow point | May custom signing start? |
|---|---|
| Before the fully signed DepositTx is known locally | No |
| DepositTx known but not confirmed | No |
| `DEPOSIT_TX_CONFIRMED`, before message E | Yes |
| After message E and before message F | Yes |
| Seller starts the action that creates message F | No |
| Buyer starts processing message F | No |
| Message G or any final state | No |

This allowlist is an application-state guard. It does not prove that the DepositTx payout outputs remain unspent.

### Serialization with normal closure

Starting the signing step and crossing the local message F boundary are serialized on the same trade protocol monitor.
Acceptance, rejection, dispute updates, and custom finalization use that monitor too. The signing step checks its
prerequisites under the monitor, runs its musigd calls without it, and commits under the monitor only if the trade is
still in the state it started from; otherwise it discards the response and handles the event again from the new state
(`step-failures.md` rule 22). A response discarded so does not lose the signature: musigd answers the same request with
the same PSBT (D4).

* If message F starts first, custom payout signing must not start and the normal cooperative flow continues.
* If custom signing starts first, normal F processing waits for the signing outcome and must not invoke an incompatible
  normal-close RPC.

After custom signing succeeds, normal closure must not invoke an incompatible RPC. The current buyer protocol
context-checks and consumes a late message F without applying its normal close behavior. The seller protocol consumes a
local payment-receipt confirmation without changing state. No message G completion path is configured from
`CUSTOM_PAYOUT_SIGNED`.

## Trader decisions

### Acceptance

When `Accept` is available and selected, Java queues the action on the MuSig trade executor. The service rechecks the
prerequisites under the trade protocol monitor and submits a `MediationResultAcceptedEvent`. The synchronized FSM orders
that event against rejection and message F; if its transition is selected, the signing step runs at the end of the
service task. The step checks the prerequisites again (`MuSigCustomPayoutEligibility.canSign`), so that a step which runs
as a retry or after a restart follows the same rules, and then:

1. calls `PreviewCustomPayoutTx` with the request it will sign (ADR-0006 A1). The preview signs and stores nothing.
   Java checks the previewed outputs as it checks a signing response, and that the fee is what the outputs leave of the
   pot. A preview which the daemon refuses for good for the payout's values (outcome `NOT_APPLIED_PERMANENT` with
   `INVALID_REQUEST`, `PAYOUT_NOT_BUILDABLE` or `FEE_TOO_LOW`), or one that fails the checks, refuses the step: past the commit point the trade drops it, keeps its state, and keeps nothing that would sign later
   without the user (`step-failures.md` rules 6 and 6b). The single signature is not used up by a payout which would
   fail its checks. The trade never replaces a stored mediation result (ADR-0006 D2), so accepting the same result
   again gives the same refusal, and the trader's way on is the rejection with arbitration. A preview which may succeed
   later (the daemon or its chain backend is not ready, or the call failed in transport) keeps the step, which runs
   again with the same request. A permanent refusal for a reason of the trade itself (`ILLEGAL_STATE`,
   `TRADE_DEGRADED`, `TRADE_NOT_FOUND` and the like) keeps the step with the alert (`step-failures.md` rule 6b);
2. calls `SignCustomPayoutTx` with the same request, checks the response, and requires the transaction ID of the
   preview. A failure from here on is kept by the failure policy, as musigd may hold a signature.

A daemon which reports its signature already (`TradeStatus.customPayout`) skips the preview: the request only replays
the stored PSBT, which a preview could refuse after a change of the relay floor.

Acceptance has no independent persisted Boolean and no separate positive-acceptance P2P message. A successfully stored
local partial PSBT is the local positive artifact; the result-bound peer PSBT message is the positive artifact observed
by the other trader.

The trader does not wait for the peer to accept or come online before producing and sending a partial PSBT. Receiving a
peer PSBT also does not authorize local signing: the local trader must make their own decision and satisfy the local
signing gate.

### Rejection

A trader may reject a result whose payout distribution type is not `NO_PAYOUT` only before the local signing path has
been granted. Rejection is one-way, is bound to the exact result through its hash, creates no signature, and prevents a
later local custom payout signature. A kept acceptance, whose signing step waits for its retry after a refusal which
did not apply (retryable, or permanent with the alert), ends with the rejection: its daemon problem and its retry
timer are removed.

Once musigd holds the trader's custom payout signature it closes the trade only with that payout or on the Warning
path: its state `CustomPayoutSigned` refuses the Swap Tx (`SignSwapTx` is `ILLEGAL_STATE`) and the cooperative
close. So while musigd may hold the signature of the current result which the trade has not recorded
(`MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult`: the daemon status reports the custom payout
which the replay would sign, or the signing step is kept with an outcome in doubt, `RECONCILE`), the trade service
refuses a rejection (`MuSigCustomPayoutSignaturePendingException`, the screen says why) and runs the replay, which
records the signature. The reconciliation of a step in doubt (`step-failures.md` rules 11b and 11c) records a payout
which musigd reports, runs an acceptance which is still queued, and never signs anew without the user: it releases the
hold when the acceptance can never be signed any more, when musigd is in a state from which it signs no payout, when
it reports a payout which no replay can record (musigd keeps one custom payout signature per trade, so nothing is in
doubt), or when two status reads without a payout, at least 75 s apart, prove that no earlier signing call can still
sign. Then Accept and Reject are offered again. A failure of a rerun keeps the doubt, and an alert which replaces it
holds the rejection until the same reconciliation ends it; an alert while the status reports a payout which no replay
can record holds nothing. While trading is restricted, a rejection which this hold refuses is refused with the
restriction instead, as the reconciliation and the replay wait for its end. A daemon which does not know the trade, cannot load it or aborted it
ends the doubt with an alert instead, which keeps Accept hidden, so Reject is the exit. The rejection handler checks the
same under the monitor, as the status or a kept step can change between the two checks. The trade service returns
whether the rejection is stored (`rejectMediationResult` completes with `false` when the handler refused it), so the
screen shows the handler's refusal (`muSig.mediation.result.reject.refused`), and the arbitration request and the
notice that no arbitrator is available follow only a stored rejection. A stored rejection is final: when its
arbitration request fails after it, the future completes with `MuSigArbitrationRequestFailedException` and the screen
says that the suggestion is rejected and that the request failed (`muSig.mediation.result.reject.arbitrationRequestFailed`),
not that the rejection failed. The payout which the replay would sign has the result's payouts and the agreed prepared fee
rate of the trade (`TradeStatus.customPayout.feeRate`, the rate of the replay's request), with a fee within the bound
of that rate. musigd refuses a replay whose request differs from the signed one (`CONFLICTING_REPLAY`), so these do
not hold the rejection back, and rejecting (with arbitration where an arbitrator exists) is the trader's way on in
bisq2. It does not finish the trade: musigd in `CustomPayoutSigned` closes only with the signed payout or on the
Warning path, and bisq2 does not post a Warning Tx yet (`warning-path.md`), so such a trade waits for that step or for
support. The cases are:

* a daemon signature with other payouts or at another rate (the trade never replaces its stored mediation result, so
  it comes from other trade data, for example a restored data directory);
* any daemon signature of a trade whose stored fee rates are damaged, as every replay fails before its call;
* a replay which musigd refused as `CONFLICTING_REPLAY`, which is kept with the alert (`step-failures.md` rule 4) and
  can never record the signature. A kept replay with the alert for another reason still holds the rejection back, as
  it runs again at the next start. For the
same reason a seller's payment receipt confirmation is refused while the daemon status reports any custom payout or
the signing step is in doubt (`mayHoldSignature`). Residual: a signing response discarded after a state change during
the call, with a daemon status which does not show the signature yet, is not seen until the next status read.

If a peer has already supplied a contextually valid PSBT, a later peer rejection cannot revoke that released signature.
If a peer rejection was stored first, a later PSBT from that peer conflicts with the stored decision and cannot be used.

For messages that can be processed immediately, the first contextually valid decision artifact stored for the peer wins:

* an exact repeat is idempotent
* rejection followed by a PSBT keeps the rejection
* a PSBT followed by rejection keeps the PSBT
* conflicting data never replaces the first stored artifact

If both message types were held in the live-process settlement queue because their validation context was missing,
rejection is deliberately replayed before the PSBT regardless of arrival order.

This Java rule resolves application-level ordering only. A successful `CustomCloseTrade` response is still required
before Java treats both PSBTs as a completed custom payout.

## Current end-to-end flow

Alice and Bob below identify the first and second trader to accept; either may be buyer or seller.

```mermaid
sequenceDiagram
    participant M as Mediator
    participant AJ as Alice Java
    participant AS as Alice MuSig service
    participant BJ as Bob Java
    participant BS as Bob MuSig service

    M-->>AJ: Signed mediation result (type is not NO_PAYOUT)
    M-->>BJ: Same signed mediation result

    Note over AJ,BJ: Accept availability uses lightweight UI checks

    AJ->>AJ: Alice clicks Accept, then service fully validates and acquires signing path
    AJ->>AS: SignCustomPayoutTx
    AS-->>AJ: Alice partial PSBT and txId
    AJ->>AJ: Validate and store local result
    AJ-->>BJ: Result-bound Alice partial PSBT

    Note over BJ: Bob may have been offline and accepts later

    BJ->>BJ: Bob clicks Accept, then service fully validates and acquires signing path
    BJ->>BS: SignCustomPayoutTx
    BS-->>BJ: Bob partial PSBT and same txId
    BJ->>BJ: Validate and store local result
    BJ-->>AJ: Result-bound Bob partial PSBT

    Note over AJ,BJ: Both clients now retain local and peer partial PSBTs
    AJ->>AS: CustomCloseTrade with Bob partial PSBT
    AS-->>AJ: Final custom payout transaction
    AJ->>AJ: Store response and close trade
    BJ->>BS: CustomCloseTrade with Alice partial PSBT
    BS-->>BJ: Final custom payout transaction
    BJ->>BJ: Store response and close trade
```

Each client sends its locally created partial PSBT through a confidential mailbox message, so the traders do not have to
be online at the same time. Each client independently finalizes after it has both matching partial PSBTs.

## Payout and fee rules

The full trade pot is:

```text
totalPayoutAmount = tradeAmount
                  + buyerSecurityDeposit
                  + sellerSecurityDeposit
```

For a mediation result whose payout distribution type is not `NO_PAYOUT`:

```text
buyerGrossPayout + sellerGrossPayout = totalPayoutAmount
```

The mediation amounts are gross allocations before the custom payout mining fee. Both clients pass the exact mediator
`proposedSellerPayoutAmount` as `sellersPayoutAmountExcludingFee`; Java does not deduct a fee first. The request contains
no buyer gross payout field.

The handler passes the trade's agreed prepared tx fee rate (`MuSigTrade.getFeeRates().preparedTxFeeRate()`), which both
traders stored at the setup (`docs/specifications/trade/mu-sig/fee-rate-agreement.md` rule 6). A trade set up before the
agreement uses the constant `2,500 sat/kwu` (`10 sat/vB`) of `MuSigFeeRateProvider`, which its setup used.
A trade whose stored rates are damaged (one rate only, or a rate that is not positive) does not fall back to the constant: `getFeeRates()` throws, and the handler signs nothing (`fee-rate-agreement.md` rule 8).
If the clients use different fee rates, they construct different transactions and return different transaction IDs.
An incoming peer PSBT is rejected when a different local `txId` already exists. If the peer PSBT was stored first, a
different local signing response is stored but not sent (ADR-0006 D1): sending it would only give the peer a second
payout to choose from. The mismatch does not establish which transaction is correct, but it prevents finalization.

Despite their current `IncludingFee` names, `buyersPayoutAmountIncludingFee` and
`sellersPayoutAmountIncludingFee` are the actual transaction output amounts after fee deduction. Java does not deduct
another fee.

Before the request, Java requires that the gross payouts add up to the contract pot and that the escrow passed at setup
is the same pot (ADR-0006 D2). The request carries only the seller amount, so a shortfall would otherwise go to the
buyer. After the response, Java derives the transaction ID and both outputs from the PSBT's unsigned transaction and
checks the fee split (the seller pays floor(fee / 2)) and the fee bound. The fee bound is the smaller of 5% of the pot
and the fee of the largest custom payout at the requested fee rate: ceil(rate x 1182 / 1000), with 1182 wu the signed
weight of a payout to two P2TR outputs (`SIGNED_CUSTOM_PAYOUT_TX_WEIGHT` of musigd). The P2TR script is the longest of
the five output scripts which a deposit allows, so a correct daemon never exceeds the bound, and a fee above it is a
daemon defect: a preview above it refuses the step before anything is signed, and a signing response above it is not
stored or sent. The daemon status of a custom payout is matched to the mediation result with the rate at which the
daemon signed (`CustomPayoutStatus.feeRate`): it must be the agreed prepared rate, and the fee is checked against the
bound of that rate (see Rejection).
`MuSigCustomPayoutValidation` owns these rules; `custom-payout-interface.md` lists them. The setup escrow check is
an identity of `MuSigDepositParams` today and only guards a later change of that mapping, so the checks after the
response are the effective protection of the amounts. Java compares the mediator amounts without forming their sum, so
huge amounts are refused and cannot overflow.

To derive the outputs, `MuSigPsbtUnsignedTx` reads the unsigned transaction from the PSBT's global map. ADR-0006 D2
says that Java does not parse the PSBT, so this reader is a deviation from the ADR. Status of the deviation: Proposed
(needs maintainer ratification). The reader reads only the global unsigned transaction, and Java refuses a PSBT of
more than 4096 bytes before the reader runs. It checks each length against the remaining bytes before it reads, accepts only minimal CompactSize values and
an empty scriptSig, and refuses trailing bytes. musigd stays the authority for the rest of the PSBT.

Java deliberately leaves two checks to musigd: that the peer's PSBT pays the mediation result (Java binds the peer PSBT
only to its own stated transaction ID), and the verification of the peer's signatures when musigd combines the PSBTs.
The final `CustomCloseTrade` transaction must have the transaction ID of the trader's own PSBT (D5). The response
carries the signed transaction only, so Java derives its ID from the serialization without the witness
(`MuSigPsbtUnsignedTx.txIdOfTransaction`, BIP144). A transaction of another ID is not stored and the trade does not
close on it: the step fails after the daemon call, so the failure policy keeps it and alerts the user. Open: the exits
of D6.

Apart from that bound, Java does not reproduce service-side fee or script-specific dust calculations. If `SignCustomPayoutTx` returns an error,
Java stores no local PSBT and sends no peer PSBT message.

## PSBT exchange and current stopping point

After a successful `SignCustomPayoutTx` response, Java validates and stores the local result before sending the partial
PSBT in a dedicated confidential mailbox message. The message binds the signature to:

* the immutable mediation result through `mediationResultHash`
* the concrete unsigned transaction through the RPC-returned `txId`

A PSBT or rejection message of a trade which has no protocol yet waits in a buffer which is bounded as the pending
dispute messages are (`docs/specifications/support/mu-sig-dispute-agents.md` rule 9); one of a closed trade is dropped.
A peer PSBT may arrive before the local trader decides. Java may retain it after contextual validation, but it does not
trigger local signing. Once a local PSBT exists, Java requires a newly received peer transaction ID to match it. If the
peer value was stored first, a different local response is retained, not sent, and logged as a warning. The PSBT byte arrays are
not compared because they contain different signatures. When both claimed transaction IDs match, Java triggers
finalization.

The peer message is handled and persisted in the signing-window states and in `CUSTOM_PAYOUT_SIGNED`. A seller already in
`SELLER_CONFIRMED_PAYMENT_RECEIPT` consumes a late peer PSBT without storing it because normal closure has already been
selected locally (ADR-0006 D7). The drop is deliberate: the seller's daemon moved to `SellerReadyToRelease` in the
`SignSwapTx` call which released message F, and from then on it takes no new custom payout signature (ADR-0006 A2, which
allows one only in `Deposit` and `BuyerReadyToRelease`). A custom payout needs both signatures, so a late PSBT can never
be completed, and storing it would keep dead data. The converse holds too: a seller whose daemon signed a custom payout
releases no message F and sends no SwapTx. These are checks of the seller's own daemon, provided it keeps its state; a
modified daemon can skip them. The bisq-musig tests at 9678f94 and c6b980a which pin the mutual exclusion are
`a_custom_payout_is_signed_only_in_deposit_and_buyer_ready_to_release` (`rpc/src/protocol/trade_tests.rs`),
`a_seller_that_signed_a_custom_payout_releases_no_f_and_sends_no_swap_tx` (`rpc/src/protocol/trade_tests.rs`) and
`sign_swap_tx_releases_no_f_once_the_seller_signed_a_custom_payout` (`rpc/src/server.rs`). The forced closure when the
SwapTx beats a custom payout is pinned by `a_swap_tx_that_beats_a_custom_payout_closes_the_buyer_forced_with_its_key`
and, for a seller daemon restored from an older backup, by
`a_restored_sellers_due_swap_tx_beats_a_custom_payout_and_closes_the_buyer_forced` (both
`rpc/src/protocol/trade_tests.rs`). In bisq2, `MuSigProtocolTest` checks that the dropped PSBT starts no custom close and
sends nothing, that a PSBT stored before the receipt confirmation never starts the custom close, and that an acceptance
after the confirmation signs nothing.

Matching Java metadata is necessary but not sufficient for finalization. The peer-message handler validates and
persists the peer artifact but does not itself submit it to the MuSig service. The protocol fires the finalization step
itself (`MuSigProtocol.fireAutomaticStep`) in `CUSTOM_PAYOUT_SIGNED` once both matching PSBTs are present and no close
response is stored (`MuSigCustomPayoutEligibility.canFinalize`): on the commit of the own signature, after a peer PSBT,
and when the trade continues after a start or a retry. One finalization step waits or runs at a time.

The finalization handler calls `CustomCloseTrade` only when both the local and peer result-bound partial PSBTs are
available and their claimed transaction IDs match. Equality is only a Java pre-check; the MuSig service must still
validate the actual peer PSBT. Each client makes this call independently once its finalization prerequisites are satisfied.

## Completion boundary

The current Java state model contains a non-final `CUSTOM_PAYOUT_SIGNED` state and a final
`CUSTOM_PAYOUT_CLOSED_TRADE` state. Acceptance transitions into `CUSTOM_PAYOUT_SIGNED`. A configured finalization event
calls `CustomCloseTrade`, checks that the returned transaction has the transaction ID of the local PSBT, stores its
response in local party data,
and enters `CUSTOM_PAYOUT_CLOSED_TRADE`. Production code emits that event after either local signing or peer-PSBT
processing establishes readiness.

The interface contract defines finalization and broadcast as one `CustomCloseTrade` operation. musigd verifies the
peer's signatures, stores the signed transaction, queues and sends it, and closes its trade with the custom payout
(ADR-0006 A3); a repeated call answers the same transaction. A successful response does not mean confirmation. Java
persists the response, stops the buyer's close timeout and enters `CUSTOM_PAYOUT_CLOSED_TRADE` without waiting for
blockchain confirmation.

There is no final-transaction P2P notification. A trader who did not finalize, because the peer's PSBT never came or
because the peer finalized first, follows the daemon instead: musigd closes its trade `TradeClosed:Custom` once the
payout confirms, and the trade service moves the trade from `CUSTOM_PAYOUT_SIGNED` to `CUSTOM_PAYOUT_CLOSED_TRADE` at
the next chain snapshot or resume (`close-timeouts.md` rule 10). A buyer in `CUSTOM_PAYOUT_SIGNED` whose daemon closed
the trade Forced, as the seller's Swap Tx confirmed instead (the seller confirmed the receipt rather than signing),
moves to `BUYER_FORCE_CLOSED_TRADE`. No daemon error moves a trade in `CUSTOM_PAYOUT_SIGNED` to `FAILED`.

The conflict states of the daemon's status are outcomes, not faults, so they raise no alert at the resume:
`ConflictingCustomPayout` (an own Warning Tx lost to the payout, the trade closes Custom) and `ConflictingSwap` (the
buyer's payout lost to the seller's Swap Tx, the trade closes Forced).

Residual risk: a trade stops its chain watch in a final state, so a buyer in `CUSTOM_PAYOUT_CLOSED_TRADE` does not see a
later `ConflictingSwap`, for example after a reorganization which dropped the payout. musigd follows the chain and
imports the buyer's key, so the funds reach the wallet, but the closed trade shows the custom payout. What removes it:
a watch of a custom-closed trade until its payout is final. Who decides: the bisq2 developers.

## What the trader sees

The mediation banner of the open trade shows the signed custom payout in place of the mediation result
(`MuSigTradeStateController.customPayoutBannerText`). In `CUSTOM_PAYOUT_SIGNED` the text follows the send state of
the daemon's status: `SIGNED` (or no status yet) that the trader signed and the peer completes and publishes it,
`QUEUED` that it is complete and being sent, `SENT` that it is published, `REFUSED` that the node refused it and the
wallet sends it again, `BEATEN` that another spend of the deposit confirmed first and the payout can no longer confirm.
Only `SENT` says published; an unknown send state is read as `QUEUED`. In `CUSTOM_PAYOUT_CLOSED_TRADE` the text says
that the trade closed on it. Each names the payout txid, from the daemon's status or else
from the trade's own PSBT. A conflict state of the status replaces the text with the outcome: `ConflictingSwap` (the
buyer's payout lost to the seller's Swap Tx, the trade closed with the swap payout, whose share reaches the wallet once
it is final) or `ConflictingCustomPayout` (an own Warning Tx lost to the payout). Neither text names the Warning Tx,
which this version shows nowhere else. The texts are `muSig.trade.pending.customPayout.*`.

Before the signature the trade holds what became of the trader's acceptance in this run
(`MuSigTrade.customPayoutAcceptanceObservable`, not persisted): `SIGNING` from the acceptance until the step is applied
(also while it is kept for its retry), `REFUSED_FEE_TOO_LOW` when the daemon refused the agreed fee rate of the trade,
`REFUSED` for any other refusal of the step (a permanent daemon refusal or a failed check), and `NONE` once the step is
applied or the trader rejected the result. A second acceptance while one runs or is kept does nothing
(`MuSigProtocol.isMediationResultAcceptancePending`). Accept asks for a confirmation first, which states that the
signature cannot be taken back and names both payouts and the agreed fee rate in sat/vB
(`MuSigTradeStateController.acceptConfirmationText`). While the acceptance is signed or its step is kept (also one kept
before a restart, read from the daemon problem's step), the mediation banner adds that the wallet is signing and Accept
is disabled; Reject stays. A refusal adds why nothing was signed and what the trader can do: the result cannot be
changed (ADR-0006 D2), so the text of `REFUSED` points to the rejection with arbitration and not to a new result. The agreed fee rate cannot be changed (ADR-0006 D3), so a fee
refusal ends the cooperative path; arbitration and the timelocked exits remain.

## Failure and recovery behavior

The steps follow the failure policy of `docs/specifications/trade/mu-sig/step-failures.md` (ADR-0009 R1 to R3). The
trade is past the commit point, so no daemon error moves it to `FAILED`:

* a preview which the daemon refuses for good for the payout's values, or a failed check before the signature, drops the acceptance (see
  Acceptance); Accept stays available, but the same result gives the same refusal, so the screen points the user to
  the rejection with arbitration;
* a retryable error of `PreviewCustomPayoutTx`, `SignCustomPayoutTx` or `CustomCloseTrade` keeps the step and runs it again on the retry timer
  with the same request. `CHAIN_BACKEND_UNAVAILABLE` (no chain status or relay floor), `TX_NOT_YET_VALID` and
  `DEPOSIT_RECLAIMING` (the deposit inputs are being reclaimed, the DepositTx may still confirm) are retryable;
  `DEPOSIT_RECLAIMING` and `DEPOSIT_TIMED_OUT` are retried once per block interval (10 minutes). `DEPOSIT_TIMED_OUT`
  never fails the trade by itself; the trade status `RECLAIMED` decides (`deposit-confirmation.md` rule 13);
* an error whose outcome is in doubt is reconciled with the daemon's trade status before the next attempt; for the
  acceptance the hold of the rejection ends only on a daemon fact (`step-failures.md` rules 11b and 11c);
* a permanent refusal, or a response which fails the Java checks after the signature, keeps the state and alerts the
  user, who reports the trade to the mediator; the step runs again at the next start.

A signing step whose response was lost, by a restart between the response and the commit or by a state change during
the call, leaves musigd with a signature which the trade has not stored. The trade service reads the daemon's status at
the resume; `TradeStatus.customPayout` with no local PSBT fires the signing step again, which replays the stored PSBT
without a preview and without a user action (D4). Without that status a lost acceptance is not repeated by itself, as
the event queue does not store user events: the screen offers `Accept` again, for an acceptance in doubt once its
reconciliation released the record (`step-failures.md` rule 11c). The replay and the finalization run
without a user action, so a halt of trading or a raised minimum version holds them back as it holds back the user's
acceptance; the end of the restriction resumes the trade, which fires them then (`MuSigProtocol.fireAutomaticStep`).
A restriction which lasts longer than the warning lock of the DepositTx lets a peer whose node ignores it post the
Warning Tx and beat the agreed payout: the funds then usually go to the Burningman receivers by the Redirect Tx, and
to the peer by its Claim Tx when the honest node does not answer in time (known limitation in
`docs/specifications/trade/trade-restrictions.md`, which names each outcome).

After a local PSBT is created and sent, an offline or unresponsive peer leaves the trade in `CUSTOM_PAYOUT_SIGNED`. A
valid peer rejection received after local signing also leaves it there. Before local signing, a peer rejection prevents
custom signing but does not stop the normal trade FSM from continuing.

## Security requirements

* Do not request a wallet signature before all business and local-state prerequisites are satisfied.
* Use only the payout addresses fixed during trade setup; a mediation message must not introduce payout addresses.
* Bind every peer artifact to the exact immutable mediation result.
* Treat result hashes as untrusted metadata until the applicable validation succeeds. Derive the transaction ID of a
  peer PSBT from the PSBT instead of trusting the stated one.
* Apply a named maximum size before accepting or parsing a peer PSBT.
* Do not log raw PSBTs, signatures, derivation metadata, or transaction bytes at normal log levels.
* Treat the local gRPC endpoint as security-sensitive; localhost binding alone is not authorization.
* Never silently change payout amounts, fee rate, destinations, or transaction inputs after a signature may have been
  produced.

## Deferred decisions

The following are intentionally outside the first happy-path contract and require joint interface agreement before the
corresponding production behavior is implemented:

* the production fee estimate source (how both clients agree on the same rates is specified in
  [fee rate agreement](../../../../specifications/trade/mu-sig/fee-rate-agreement.md))
* authoritative live checking that the expected DepositTx outputs remain unspent
* durable handling of a peer message received before all validation context exists
* safe role-specific recovery after a trader has released a custom payout signature, including the current seller-side
  recovery gap
* chain observation of the Custom Payout Tx in bisq2 after `CUSTOM_PAYOUT_CLOSED_TRADE`: conflicting-spend detection,
  transaction eviction, and reorganization handling

For the DepositTx, the chain observation is no longer deferred. The trade reaches `DEPOSIT_TX_CONFIRMED` from the chain
status of the MuSig service. A conflicted deposit input and a reorganization back are handled as well (rules 5, 8 and 9
of [deposit confirmation](../../../../specifications/trade/mu-sig/deposit-confirmation.md)).

For the Custom Payout Tx, part of the last item exists. With a chain engine, musigd resubmits the queued transaction at
every block until a spend of the deposit payouts is final (`CustomCloseTrade` in `trade/src/main/proto/rpc.proto`). A
closed trade has no chain stream in bisq2. bisq2 reads a closure which musigd replaced only at start and on request
(`warning-path.md` rules 10 and 11).
