# Trade restrictions of emergency alerts

A security manager can publish an emergency alert which restricts trading (Bisq Easy and MuSig). This specification
defines what a node does while such an alert exists.

## Terms

- A halt of trading is an emergency alert with `haltTrading`.
- A minimum version for trading is an emergency alert with `requireVersionForTrading` and a `minVersion`. The node
  uses the newest such alert.
- An alert applies to a node if its app type is the app type of the node, or `UNSPECIFIED`. The desktop app uses the
  app type `DESKTOP`. A mobile node and the api-app use `MOBILE_NODE`: the api-app is the trusted node of mobile
  clients and ships after the desktop app, so an alert for the desktop app does not stop it. A mobile client trades
  through its trusted node, so the alert of the app type of that node applies to its trades: `MOBILE_NODE` for the
  api-app, `DESKTOP` for a desktop app which serves mobile clients. Releases of the api-app up to 2.1.15 use
  `DESKTOP`.
- The version of a node is the version of Bisq 2 which it runs. A mobile node contains Bisq 2, and a mobile release
  can contain an earlier version than the current desktop release.

## Rules

1. While a halt of trading applies to the node, the node takes no offer, performs no trade action and processes no
   received trade message which moves a trade. A Bisq Easy node drops such a message. A MuSig node handles the trade
   messages of its trades by rule 1a.

   Rule 1a. Status: Proposed (needs maintainer ratification). A restricted MuSig node decides about a trade message
   of the peer under the lock of the protocol, each time the protocol would apply it: at its arrival, at each run of
   the event queue after a change of the state, for a deferred step, for a pending message and for a resume. So a
   restriction which begins or ends while the message waits for the trade decides at that moment. The node sorts the
   message into one of these classes:
   - Before the commit point of the trade (the deposit signing marker), the node drops a new message. The setup then
     ends by its expiry. A message which was queued before the restriction stays in the queue.
   - Store-only: the account data of the peer from the deposit confirmation on, the custom payout PSBT and the
     rejection of a mediation result, each in the states where its handler takes it. These handlers only store data:
     they call no daemon, move no state, apply no queued event and send no trade message; the two handlers of the
     account data post the usual trade log line to the chat of the trade, which reaches the peer (for the PSBT and the
     rejection see [Custom payout settlement](../../specs/trade/mu_sig/mediation/custom-payout-settlement.md)). The
     node applies such a message at once. The automatic step which the node fires after a settlement message without
     a restriction (the taker's publish of the DepositTx, the finalization of a custom payout) waits for the end of
     the restriction, which resumes the trade, as at a start under a restriction.
   - Report: the node drops a peer error report, also one in the event queue. Past the commit point a report only
     records the peer's error data and changes no state ([Peer error reports](mu-sig/peer-error-reports.md) rule 4),
     so the trade loses no step. The peer's error data of a report under a restriction is lost.
   - No handler: a message whose transition from the current state keeps the state and runs no handler (the seller's late custom payout PSBT in the state after its confirmation of the receipt, `SELLER_CONFIRMED_PAYMENT_RECEIPT`, which the seller drops; in the Warning states no transition takes this type, so it is held there). The state machine only takes such a message, with no daemon call and nothing sent, so the node applies it at once.
   - Held: every other message, and a message of a type which no class names. The node keeps the message in the
     persisted event queue of the trade, as for a message without a transition from the current state
     ([Queued trade messages](queued-trade-messages.md) rules 4a and 6: one per type, the first one stays). It calls
     no daemon and sends nothing for it. A new copy of a type whose step runs or waits is dropped, so the first one
     keeps its place and the record of its failure. A copy of a type which the trade already processed is dropped, also where a later state of the role has a transition for the type: for example a copy of F at a buyer which processed F and then followed the seller's Warning Tx. Without the restriction such a copy would run the handler of that transition. Nothing is lost, as the first message of the type already delivered its content. The node applies a held message when the restriction ends, with
     the build which runs then.

   A step of the node which started before the restriction began (its daemon call is under way) still completes, as a
   step of the user does. A restriction never discards a message of a committed trade other than a report and a copy of a processed type.

   Rule 1b. Status: Proposed (needs maintainer ratification). A restricted MuSig node refuses an action of the user: the take of an offer, the payment, the confirmation of the receipt, the acceptance of a mediation result and the start of the own Warning Tx. The trade service refuses the action when the user acts, and the user sees the reason. The step of an accepted action can then wait for the lock of the protocol, or for another step of the trade whose daemon call is under way, while a restriction begins. So the protocol reads the restriction again under its lock, right before the step starts. If a restriction holds then, the protocol refuses the step: it calls no daemon and sends nothing, and the user acts again after the end of the restriction. The trade shows the refusal of an acceptance as no signing in progress, and the refusal of an own Warning Tx as a refused request. The payment and the confirmation of the receipt keep the trade in its state. A rejection of the mediation result is not refused for a restriction, as it signs nothing, unless it is held anyway while musigd may hold the trader's custom payout signature: then the restriction is the reason the user sees, as only its end lets the app check or record that signature (`step-failures.md` rule 11b).
   - The same check holds back the automatic steps which the node fires only without a restriction: the take offer step which a restart lost, the replay of a custom payout signature which the trade did not store, and the finalization of a custom payout. The end of the restriction resumes the trade, which fires them again.
   - A refused take leaves the new trade of the taker before its commit point, so the setup expiry ends it ([Pending MuSig setups](mu-sig-pending-setups.md) rule 5).
   - A kept step (one which the record of a daemon problem names) stays in the event queue with its record, and the end of the restriction runs it, as a retry under a restriction does.
   - Not covered: the resubmission of an own Warning Tx which musigd already decided, which is chain work.

   Rule 1c. Status: Proposed (needs maintainer ratification). The open trade screen of the desktop shows what rules 1a and 1b mean for the trade, without a new network message and without a stored field:
   - Receiver: while a committed open trade holds a trade message of the peer in its event queue and the node is restricted (rules 1 and 2) or the peer is banned ([Queued trade messages](queued-trade-messages.md) rule 4b), a line above the steps says that a message of the peer can run only after the restriction has ended (a halt of trading, or a newer version required, with the advice to update; a held message which has no transition from the current state then still waits for the order of the protocol) and asks the user to tell the peer in the trade chat, so that the peer does not escalate meanwhile; or it says that a message of the peer waits until a ban of the peer by a moderator ends (`BannedUserService` accepts bans of the moderator role only), says that the two nodes exchange no trade messages while the ban lasts, so that the peer does not receive a payment report or a confirmation which the user makes meanwhile and a payout of the mediator cannot complete either (`TradeMessageSender` refuses a message of a banned sender and a message to a banned peer, which covers the custom payout PSBT of both traders), asks the user not to send a payment if they have not paid yet and not to confirm or accept anything in the trade while the ban lasts (the form for a held payment report, which only the seller sees, names no payment of the user), asks the user to request mediation and to follow the mediator, and says that the trade chat does not work in either direction while the ban lasts (the chat services drop the messages of a banned author and refuse a message to a banned peer), so that the user does not wait for an answer. The held ban line gives the same advice as the peer ban line below, with the same reasons and in the same states, as whether a message of the peer arrived before the ban does not change what a payment, a confirmation or an acceptance does under the ban (see the peer ban below for the Warning path). The protocol decides by the rule of its gate (rule 1a, [Queued trade messages](queued-trade-messages.md) rules 4a and 4b) under its monitor, and the screen only maps the cause and the held types to a text (`MuSigTradeService.findHeldPeerMessages`): a ban holds a message which has not started, so the kept step which the daemon problem record names and the message C or D of the write-ahead marker get no line for a ban; a restriction holds a message of the class HELD, so a message which only stores, or an error report which is dropped, gets none. The ban is named when both hold, as the message runs only when both have ended and the ban may not end. A held payment message (`PaymentInitiatedMessage_E`) is named as the buyer's report that it started the payment, as the seller's step below still says that the payment is to come; the line names no action to confirm the receipt, which belongs to the step of the next state, and its ban form asks not to confirm anything while the ban lasts. A message which only waits for the order of the protocol, without a restriction or a ban, gets no line. A hold changes no state and the event queue has no observable, so the screen reads the cause at each state change and every 2 seconds while the trade is shown.
   - Sender: the sender cannot see a restriction of the peer. The buyer's wait after its payment (`BUYER_INITIATED_PAYMENT`), where a held payment message at a restricted seller leaves the buyer waiting, and the seller's wait for the payment in `DEPOSIT_TX_CONFIRMED` with the buyer's account data, where a restricted buyer cannot start the payment (rule 1) and the seller's own Warning Tx is offered, name the cause which the app cannot see once the max. trade period has passed: an alert of the security manager which requires a newer version than the peer runs. A ban of the user's own profile is not such a cause, as the app reads it (see the own ban below). A halt of trading is named as visible on the user's own screen too, so that a peer cannot use an invisible alert as an excuse for one. The line asks to ask the peer in the trade chat and to request mediation before the own Warning Tx ([Warning path](mu-sig/warning-path.md) rules 25 and 26). The buyer's wait for the seller's account data and the seller's wait for the buyer's data (deposit-confirmation.md rule 9) already order mediation before the own Warning Tx and need no cause line. While the receiver line names a held message of the peer, or the own ban line shows, the wait hides its cause line: the app then knows the cause, and the line would point to an unseen cause at the peer and to the own Warning Tx while, for example, the buyer's payment report waits in the seller's own app. A restriction of the own node alone does not hide it, as the line itself says that a halt shows on the user's screen, and its order of mediation before the own Warning Tx still holds.
   - Own ban: while a moderator bans the profile with which the user trades the open trade (`MuSigTradeService.isMyProfileBanned`, read from the trade identity as `MuSigTradeDisputeService.requestMediation` reads it), a warning line above the steps says so, in every state of the open trade. The node of a banned profile sends no trade message (`TradeMessageSender` refuses a banned sender), the chat services drop its chat messages, and the dispute service refuses its mediation request; the node of the peer does the same for messages of a banned sender (queued-trade-messages.md rule 4b). So the line says that the app sends no message of the trade to the peer and that the trade chat and the mediation request do not work from this profile. It asks the user not to send a payment if they have not paid yet, as one text serves the buyer before and after the payment and the seller, and not to confirm or accept anything in the trade while the ban lasts, as the peer would not receive the payment report or the confirmation: a payment confirmation or a confirmation of the receipt would move the own trade while the message is lost, and an acceptance of a mediation result signs a payout whose PSBT the node does not send. A payment which the buyer sends outside of Bisq still reaches the peer; only its report does not, so the line does not say that the payment is lost. It asks to contact Bisq support outside of this profile, as the support chat refuses messages of a banned author too. The node of the peer sends nothing to a banned profile either (`TradeMessageSender` refuses a banned receiver, the chat service a banned peer), so the peer always seems silent to the banned user, also while the peer is online and waits for the ban to end; silence of the peer is therefore no criterion for the own Warning Tx. The line says that the app cannot show whether the peer still answers and asks not to publish the own Warning Tx before the user has contacted Bisq support, with the worst case of rule 25 of [Warning path](mu-sig/warning-path.md): the peer can answer with the Redirect Tx, and no arbitration path returns these funds in this build. The own ban line replaces the receiver line, whose advice (the trade chat, mediation) a banned profile cannot follow, and the waits hide their cause lines. The screen reads the own ban with the receiver line, at each state change and every 2 seconds, as the ban set has no observable for one profile. The other controls and texts of the screen follow the line. The "Request mediation" button is disabled while the ban lasts, as the node refuses the request; the line explains it, as a disabled button shows no tooltip, and the accessible help of the button names the ban for a screen reader. The item which sends a failed mediation request again is hidden while the ban lasts, and the banner of the failed request does not offer it. `ResendMessageService`, which also sends a failed request again by itself (up to twice, 15 seconds after a failure, and once the node runs again after a start), sends no message of a banned sender or to a banned receiver ([Confidential messages](../network/confidential-messages.md) rule 6, Proposed), so it does not send the request either while the ban lasts. The mediator also ignores the mediation request of a banned requester (`MuSigMediatorService.verifyMediationRequest`). The own Warning Tx keeps its button and its rules ([Warning path](mu-sig/warning-path.md) rules 20 to 26): a banned profile can still publish it, as the step needs no message to the peer and `MuSigTradeService.publishOwnWarningTx` has no ban check. Its box no longer names the trade chat or mediation as the step before it (the forms before the deposit or the network of musigd is known, the form before the lock ends and the form with the enabled button). The box and its confirmation popup, which covers the line, say that mediation cannot come first and that the app cannot show whether the peer still answers, and ask to contact Bisq support outside of this profile before the publication. The other texts of the screen which advise the trade chat or mediation keep their wording, as they also carry advice which still applies (for example not to pay before the account data arrived); the line says that the trade chat and the mediation request do not work from this profile, also where other texts of the screen advise them. The box follows a change of the ban at the next read.
   - Peer ban: while a moderator bans the peer of the open trade and no message of the peer is held (a banned peer sends nothing, so usually none is), the line of the receiver says so (`MuSigTradeService.isSenderBanned` for the network ID of the peer), in every state in which the trade runs the normal way: not in a final state (closed or failed) and not on the Warning path (`MuSigTradeState.isWarningState`), where the trade sends no more trade message and the advice below does not apply; a moderator often bans a peer after a trade ended. The own node sends no trade message to a banned peer (`TradeMessageSender`), so the line says that the two nodes exchange no trade messages, that the peer does not receive a payment report or a confirmation which the user makes meanwhile, and that a payout of the mediator cannot complete either. It asks the user not to send a payment if they have not paid yet, as one text serves the buyer before and after the payment and the seller, and not to confirm or accept anything in the trade while the ban lasts: the confirmation of the payment or of the receipt moves the own trade, while `TradeMessageSender` refuses its message before the confidential send, so the network keeps no copy to resend and no step of the trade sends it after the ban ends (see the known limitation "A confirmation under a ban moves only the own trade"); an acceptance of a mediation result signs a payout whose PSBT does not reach the peer (see "A ban stops a mediated custom payout for good"). It asks the user to request mediation, which goes to the mediator and works under a ban of the peer, and to follow the mediator. Before the contract signature of the peer arrived (`INIT`, and the taker's `TAKER_INITIALIZED_TRADE`, as the maker's signature comes with message B, which a ban of the maker stops), `MuSigTradeDisputeService.requestMediation` sends no request, as the mediator requires both signatures. The line then says that the setup cannot continue while the ban lasts and that mediation is not available for the trade, and gives no payment or confirmation advice, as no step of the setup asks for one. It says that the trade chat does not work in either direction while the ban lasts: the chat messages of the peer are not shown, and the chat service refuses a message to a banned peer before it sends it. A held message of the peer names its own line instead, which says the same about a ban while the trade runs the normal way, and the own ban line replaces both. On the Warning path the line of a message which a ban of the peer holds only says that the message waits until the ban ends, without the advice above, for the same reason as the peer ban line is not shown there; the protocol names no held message in a final state. The line counts as a known cause, so the waits hide their cause lines, as the app then knows why the peer does not answer. The screen reads the ban of the peer with the receiver line, at each state change and every 2 seconds. While the peer is banned (also with a held message of the peer), the own Warning Tx box in its forms before the deposit or the network of musigd is known, in its form before the warning lock ends and in its form with the enabled button, and its confirmation popup, do not offer the trade chat and do not use the silence of the peer as a criterion, which the user cannot see while no message passes; they ask the user to request mediation first and to follow the mediator. The own ban variants outrank them.
   - Refused confirmation (rule 1b): after the trade service accepted the payment or the confirmation of the receipt, the step which is still shown checks the restriction every second. Once a restriction holds, it asks the trade service whether the event of its step waits in the event queue of the trade (`MuSigTradeService.isStepKept`, read under the protocol monitor). If it does, the step is kept (rule 1b, kept step), the line says that the confirmation waits in the app, that the app sends it by itself once the restriction has ended, so the user does not confirm again, and to tell the peer, as the trade log line already went out, and the confirm button is disabled, as a click would post a second trade log line. If it is not, the line says that the app may not have sent the confirmation, as the step was refused or its daemon call was under way when the restriction began, to confirm again if the step is still shown once the restriction has ended (the buyer clicks "Confirm payment" again and does not send the money a second time; the seller checks its account again first, as a reversible payment can be charged back during a long restriction), and to tell the peer. After the end of the restriction the refused line stays, as it tells what to do then. The kept line goes: the end of the restriction runs the kept step, and if that fails again, the trade alert of the kept step speaks for it (for example STEP_DELAYED, which offers to repeat the action; a repeat starts the step again). The buyer's button is enabled again. The seller's receipt step keeps its button disabled until the step is replaced, as it sends one confirmation per step and the kept one is still under way (`mu-sig/seller-release-cutoff.md` rule 15); a refused confirmation and a recorded failure of the kept step enable it again. The trade view replaces the step when the state moves on, so the line goes with a step which completed. Proposed (needs maintainer ratification): while the step shows the kept or the refused line, its confirm button carries that line as its accessible help, disabled (kept) or not (refused), as a disabled button shows no tooltip; the hint of the Warning path (`mu-sig/step-failures.md` rule 13b) comes first. Proposed (needs maintainer ratification): while the hint of the Warning path shows, the kept or the refused line is hidden. A trade under a restriction cannot follow the Warning path, so the step can keep its line there, but on the Warning path the step does not run and a later confirmation is refused, so both texts would be untrue. The view only hides the line: the step keeps it in its model, as the check every second would set it again. Tests: `MuSigState2BuyerSendPaymentTest#theRestrictedConfirmationLineIsShownInFull`, `MuSigState3aSellerConfirmPaymentReceiptTest#theRestrictedConfirmationLineIsShownInFull`, `#theLineOfARestrictionIsHiddenWhileTheWarningPathHintShows` in both.

   Rule 1d. Status: Proposed (needs maintainer ratification). A restricted MuSig node publishes no new offer and activates no deactivated one (`MuSigTradeService.verifyOfferCanBePublished`, which `MuSigService.publishOffer` and `MuSigService.activateOffer` call before they change My offers). The refusal is a `TradeRestrictedException`, checked before the other create-side checks of the trade service (release phase, payment methods, burningman snapshot, accounts); `MuSigService` checks before it that MuSig is activated and the maker's profile (ban, rate limit), so a restricted maker which also hits the rate limit sees the rate limit text, and the desktop shows the text of the restriction (`create-offer.md`). While the restriction holds, My offers names it in the marker of every own offer (the text of a take under it) and disables the switch of a deactivated offer; an activated offer can still be deactivated. The screen reads the restriction once at each update of its rows (a change of the own offers, a change of the market prices, and a refresh every 30 s), as it reads whether new trades are allowed, so a restriction which begins or ends while the screen is shown reaches the rows with the next update (`MuSigMyOffersControllerTest`). Reason: the restricted node ignores the take request of such an offer (rule 1a: no maker processing of `SetupTradeMessage_A`), so every take of it would end only by the setup expiry of the taker.
   - Own offers which are already published when the restriction begins stay published, and the node republishes them as before. This is what Bisq Easy does: Bisq Easy offers have no restriction check at their publish or their republish, and MuSig offers have none at their republish. A take of such an offer stays refused as before the rule: under a halt the node of the taker refuses the take (rule 1b), a node of a taker below the minimum version refuses it as well (rules 1b and 2), and a taker which meets the minimum version refuses the offer of a maker below it (rule 3). A taker which does not know the alert, for example a node which has not received it yet, sends its take request, and the restricted maker ignores it (rule 1a).
2. While a minimum version for trading applies to the node and its own version is lower, the node does the same as
   in rules 1 and 1a. The store-only class of rule 1a holds here too, as it adds little to what an older build
   already does: the maker committed the account data by its salted hash in the contract at take time, before the
   alert; the custom payout PSBT and the rejection name the signed mediation result by its hash, which the node
   compares, and the node checks the txid of the PSBT against the one of its own PSBT, if it has one, while musigd
   checks the content of the PSBT only at the finalization, which waits for the end of the restriction; the network
   layer parses every received message before this rule applies; and no step and no daemon call
   follows the store, the data is only stored and shown, as the same build does without a restriction. Neither alert
   stops this store, so a bug in the processing or the display of such data needs a release which drops the message,
   not one of these alerts.
3. While a minimum version for trading applies to `DESKTOP` or `MOBILE_NODE`, the app types which make offers, the
   node refuses to take an offer whose maker has a lower version, also if no alert applies to the node itself. If
   both app types have a minimum version, the higher one applies. The version of the maker is the higher of two
   versions:
   - the version in the user profile of the maker, which the maker signs when it publishes the profile;
   - the version which created the offer.
   A version which the node cannot read counts as lower. The node refuses the take before it creates the trade, for
   every client: the desktop shows a message, and the API answers with 400 and the error code
   `MAKER_VERSION_BELOW_MIN_REQUIRED`, with the required version.
   Rule 3a. Status: Proposed (needs maintainer ratification). The node refuses a MuSig take the same way, with the
   same check (`TradeRestriction.verifyMakerMeetsMinVersion`) and from the same read of the alerts as its own check,
   before the take creates a trade, a protocol or a key and before the take offer request leaves. The take offer review
   of the desktop shows the same message. Without this check the maker's node would drop the request (rules 1 and 2), and
   the take would only time out. A minimum version can also come after the take, while the take offer step is kept
   for a retry (for example while the chain backend of musigd is unavailable) or before a restart which runs the kept
   step again. Every run of a kept step of a taker in `INIT`, which has not sent the take offer request yet, makes the
   same check of the maker, from the same read of the alerts as its own check and after it. A maker below the minimum
   ends the setup before the step runs: no take offer request leaves, the trade fails as any setup before the commit
   point does, with one error report to the maker, and the release of the setup unlocks its coins
   ([MuSig pending setups](mu-sig-pending-setups.md) rule 8). The trade carries the failure
   `PROTOCOL_VERSION_MISMATCH` and the English text of the refusal, which the trade screen shows; a failure of its own,
   with a translated text, would need a new protobuf enum value.
   The MuSig take and a pending setup which waits for a retried take step use the any-maker minimum version (the
   highest of `DESKTOP` and `MOBILE_NODE`), because the rule is shared with Bisq Easy. Today only the desktop app runs
   MuSig, so a minimum version published for `MOBILE_NODE` only also refuses desktop MuSig makers below it and ends such
   a pending setup (coins released, `PROTOCOL_VERSION_MISMATCH`). Whether MuSig should use the desktop minimum only is
   open for the maintainers.

## Reasons

- Rules 1 and 2: the security manager uses these alerts in an emergency, and to move users to a version before an
  incompatible change, for example the cutoff date of signature V1.
- Rule 1a, hold instead of drop: the peer does not send an acknowledged message again, apart from the account data
  and the taker's deposit message. A dropped payment message or key share would leave the committed trade without
  its cooperative end, with the escrow locked until the Warning path. A held message moves nothing while the
  restriction lasts, and it runs through the handlers of the build at the end. Discarding on a halt and holding on a
  minimum version was rejected: a discarded message costs the trader the same under both alerts, and the peer can
  send a hostile message again the moment the halt ends.
- Rule 1a, store-only class: these four messages only store data which the peer committed to or which the user acts
  on later. Holding them would lose the account data until the next copy of the peer, and the PSBT and the rejection
  are not sent again at all. The node applies a store-only message also before it applies a queued one of another
  class, because the order of the queued events cannot matter
  ([Queued trade messages](queued-trade-messages.md), order of the queued events): no state of a committed trade
  takes two messages of the peer which move the state.
- Rule 1a, before the commit point: a setup message held until the end of the restriction would sign against a
  setup which may have expired meanwhile, and nothing is lost by dropping it: no funds are committed.
- Rule 1b, refuse and not hold: the trade service refuses an action of the user under a restriction, so that the user decides again with the build which runs after the restriction. A step which waited when the restriction began is treated as the same action. Holding it until the end would run a decision of the user from before the restriction, and the protocol keeps a waiting step in memory only, so a restart would lose it anyway.
- Rule 1a, operator rules: a restriction ends when the last authorized publication of the alert is removed, or when
  it expires. An alert expires after 100 days unless a security manager publishes it again (the alert view does that
  when a security manager opens it). Each node then applies every held message at once, with the build it runs.
  Therefore:
  - The security manager publishes the minimum version of the fixed build, for each app type which trades, and lets
    it spread, before it removes the halt. It does not let a halt expire. Otherwise a node with the unfixed build
    applies every held message at the end.
  - A fix which must not see a held message drops or checks it again in its handler. This works because the held
    message runs through the handlers of the new build.
- Rule 1d, keeping the published offers: the maker keeps its offers when the restriction ends, without a new publish, as in Bisq Easy. Removing them would need a decision about their republish at the end of the restriction, which no rule makes yet.
- Rule 3: a node of the maker which rule 2 restricts acknowledges a take offer request when it decrypts it, and then
  drops it without an answer. Nodes up to version 2.1.13 do the same. The taker would wait without an error and
  without a timeout. Only the node of the taker can prevent this, because the released maker cannot change.
- Rule 3, sources of the version: a node rebuilds its profiles with its own version when it starts, and it publishes
  the selected profile again, so the version of the profile follows an update of the maker. An offer keeps the version
  which created it, so an offer which the maker created after its update shows the update also if the maker did not
  publish that profile again. Unless a relay changed the version of the offer, both versions are lower bounds of the
  version which the maker runs. The maker signs the version of its profile. Only signature V2 covers the version of
  the offer (see Known limitations).

## Compatibility

- Nodes up to version 2.1.13 apply an alert only to their own version, as in rules 1 and 2. They apply only an alert
  whose app type is their own app type, so an alert with `UNSPECIFIED` does not restrict them.
- The error code `MAKER_VERSION_BELOW_MIN_REQUIRED` is new. Released mobile apps ignore error codes and replace the
  text of a take failure if it contains certain fragments. With "min. version required for trading" and "version <x>
  installed" they ask the user to update their own node, and with "Trading is on halt" they report a halt of trading.
  The text of this error contains none of these fragments, so the mobile apps show the text itself.

## Known limitations

- **The taker does not know the app type of the maker.** Neither the profile nor the offer shows it, so the node of
  the taker checks every maker with the higher minimum version of `DESKTOP` and `MOBILE_NODE` (rule 3). Then a take
  does not hang because of the version of the maker, unless a relay changed the version of the offer (see below). If
  the alerts for both app types differ, the node of the taker refuses makers which would accept the take:
  - Example: an alert for `DESKTOP` requires 2.1.15 and no alert for `MOBILE_NODE` exists. No node with rule 3 in this
    form takes the offers of mobile nodes which contain 2.1.14, although these accept the take. A mobile node of
    2.1.14 itself checks the maker, if at all, with the alert of its own app type, `MOBILE_NODE`, so it takes them.
  - In the other direction: an alert for `MOBILE_NODE` requires 2.1.16 and no alert for `DESKTOP` exists. Desktop
    users, whom the alert does not restrict, take no offer of a desktop user below 2.1.16.
  - Releases up to 2.1.15 check the maker, if at all, with the alert of their own app type. As takers, they do not refuse a maker
    which only the alert of another app type restricts, and the take hangs as without rule 3.
  - An alert with `UNSPECIFIED` applies to every node of version 2.1.14 or later, but to no node up to 2.1.13 (see
    Compatibility). The node of a taker therefore refuses makers up to 2.1.13, although the alert does not restrict
    them.
  - Operational rule: the security manager publishes a minimum version for trading as one alert for each app type
    which trades, `DESKTOP` and `MOBILE_NODE`, with the same `minVersion`. Then the first case does not occur. If
    no mobile release contains this version yet, the alert stops trading on mobile nodes until such a release exists.
    The security manager does not use `UNSPECIFIED` for a minimum version as long as nodes up to 2.1.13 trade.
  - An alert for `DESKTOP` only, for example right after a desktop release which no trusted node contains yet, keeps
    trusted nodes which use `MOBILE_NODE` and mobile nodes trading: the alert does not restrict them, so they publish
    offers and take the offers of makers of the required version. At the cost of the first example above, they take
    no offer of a maker of a lower version. An open trade with a desktop peer below the required version stalls,
    because that peer drops the trade messages (rule 2).
  - A halt of trading only for `DESKTOP` does not stop trusted nodes which use `MOBILE_NODE` and mobile nodes, and
    rule 3 does not cover a halt. A desktop node under the halt drops their take offer requests and trade messages. Such a take hangs, and it
    does not continue after the end of the halt, because the maker dropped the request. For a halt of trading which
    concerns every node, for example a bug in the trade protocol, the security manager therefore publishes it for
    `DESKTOP` and for `MOBILE_NODE`.
  - What would remove it: the maker states its app type in its profile or offer, covered by its signature. The node of
    the taker then uses the alert which applies to the maker.
  - Who decides: the developers.
- **Makers which updated without publishing their profile.** A node publishes only its selected profile at its start.
  The offer of another profile of an updated maker keeps the earlier version, so the node of a taker refuses it until
  the maker publishes that profile.
- **Version of an offer changed by a relay.** Signature V1 does not cover the version of an offer. Before the cutoff
  date of signature V1, a relay can remove signature V2 of an offer and change its version (see the first known
  limitation of [`storage-request-signatures.md`](../network/storage-request-signatures.md#known-limitations)).
  - A higher version lets a taker take the offer of a maker which rule 2 restricts. The take then hangs, as without
    rule 3.
  - A lower version makes a taker refuse a maker which would accept the take, if the profile of the maker also has an
    earlier version.
  - The change gives the relay no access to funds or trade data.
  - What removes it: the cutoff date of signature V1. From then on, nodes accept and keep only offers with signature
    V2, which covers the version of the offer.
  - What would remove it earlier: rule 3 uses only the version of the profile. Then the node of a taker also refuses
    an updated maker whose offer was created after the update, if the maker did not publish that profile again.
  - Who decides: the developers. This version uses the higher of both versions.
- **Offer lists show refused offers.** The offer lists of the desktop and of the API still show the offers which rule 3
  refuses. The user learns about the refusal only at the end of the take: on the desktop at the review step, in a
  mobile app from the answer of the API.
  - What would remove it: the offer lists hide or mark these offers, with the check of rule 3.
  - Who decides: the developers.
- **Own offers of a restricted MuSig node stay listed (rule 1d).** An own offer which was published before the
  restriction began stays in the offerbooks of other nodes for the length of the restriction, although no take of it
  completes. My offers of the maker names the restriction on each such offer.
  - What would remove it: a rule which withdraws the own offers when a restriction begins and publishes them again when
    it ends.
  - Who decides: the developers.
- **Open Bisq Easy trades across versions.** A Bisq Easy node which rules 1 or 2 restrict drops the trade messages of
  its open trades after it acknowledged them. The trade peer does not send an acknowledged message again. So when the
  alert ends or the user updates, the trade still waits for the dropped message. Trade chat and mediation still work.
  A MuSig node holds such messages instead (rule 1a).
  - Why it remains: the hold of rule 1a is built for MuSig only. Bisq Easy has its own protocols and handlers.
  - What would remove it: the hold of rule 1a for Bisq Easy trades.
  - Who decides: the developers.
- **A MuSig message which a restriction held for a long time.** A held payment message of the buyer which reaches
  the seller more than about 9 days after the DepositTx confirmed comes after the last block at which the seller can
  release the key share safely. A confirmation of the receipt then releases late, and the seller's Swap Tx races the
  buyer's Warning Tx, which can cost the seller the escrow. This gap exists without the hold too (a late message or a
  late click), but the hold makes a late payment message a designed path. The seller's receipt step warns before
  such a late release and asks for an acknowledgement of its stage (`mu-sig/seller-release-cutoff.md`). This meets
  criterion 15 of the activation criteria of MuSig (`mu-sig/activation.md`) once the maintainers ratify that
  specification. The hold has no age limit: without the payment message the seller has only the Warning path.
  - Why it remains: a release from the cutoff block on still races the buyer's Warning Tx. The seller may need it after
    a long hold, so the trade service warns and asks instead of refusing.
  - What would remove it: a hold which ends before the cutoff block, which would need the restriction to give way to
    the trade, or a protocol in which a late release is safe.
  - Who decides: the maintainers.
- **A refused MuSig payment or receipt confirmation shows only a conditional refusal.** The desktop posts its trade log line of the payment or of the confirmation of the receipt to the trade chat when the trade service accepts the action, before the step runs. If rule 1b then refuses the step, the line stays, so the peer reads that the user paid or confirmed. The step which is still shown says that the confirmation may not have been sent once a restriction holds (rule 1c), but it cannot tell a refused step from one whose daemon call was under way when the restriction began (that step completes and the step is replaced), so that line says "may not have been sent" (a kept step, whose event stays queued, gets its own line), it misses a restriction which ended within the second between two checks, and a step which was left and opened again does not know that it was accepted.
  - Why it remains: the trade has no observable outcome for these two actions, as it has for the acceptance and the own Warning Tx.
  - What would remove it: an outcome of these actions on the trade which the screen shows, and a trade log line only after the step committed.
  - Who decides: the developers.
- **A confirmation under a ban moves only the own trade.** While the user's own profile or the peer of a MuSig trade is banned, the trade service still runs the confirmation of the payment (`MuSigTradeService.paymentInitiated`) and of the receipt (`paymentReceiptConfirmed`). The step commits the new state of the own trade and then sends message E or F, which `TradeMessageSender` refuses before the confidential send. The network keeps no copy to resend, and no step of the trade sends the message again after the ban ends, so the peer never learns of the payment or never receives the seller's key share; the trade then needs mediation or the Warning path. The ban lines of the screen (rule 1c) ask the user not to pay or confirm while a ban lasts.
  - Why it remains: the refusal of these two actions under a ban is a change of the trade service with a new refusal on the screen, outside this screen change.
  - What would remove it: both actions refuse while a ban of either profile holds, with the check of `TradeMessageSender`, before the step commits; or a resend of the refused message at the resume which the end of a ban starts.
  - Who decides: the developers.
- **A ban stops a mediated custom payout for good.** `TradeMessageSender` refuses a trade message of a banned sender and a trade message to a banned peer, so while either trader is banned neither custom payout PSBT reaches the other node. A trader who accepts the mediator's payout meanwhile signs it (musigd then closes the trade only with that payout or on the Warning path) and its node does not send the PSBT. No step sends a stored own PSBT again, also not when the ban ends. If both traders accept while the ban lasts, neither node can finalize, and the trade has only the Warning path. If one trader accepts after the ban has ended, its PSBT reaches the other node, which then holds both and finalizes. The own ban line, the peer ban line and the held ban line of rule 1c say that a payout cannot complete while the ban lasts and ask not to accept anything.
  - Why it remains: the send of the PSBT belongs to the signing step and has no retry; a resend needs a trade change outside this screen change.
  - What would remove it: a resend of the stored own PSBT at the resume which the end of a ban starts (queued-trade-messages.md rule 4b), while the peer's PSBT is missing; or a refusal of the acceptance while a ban of either profile holds.
  - Who decides: the developers.
- **A MuSig trade under a halt keeps an open obligation.** A held message F at the buyer (the seller's key share) or
  a held message G at the seller (the buyer's key share) is not handed to musigd while the halt lasts. A seller who
  sent F and whose daemon then posts a Warning Tx under the buyer's halt is answered with the Redirect Tx instead of
  the penalty; such a seller gains nothing over never sending F. A seller with a held G sends its own Swap Tx and pays
  its fee. A held message stays in the persisted event queue of the trade until it is applied or the trade ends (the
  end of a trade clears the queue, rule 8 of [Queued trade messages](queued-trade-messages.md)). So a held F keeps
  the seller's key share for the buyer's output in the trade store of the buyer, and a held G keeps the buyer's key share for the seller's output in the trade store of the seller, for the length of the halt, or of a
  ban, as the store keeps a key share of the peer once it is applied. Whoever can read the data directory of the node
  or a copy of it can read the share; with the node's own share, which musigd holds, it controls that output.
  - Why it remains: handing the share to the daemon would close the trade under the halt, and musigd has no signal
    which only acknowledges an obligation.
  - What would remove it: such a signal in musigd.
  - Who decides: the developers, with bisq-musig.
- **A halt longer than the Warning lock lets the peer's Warning Tx beat an agreed payout.** A halt of trading or a
  raised minimum version holds back the replay and the finalization of an agreed custom payout (custom payout
  settlement, restriction paragraph). A peer whose node ignores the restriction can post its Warning Tx once the
  warning lock of the DepositTx has passed (`MuSigTimelocks`, [Warning path](mu-sig/warning-path.md)), and the
  Warning path then pays out instead of the agreed payout. musigd of the node under the restriction still answers the
  Warning Tx (warning-path.md rule 16), so the outcome is one of three: usually the Redirect Tx, which sends the funds
  to the Burningman receivers of the Bisq DAO (warning-path.md rule 1), as a key share which the halt holds back is not
  handed to musigd (the entry above); the Penalty Tx, which pays the honest trader, only when the peer's key share
  reached musigd before the restriction began; and the peer's Claim Tx, which can pay the peer once it is accepted
  (tip h_W + C - 1, `MuSigTimelocks.firstClaimTip`): from then on whichever of the answer and the Claim Tx confirms
  first wins, for example the Claim Tx while the honest node is offline. So the agreed payout turns into a redirect to
  the DAO, or into a loss when the honest node is also offline.
  - Why it remains: the restriction is a decision of the security managers, and bisq2 cannot shorten a halt.
  - What would remove it: a rule that the security managers do not halt MuSig trading longer than the warning lock,
    or a release of the agreed payout which a restriction does not hold back.
  - Who decides: the maintainers and the security managers (Proposed, needs maintainer ratification).
