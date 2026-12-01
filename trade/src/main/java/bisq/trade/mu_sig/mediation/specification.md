## Specification for the MuSig trader mediation process

### Scope

This document describes the current mediation implementation from the perspective of a trader.

The current custom-payout behavior and the remaining completion contract are documented in the
[MuSig mediation specifications](../../../../../../../../docs/specs/trade/mu_sig/mediation/README.md).

Status: the MuSig completion work added the following rules under "Accepting or rejecting the mediation result". They
follow bisq-musig ADR-0006 and the fee rate agreement. They are Proposed (needs maintainer ratification), as in
`custom-payout-interface.md`:

* the agreed prepared tx fee rate of the trade in the `SignCustomPayoutTx` call
* the check before the call that the gross payouts and the escrow passed at setup add up to the contract pot
* the checks of the signing response: the transaction ID and the outputs of the PSBT's unsigned transaction, the fee
  split and the fee cap
* the check of a peer PSBT: its transaction ID is the one of the PSBT's unsigned transaction

In scope:

* selecting the mediator assigned to the trade
* requesting mediation
* receiving mediation state changes
* sending dispute case data
* responding to payment detail requests
* receiving, verifying, accepting, and rejecting mediation results

Out of scope:

* mediator-side case handling
* mediator payout calculation
* UI control behavior
* wallet payout transaction construction
* arbitration, except that a signed mediation result is later used as input for arbitration

---

### Terminology

* `MuSigMediationRequest` is the message used by a trader to request mediation.
* `MuSigMediationStateChangeMessage` is the mediator message that informs traders about mediation state changes.
* `MuSigMediationResult` is the mediator's proposed resolution for the trade.
* `MuSigCustomPayoutPsbtMessage` shares a trader's signed custom-payout PSBT with the peer and thereby communicates acceptance of the mediation result.
* `MuSigMediationResultRejectionMessage` communicates rejection of a specific mediation result to the peer.
* `MuSigDisputeCaseDataMessage` is the message sent by the non-requesting peer after mediation is opened.
* `MuSigDisputeCasePaymentDetailsRequest` is the mediator request for trader payment details.
* `MuSigDisputeCasePaymentDetailsResponse` is the trader response containing payment details.
* `requester` is the trader who requested mediation.
* `peer` is the other trader in the trade.
* `maker` and `taker` are the contract roles used for payment account payload hashes.
* `mediator` is the bonded role assigned in the MuSig contract.
* `tradeId` identifies the trade and mediation case.
* `contractHash` binds mediation results to the MuSig contract.
* `mediationResultSignature` is the mediator signature over the mediation result.

Requester/peer are message roles.

Maker/taker are contract roles.

The two role pairs must not be treated as equivalent.

---

### Dispute lifecycle

A trader-side MuSig dispute can be in one of these mediation states:

* `NO_DISPUTE`
* `MEDIATION_REQUESTED`
* `MEDIATION_OPEN`
* `MEDIATION_CLOSED`
* `MEDIATION_RE_OPENED`

Rules:

* A trader can request mediation only from `NO_DISPUTE`.
* Requesting mediation sets the local state to `MEDIATION_REQUESTED`.
* A mediator `OPEN` state change moves the trade to `MEDIATION_OPEN`.
* A mediator `CLOSED` state change moves the trade to `MEDIATION_CLOSED` only from `MEDIATION_OPEN` or `MEDIATION_RE_OPENED`.
* A mediator `RE_OPENED` state change moves the trade to `MEDIATION_RE_OPENED` only from `MEDIATION_CLOSED`.
* Mediation messages that arrive before the trade and channel are available are kept pending and processed later.
* Mediation messages that arrive before the trade is in the required local state are kept pending and processed later.
* Mediation state changes are ignored once the trade is in arbitration.
* A mediation result cannot be changed once stored.
* A mediation result signature cannot be changed once stored.

---

### Selecting a mediator

The mediator is selected deterministically from authorized bonded mediator roles.

Rules:

* The maker and taker cannot be selected as mediator.
* Selection uses the maker profile id, taker profile id, and offer id.
* The selected mediator profile must resolve to a known user profile.
* The trader mediation flow uses the mediator assigned in the MuSig contract.

---

### Requesting mediation

A trader can request mediation when the trade has a mediator and no dispute is open.

Rules:

* The requesting trader must not be banned.
* The trade contract must define a mediator.
* The current dispute state must be `NO_DISPUTE`.
* The MuSig open trade channel must exist.
* No `MuSigTradeState`, fully signed DepositTx, or DepositTx-confirmation prerequisite is currently checked when mediation
  is requested.
* The local dispute state is set to `MEDIATION_REQUESTED`.
* The trade is persisted before the mediation request is sent.
* The trade channel is marked as using the mediator as dispute agent.
* A mediation-requested trade log message is added to the channel.
* Chat messages from the trade channel are included in the mediation request according to the chat history pruning rules.
* A `MuSigMediationRequest` is sent confidentially to the mediator.

---

### Chat history pruning

Mediation messages can include trade chat history for dispute context.

Rules:

* Chat history is taken from the MuSig open trade channel.
* If the full chat history would make the message too large, the newest messages are kept and older messages are removed.
  The order in which the channel returns the messages does not change which messages are kept.
* The selection rules and limits are defined in `docs/specifications/support/dispute-chat-history-pruning.md`.

---

### Opening mediation

The mediator opens mediation by sending an `OPEN` state change message.

Rules:

* The message must reference an existing trade and channel.
* The trade contract must define a mediator.
* The sender must be the mediator from the trade contract.
* The sender must not be banned.
* Messages from other senders are ignored.
* If the trader requested mediation, `MEDIATION_REQUESTED` becomes `MEDIATION_OPEN`.
* If the peer requested mediation, `NO_DISPUTE` becomes `MEDIATION_OPEN`.
* Duplicate `OPEN` messages are ignored.
* The trade is persisted when the dispute state changes.
* The trade channel is updated to use the mediator as dispute agent.
* A mediation-opened trade log message is added to the channel.

---

### Dispute case data

The trader who did not request mediation sends `MuSigDisputeCaseDataMessage` after receiving the mediator's `OPEN` state change.

Purpose:

* report the trader's contract hash to the mediator
* provide the trader's chat history to the mediator
* allow the mediator to detect a contract hash mismatch

Rules:

* The message is sent only by the non-requesting peer.
* The message is sent confidentially to the mediator.
* The reported contract hash is calculated from the trader's local contract.
* Chat messages from the trade channel are included according to the chat history pruning rules.
* If no trade channel is found, the message is sent with an empty chat history.

---

### Payment details

The mediator can request payment details from both traders.

They are not shared with the mediator by default. They are exchanged only through an explicit request/response flow when the mediator needs them for the dispute case.

Rules for receiving requests:

* The message must reference an existing trade and channel.
* The sender must be the mediator from the trade contract.
* The sender must not be banned.
* Requests from other senders are ignored.
* Requests from banned senders are ignored.
* If the trade is already in arbitration, mediator requests are ignored.
* If the trade is not yet in a mediation state, the request is kept pending.

Rules for sending responses:

* The trader must have both maker and taker payment account payloads available.
* If payment account payloads are incomplete, no response is sent.
* The response contains the taker account payload and maker account payload.
* The response is sent confidentially to the mediator.

---

### Closing mediation

The mediator closes mediation by sending a `CLOSED` state change message.

Rules:

* The current dispute state must be `MEDIATION_OPEN` or `MEDIATION_RE_OPENED`.
* The message must contain a mediation result.
* The message must contain a mediation result signature.
* The mediation result contract hash must match the trade contract.
* The mediation result signature must verify against the mediator public key from the contract.
* Messages without a result or signature are ignored.
* Messages with an invalid result signature are ignored.
* If no mediation result is stored yet, the result and signature are stored.
* If a different result or signature is received after one is already stored, the changed result or signature is ignored.
* The dispute state is set to `MEDIATION_CLOSED`.
* The trade is persisted when the dispute state changes.
* The trade channel keeps the mediator as dispute agent.

---

### Accepting or rejecting the mediation result

After a signed mediation result is stored, each trader can accept or reject it if the result proposes a payout.

Rules for accepting:

* Acceptance is handled by the trade protocol as a `MediationResultAcceptedEvent`.
* The dispute must be `MEDIATION_CLOSED`, and the result and mediator signature must both be present.
* The mediator signature, contract binding, payout distribution, and mediator assigned in the contract are revalidated.
* The result must not be `NO_PAYOUT`, neither trader may have a stored rejection, and the local party must not already
  have custom-payout data.
* The local trade state must be `DEPOSIT_TX_CONFIRMED`, `BUYER_INITIATED_PAYMENT`, or
  `SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE`.
* The trade reaches `DEPOSIT_TX_CONFIRMED` only from the chain status of musigd
  (`docs/specifications/trade/mu-sig/deposit-confirmation.md`, rule 8).
* The handler calls `SignCustomPayoutTx` with the mediator's seller gross payout and the trade's agreed prepared tx fee
  rate (`MuSigTrade.getFeeRates()`; 2,500 sat/kwu for a trade set up before the agreement).
* Before the call, the gross payouts must add up to the contract pot, and so must the escrow passed at setup.
* The response must contain a non-empty PSBT of at most 4,096 bytes whose unsigned transaction has the returned
  transaction ID and pays the returned buyer and seller outputs. The seller must pay floor(fee / 2) and the buyer the
  rest, and the fee must be at most 5% of the pot (`docs/specs/trade/mu_sig/mediation/custom-payout-interface.md`).
* A successful response is stored before a `MuSigCustomPayoutPsbtMessage` is sent to the peer, and the trade transitions
  to `CUSTOM_PAYOUT_SIGNED`.
* There is no separate acceptance message or persisted acceptance Boolean.
* A valid peer custom-payout PSBT for the same mediation result is evidence that the peer accepted that result.

Rules for receiving a peer custom-payout PSBT:

* The message contains the mediation-result hash, the service-returned transaction ID, and the serialized partial PSBT.
* The sender must not be banned, and the trade ID, protocol version, sender, and receiver must match the local trade.
* The result must be present, signed, closed, not `NO_PAYOUT`, and match the message hash.
* The transaction ID must be the one of the PSBT's unsigned transaction, and the PSBT must contain between 1 and 4,096
  bytes.
* If a peer rejection was stored first, the PSBT is ignored; otherwise the first valid peer PSBT is persisted and cannot
  be replaced by conflicting data.
* If the local PSBT already exists, the peer transaction ID must match it. If the peer PSBT was stored first and local
  signing later returns a different transaction ID, the local PSBT is stored and sent after logging the mismatch. This
  does not establish which transaction ID is correct and must not trigger completion.
* Receiving the peer PSBT does not trigger local signing. If a matching local PSBT already exists, Java automatically
  triggers `CustomCloseTrade` after the peer message has been handled.

Rules for rejecting:

* A local rejection is handled as an internal `MediationResultRejectedEvent` trade-protocol transition.
* Local and peer rejection transitions become available once the fully signed DepositTx is known locally; unlike acceptance and signing, rejection does not require DepositTx confirmation.
* Rejection is stored once and sends a `MuSigMediationResultRejectionMessage` containing the mediation-result hash.
* An incoming rejection is handled as an internal trade-protocol message transition.
* A received rejection is applied only if its hash matches the stored mediation result.
* Custom-payout data and rejection are mutually exclusive for each trader.
* Once a peer rejection or peer custom-payout PSBT has been validated and stored, a later contradictory artifact is ignored.
* A rejection or custom-payout PSBT received before the signed mediation result is available is kept pending and replayed once it can be validated.
* If both artifacts were buffered before the mediation result made validation possible, their arrival order does not decide between them. The rejection is processed first as a fail-closed tie-breaker.
* A `NO_PAYOUT` result cannot be accepted or rejected through this flow.

Settlement messages waiting for a protocol or signed-result context are held in a per-trade buffer of `MuSigMediationCustomPayoutService`, bounded per trade and in the number of trades. That buffer lives only in the running process: a replay of such a message after a restart depends on the network delivery layer (`docs/specifications/network/startup-replay.md`). If the validation context exists but the current FSM state is too early, the message waits in the FSM event queue and is applied after a later state transition. The trade persists that queue (`queuedTradeMessages`, field 33 of the `Trade` message) and its processed event types (field 34), and the trade service applies the queued messages at startup and at the end of a trading restriction (rules 1, 3 and 4 of `docs/specifications/trade/queued-trade-messages.md`).

---

### Current custom-payout completion status

The normal production flow enters the non-final `CUSTOM_PAYOUT_SIGNED` state after local signing. A peer PSBT can be
stored before or after local acceptance. After either operation, Java checks whether both matching partial PSBTs are
available and emits the internal finalization event when they are.

The finalization event handler requires both PSBTs and matching claimed transaction IDs, calls `CustomCloseTrade`, checks
that the returned transaction is non-empty, stores the response in `MuSigCustomPayoutPartyData`, and transitions to the
final `CUSTOM_PAYOUT_CLOSED_TRADE` state. musigd sends the transaction in the same `CustomCloseTrade` call and, with a
chain engine, resubmits it at every block until a spend of the deposit payouts is final.

The acceptance (`SignCustomPayoutTx`) and the finalization (`CustomCloseTrade`) are daemon steps (`MuSigDaemonStep`): their calls run outside the monitor of the trade, and each call has a deadline (`MusigdCallDeadlines`). A failure follows the step-failure policy (`MuSigStepFailurePolicy`, `docs/specifications/trade/mu-sig/step-failures.md`). The trade is past the commit point, so a failure does not move it to `FAILED`: a retryable failure keeps the step for a retry, an outcome in doubt is reconciled with the daemon, a permanent refusal keeps the state and alerts the user, and a step which failed its checks is dropped (ADR-0009 R2 and R3).

After a restart the trade service resumes every open trade past the commit point, also while the wallet is not synced, and calls `MuSigProtocol.continueTrade`. Its `fireAutomaticStep` fires the finalization in `CUSTOM_PAYOUT_SIGNED` once both stored PSBTs are of the same transaction (`MuSigCustomPayoutEligibility.canFinalize`) and no trading restriction holds it back. A signature which musigd made and whose response the trade did not store, because of a restart or a state change during the call, shows in musigd's trade status; `fireAutomaticStep` then runs the acceptance again (`MuSigCustomPayoutEligibility.hasUnrecordedSignature`), and musigd answers the repeated request from its stored response (ADR-0006 D4). The start of the call is not persisted and the request is not stored: it is rebuilt from the stored mediation result and the agreed prepared tx fee rate, and musigd refuses a repeated request with other content (`CONFLICTING_REPLAY`, the residual of ADR-0009 D4 in `step-failures.md`).

---

### Reopened mediation

The mediator can reopen a closed mediation case.

Rules:

* A `RE_OPENED` state change is applied only from `MEDIATION_CLOSED`.
* If the trade is not yet closed, the message is kept pending.
* Duplicate `RE_OPENED` messages are ignored.
* The dispute state is set to `MEDIATION_RE_OPENED`.
* The trade is persisted when the dispute state changes.
* The trade channel is updated to use the mediator as dispute agent.

---

### Invariants

* A mediation request belongs to exactly one `tradeId`.
* A trader can request mediation only once from `NO_DISPUTE`.
* Only the contract mediator can send mediation state changes.
* The mediator must not be banned.
* The non-requesting peer sends dispute case data after mediation opens.
* Payment details are sent only after an explicit mediator request.
* A stored mediation result cannot be changed.
* A stored mediation result signature cannot be changed.
* A mediation result must verify against the mediator public key from the contract.
* Custom-payout signing and rejection require a stored mediation result.
* A trader's signed custom-payout PSBT is the durable record of that trader's acceptance.
* Custom-payout data and rejection are mutually exclusive for each trader.
* A buffered rejection takes precedence over a buffered peer PSBT when both wait for the mediation result.
* The current implementation must not be used to finalize a custom payout until the security-deposit mismatch and
  returned-payout validation gap are corrected.
* Mediation state changes do not override arbitration state.
