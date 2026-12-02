# Dispute agents of MuSig trades

This specification defines when a node processes the requests of the dispute agents of MuSig trades: the mediation
requests which a MuSig mediator receives, and the arbitration requests which a MuSig arbitrator receives.

Status: rules 1 and 2 in their developer mode form are the developers' rules. The MuSig completion work added the
activation date of rule 1 and rules 3 to 19, with their reasons and known limitations. These additions are Proposed
(needs maintainer ratification).

## Rules

1. A node processes MuSig mediation and arbitration requests only in developer mode, or in a BETA or GA release after
   the MuSig activation date (`docs/specifications/trade/mu-sig/activation.md`, rule 8). Otherwise, the services of the
   MuSig mediator and the MuSig arbitrator neither listen for these requests nor process the requests which the node
   received before the services started. The shipped build sets no activation date, so outside developer mode the
   services do not run.
2. The rule applies to every node, also to a node which holds the identity of an authorized mediator or arbitrator.
3. The rule does not depend on a daemon: a dispute agent node runs no trading daemon.
4. A mediation request (`MuSigMediationRequest` field 7) and an arbitration request (`MuSigArbitrationRequest` field 10)
   carry the contract signatures of both traders (`MuSigContractSignatures`: the maker's, then the taker's). The agent
   refuses a request, without a case, a channel or a message, unless each signature is over the hash of the request's
   contract, is under the key of the network id of its contract party (the maker's key of the offer, the taker's key
   of the contract) and verifies (`MuSigContractSignatures.areValidFor`). The requester takes both signatures from its
   trade (`MuSigTradeDisputeService.findContractSignatures`). A trade which has not both well-formed signatures sends
   no request and keeps its dispute state, since the agent would refuse it and the trade would wait for an answer
   which never comes.
   Rule 4a. Status: Proposed (needs maintainer ratification). Before the contract signature of the peer arrives (the
   maker gets it with message A, the taker with message B, so in the states `INIT` and `TAKER_INITIALIZED_TRADE`,
   `MuSigTradeState.hasPeersContractSignature`), the desktop disables the "Request mediation" button of the open
   trade and shows below it that no deposit transaction is signed yet, so the funds are still in the wallet, and that
   mediation can be requested once the trade peer has signed the trade contract; the button's accessible help says the
   same, as a disabled button shows no tooltip. A ban line of the screen takes the place of that line: under a ban of
   the own profile the line is hidden and the help names the own ban; under a ban of the trade peer the line is hidden
   and the help says in one sentence that the trade peer is banned and has not signed the trade contract, so
   mediation is not available for the trade, as the peer cannot sign the contract while the ban lasts (rule 1c of
   [Trade restrictions](../trade/trade-restrictions.md)); the full advice of the peer ban line for a setup state,
   which the screen shows above the button, is not read again. The own ban outranks the ban of the peer.
   A click which the trade service would refuse without a word is not offered.
5. A trader signs the contract with the key of its identity, and each trader checks the peer's signature under the
   peer's key of the contract before the commit point: the maker in `MuSigTakeOfferRequestValidator`, the taker in
   `MuSigContractVerifier`. A trade keeps both signatures across a restart (`MuSigTradeParty`).
6. The fields are absent in requests of earlier versions and in the cases which they stored. A stored case without
   them still loads, and an unreadable value is read as absent; the agent checks them only at the receipt of a request.
7. An arbitrator takes the mediation result of a request only from an authorized bonded mediator which is not a party
   of the trade (`MuSigArbitratorService.hasAuthorizedMediator`): the contract names a mediator, the mediator is
   neither trader nor the arbitrator, and the network holds a mediator role of its profile. A banned role counts, so
   that a ban after the trade does not block the arbitration which the traders are owed. A role which the network no
   longer holds, or not yet (a node which just started), does not count, and the request is refused (logged; the
   requester is not told).
8. A receiver of a signed result checks its amounts with the resolver of the agent which signed it, as the agent's own
   close does (INV-0006-14): the arbitrator the mediation result (`MuSigMediationPayoutResolver.hasValidPayouts`,
   a custom payout equals the pot and keeps the minimum refund of both traders), a trader the arbitration result
   (`MuSigArbitrationPayoutResolver.hasValidPayouts`, a custom payout pays at most the pot, bisq-musig ADR-0006 D10 option A).
   A trader ignores an arbitration result which fails, like a result with an invalid signature. The arbitrator does
   not refuse a request whose mediation result fails: arbitration is the appeal against that mediator. It opens the
   case with the finding on it (`MuSigArbitrationCase.isMediationPayoutsValid`, derived from the stored request and
   not persisted), which the arbitrator's view of the mediation result shows as a warning; its decision does not use the
   mediation result's amounts, and its own close checks its own. The mediation result must still be signed by the
   contract's mediator for this contract (rule 7).
9. A trader keeps a message of a dispute agent which its trade cannot take yet (no trade or channel of the id, or a
   dispute state which the message does not follow yet) until the trade takes it
   (`MuSigTradeDisputeService.addPendingDisputeMessage`). While no trade of the id exists, no contract can check the
   sender, so the trader keeps the message only if its sender holds an authorized mediator or arbitrator role, as for
   Bisq Easy (`pending-trade-messages.md` rule 5); a banned role counts, as in rule 7, so that a ban after the trade
   started does not drop the agent's result. While the trade exists but its channel not yet, the trader keeps the
   message only if its sender is the contract's mediator or arbitrator, whatever the role data holds. The network
   layer binds the stated sender to the key which signed the message. A message which the trade's state cannot follow
   yet was checked against the contract's agent already. The trader keeps at most 20 messages of a trade and the messages of at most 100 trades,
   in memory only. Over a bound the oldest message of the trade, or the trade whose first message is the oldest, is
   dropped (logged). The
   custom payout settlement messages of the trade peer (PSBT and rejection), which a trader keeps while its trade has
   no protocol (`MuSigMediationCustomPayoutService`), have the same two bounds. They follow a mediation result, so
   their trade is in the store already: the trader keeps one only for an open trade of its store and only from that
   trade's peer (`MuSigTradeService.keepSettlementMessageOfStoredTrade`). One of a closed trade or a made-up id is
   dropped, as any trade message of a closed trade (`pending-trade-messages.md` rule 7), so that no other peer can
   push the peer's PSBT out of the buffer.
10. The size of a trader's payment details for an agent (`MuSigDisputeCasePaymentDetailsResponse`) is bounded like the
    dispute requests (`dispute-chat-history-pruning.md`, 19 984 bytes); a larger one does not parse. The embedded chat
    messages of a request have no count bound of their own: the size bound limits them, and the agent refuses a
    request with a message of another trade, channel or sender. The case data of the peer (`MuSigDisputeCaseDataMessage`)
    is not refused over a message; rule 12 decides which of its lines the mediator takes.
11. An agent closes a case only after a confirmation (`DisputeCaseCloseConfirmation.popup`), as the close signs the
    result and sends it to both traders. The confirmation names the case and both traders and is of the kind of rule 15. The
    app stays usable while it shows, so the case is closed only if the close form still shows the case, opened as it was
    when the agent asked for the close. Otherwise the agent is told that the case was not closed. The close screen ends only
    when the case is closed afterwards (`DisputeCaseCloseConfirmation.close`). The confirmation names the payout, the amounts and the reason of the result.
    The result which is sent, with its summary notes, is the one which the form had when the agent asked for the close
    (`DisputeCaseDecision`), also when the agent edits the form while the confirmation shows. The case is closed only if
    it still has the state and the result which it had then. Otherwise the agent is told that the result was not sent.
    The result section reads the state of the case after the service call. When the service refuses the result with an
    exception, or the case is not closed afterwards, the screen stays, keeps the agent's input, and a warning says that
    the case is still open. An incomplete input, or a re-opened mediation case without a result, gets the same warning
    instead of a confirmation.
12. An agent takes a line of an embedded chat into its channel only if the line belongs to the trade and its channel, its
    sender is the maker or the taker of the contract, and its sender signed it (rule 4 of
    `docs/specifications/chat/mu-sig-trade-chat-signature.md`; `MuSigDisputeChatMessages.selectLinesOfTheTraders`).
    This applies to the mediation request, to the case data of the peer, and to the arbitration request. The agent
    drops each line without a valid signature of its sender on its own and logs it; the request stays valid. A request
    with a line of another trade, channel or sender is refused as a whole (rule 10): an honest trader sends only the
    lines of rule 12, so such a request comes from a modified client. The case data of the peer is never refused over
    a line. So the agent shows only lines which a trader wrote, and never a line which a party added in the other
    trader's name or in the name of the agent. A trader sends only the lines which the agent takes (the same selection
    before the size pruning of `dispute-chat-history-pruning.md`), so the pruning keeps no line which the agent drops,
    and the arbitrator does not refuse the request over the mediator's lines in the trader's channel (rule 10). The
    agents' log lines about a request, the case data and the payment details name each peer-chosen ID, the trade ID
    included, only after `StringUtils.sanitizeForLog`.
13. The case screens of the MuSig mediator and the MuSig arbitrator keep the search box and the CSV export of the case table, and the primary action and "Show details" of the selected case, inside the window, directly or after the page has scrolled. When the case header is too narrow for the "Show details" button, "Show details" is the first item of the case menu instead (`DisputeCaseHeaderRow`), and the label over the trade ID is cut, with the full label as its tooltip; the trade ID is never cut. When the window is too narrow for the case header without that button, the page scrolls horizontally, with its scroll bar at the bottom of the window (`MuSigMediatorView` and `MuSigArbitratorView` set the min width of their root, `MediatorTabView` and `ArbitratorTabView` pass it on to the page). The scroll bar is inside the smallest window too, as the menu of the left navigation does not make the app content higher than the window (`LeftNavView` has a min height of 0; its last entry is cut instead). When the header fits, the page does not scroll horizontally.
14. The case table scrolls horizontally in its own area when its columns do not fit (`BisqTableView.scrollHorizontallyWhenColumnsDoNotFit`); it does not widen the page. Proposed: when the table turns to scrolling, its columns take their min width again, so that it does not scroll farther than its columns need (`BisqTableViewTest#theColumnsTakeTheirMinWidthAgainWhenTheTableTurnsToScrolling`). With English texts the columns of the open cases fit a scene of 1400 px, which is the width of the default window. Where the platform takes the sides of the window frame from that width, the scene is narrower and the table scrolls. The close date of a closed case is next to the date of the request, so that the column which only the closed cases have is not the first one which scrolls out of view. The columns which an agent needs first are the last ones to scroll out of view: trade ID, traders, dates, amount and payment method. Both lists are sorted by the date of the request, the newest first, until the agent chooses another column. The headline names the list which is shown, the open or the closed cases. The CSV export has the columns in the order of the table, then the date of the trade, which the table does not show; an empty list cannot be exported.
15. The actions which an agent needs rarely (detach or restore the chat, leave the chat, remove the case, and "Show details" in a narrow header, rule 13) are in one menu at the end of the case header (`DisputeCaseMenu`). The menu can be reached and used with the keyboard alone (`DropdownMenu.setKeyboardAccessible`), also in the detached chat window, and says to an assistive technology whether it is open and, while the header shows a case, the trade ID of that case. Leaving the chat and removing the case are red items and ask for a confirmation each time (`DisputeCaseConfirmation`), as they cannot be undone. The confirmation names the case and both traders, and cannot be switched off: a confirmation which the mediator switched off on the Bisq Easy mediator screens (`MEDIATOR_LEAVE_CHANNEL_WARNING`, `MEDIATOR_REMOVE_CASE_WARNING`) still shows here. Its action button is red, Cancel has the focus and is the default button, and Enter never runs the action. The app stays usable while a confirmation shows, so the action runs for the case for which it was opened, also when another case is selected meanwhile, and only while that case is closed and not removed. Otherwise the agent is told that it was not done. Re-opening a mediation case asks for a confirmation of the same kind and under the same conditions, as both traders are told about it. No button of the case header is the default button of the window, so Enter in another control, such as the search box, does nothing to a case.
16. The case screens of the agents show no deposit transaction ID. An agent has no view of the chain in the app (rule 3), and a value which the requester supplies is neither signed nor checked against the chain. So the mediation request carries none (`MuSigMediationRequest` has the fields 1 to 7 only), and the mediator does not learn which transaction of the chain belongs to the trade unless a trader writes it in the case chat.
17. The arbitrator's deposit transaction ID comes with the evidence of ADR-0006 D9 (field 9 of `MuSigArbitrationRequest`, reserved until then), and is shown as reported by the requester. Until that field exists, the arbitrator's screens do not show the ID.
18. The detached chat window opens inside the visible bounds of the screen which contains the case header (`DetachedWindowBounds`): at the position of the header, moved until the whole window fits. If no screen contains the position of the header, it is the screen with the largest part of the app window, then the primary screen; without any screen the window opens at the position of the header. Its size of 1100 x 700 and its min size of 600 x 400 are reduced on a smaller screen. The min width is larger than 600 when the case header with the frame of the window needs more (`DetachedWindowBounds.applyMinWidth`). The title of the window names the role, the trade ID and both traders of the selected case. While the window is open, the page shows in place of the chat that it is open in its own window, with buttons to restore it and to bring the window to the front (`DetachedChatPlaceholder`). The buttons stay while the list of cases is empty, as the window is empty then and the case menu is hidden with the header. The case menu has the focus after the chat moved. The position is not persisted.
19. The search box filters the case list. It changes neither the selected case nor its chat, also when it hides that case, as the agent may be writing there. The list says so when no case matches. Proposed: the close or the reopening of a case keeps a selected case which is still listed, also another case which the agent selected while the close confirmation was shown; only a selected case which left the list gives way to the first listed case (`MuSigMediatorSearchTest#closingACaseKeepsTheSelectionOfAnotherCase`, `MuSigArbitratorSearchTest#closingACaseKeepsTheSelectionOfAnotherCase`). A new case does not change the selection either. The first case of the list is selected when no case is selected, and when the selected one was removed or does not belong to the list (open or closed) anymore. Without a selected case the actions of the case header are disabled. The search box is a focus stop.
20. Status: Proposed (needs maintainer ratification). When a case opens, the agent's own trade chat gets one line which names the requester by the user name (`authorizedRole.mediator.message.caseOpened`, `authorizedRole.arbitrator.message.caseOpened`), as the trade log lines of a request do. A nickname is not unique, and the user name adds the nym to a nickname which another known profile has too, so a requester cannot pass for the peer by taking exactly the peer's nickname. A nickname which differs from the peer's only by an invisible or a control character gets no nym and can read like the peer's, for example one which ends in the argument separator of `Res.encode` (U+001F), which the decoded line drops. That is the general nickname problem of the app (a user profile checks only the length of its nickname) and is not handled here. The line names no role; the case overview shows it. The lines of the traders ("You requested ...", "Your trade peer requested ...") are written in the view of a trader and are not added to the agent's chat.
21. Status: Proposed. The case details show the number of cases of each trader after the user name, with the plural form of the number ("1 case", "2 cases"; `authorizedRole.disputeActor.caseCount`). Tests: `MuSigMediationCaseOverviewTest#theCaseCountOfAUserNameHasItsPluralForm`, `MuSigArbitrationCaseOverviewTest#theCaseCountOfAUserNameHasItsPluralForm`.
22. Status: Proposed. The footer of the case list counts the listed cases with the singular form for one case ("1 entry", `component.standardTable.numEntries.1`) and the shared plural key otherwise. Tests: `MuSigMediationTableViewTest#theNumberOfEntriesHasItsPluralForm`, `MuSigArbitrationTableViewTest#theNumberOfEntriesHasItsPluralForm`.
23. Status: Proposed. The close confirmation of an open case names the result with which the service closes it: a stored result, which the service keeps (it ignores a changed one), and else the result of the form. Before, the confirmation named the form while the service sent the stored result. Tests: `MuSigMediationResultSectionTest#aStoredResultOfAnOpenCaseIsTheOneNamed`, `MuSigArbitrationResultSectionTest#aStoredResultOfAnOpenCaseIsTheOneNamed`.
24. Status: Proposed. In the menu of a case a separator stands before the red items which end the access of the agent (leave the chat, remove the case). It shows only while one of them shows. Tests: `MuSigMediationCaseHeaderTest#aSeparatorStandsBeforeTheRedItems`, `MuSigArbitrationCaseHeaderTest#aSeparatorStandsBeforeTheRedItems`.
25. Status: Proposed. The narrow columns of the case list keep their width (rule 14) and show their full text in a tooltip: the request date cell shows the date and the time, and the titles of the trade ID and the request date columns show the title, as a long date or title of some languages is cut (`DisputeCaseTableColumns`). Tests: `theRequestDateAndTheTitlesOfTheNarrowColumnsHaveATooltip` in `MuSigMediationTableViewTest` and `MuSigArbitrationTableViewTest`.

## Reasons

- MuSig trading runs only where the activation policy allows it, so no honest trader elsewhere sends such a request.
- Before rule 7 an arbitrator verified the mediation result with the key of the mediator which the contract of the
  requester names, without a check that this mediator is an authorized bonded mediator. Before rule 4 the other
  trader did not confirm the contract, so any peer could create a contract with its own traders and mediator, and a
  node with the identity of an arbitrator would persist the case, create a channel and send messages. A trader could
  also send a forged contract of the trade first and so lock out the peer's request, as an agent keeps the first
  request of a trade.
- Rule 8: a signature shows who decided, not that the decision is within the bounds of the trade.
- Rule 4 binds each signature to the contract party's key: a signature which only verifies under the key it carries
  proves nothing about who signed.

## Known limitations

- **A request before the role data.** Rule 7 refuses a request which arrives before the node received the mediator's
  role, or after the role was removed (a retired mediator). The requester is not told and does not send again.
  - Who decides: the developers; recommended: keep the refusal (a forged mediator is the worse failure) and let a
    requester send again from the UI when no case opens.
- **Pending dispute messages are kept in memory only.** A message which waits under rule 9, for example a closed
  mediation case whose open message has not arrived yet, is lost when the node restarts before the trade takes it. The
  node acknowledged it on receipt, so its mailbox entry is gone, and a restarted node does not replay it (the processed
  messages are kept in memory until shutdown, `startup-replay.md`). The agent does not send it again. The window is
  short (the state which the message follows usually arrives with the same mailbox delivery), and the requester can
  ask the agent in the trade chat, but the trade does not recover by itself.
  - Who decides: the developers; recommended: persist the pending messages of a known trade with the trade, or let a
    trader request the agent's current case state.
- **Trades without both signatures.** A trade which went through a restart on a build before rule 5 lost its contract
  signatures for good; it sends no dispute request (rule 4; developer mode only, the requester logs a warning and the
  UI does not tell the trader: the button of rule 4a follows the state of the trade, not its stored signatures).
  - Why it is not removed now: the signatures of such a trade are gone, so the trade cannot be repaired; it exists
    only in the store of a developer mode build. The trade store does not skip a stored trade of another protocol
    version, so a different BETA version (criterion 7 of `activation.md`) alone does not keep such a trade away.
  - What removes it: BETA criterion 11 of `activation.md` (no open MuSig trade without both contract signatures when
    MuSig leaves developer mode), or a notice on the trade that it cannot request a dispute.
  - Who decides: the developers; recommended: accept it, MuSig was never active outside developer mode.
- **A trader can leave out lines.** A request carries the lines which the requester chose to send, and the case data
  those of the peer. Rule 12 keeps a party from adding lines in the other trader's name, not from leaving out lines of
  its own or of the peer. The agent sees the lines which both copies hold together.
  - Why it is not removed now: only a log of the chat which both traders sign as they go would show a gap; no such
    log exists, and the agent's view would need a mark for it.
  - Who decides: the developers; recommended: accept it, an agent asks a trader for a line which the other copy shows
    to be missing.
- **A signed line proves its author, not its delivery or its time.** A trader can sign a line which it never sent and
  put it only into its own request, with a date of its choice (`mu-sig-trade-chat-signature.md`, "What the signature
  proves"). The agent sees a valid line of that trader, and the peer's copy simply lacks it.
  - Why it is not removed now: proof of delivery needs a receipt of the receiver, signed by its key, for each line, a
    change of the chat protocol. The agent's view could mark a line which only one copy holds, without a protocol
    change, but only in mediation, where the agent holds both copies.
  - What removes it: a signed receipt of the receiver per line; as a first step, the mark in the agent's view.
  - Who decides: the developers; recommended: build the mark before BETA and decide on the receipt with the
    ratification of the trade chat signature (`chat/mu-sig-trade-chat-signature.md`).
- **The nickname next to a line is not authenticated.** The signature covers the sender's profile ID, not the other
  fields of the profile (`mu-sig-trade-chat-signature.md`, "Fields which the signature does not cover"). A party can
  change the nickname of the peer's profile in its copy. The profile ID and the profile icon, which both come from the
  key, stay the peer's.
  - Why it is not removed now: covering the whole profile would make every line of a newer client fail at an older
    agent when the profile gets a new field.
  - Who decides: the developers; recommended: let the agent views show the nickname of the contract party with the ID
    of the line.
- **Before rule 12.** The lines were not authenticated: an agent showed a line in the name of the peer which the
  requester added, and the mediator imported every line of the peer's case data, also lines in the mediator's own
  name. A trader also sent every line of its channel in an arbitration request, so the arbitrator refused every
  request which followed a mediation over the mediator's lines (rule 10).
- **The Bisq Easy mediator screens keep their layout.** Rules 13 to 15, 18 and 19 apply to the MuSig agent screens only. The case table and the case header of the Bisq Easy mediator have the previous layout, and the detached chat window of the Bisq Easy mediator opens at a fixed size at the position of its button, which can be outside the screen. Detaching the chat is a menu item on the MuSig agent screens, but a button on the Bisq Easy mediator screen and on the open trades screens of Bisq Easy and MuSig.
  - Why it is not removed now: the MuSig completion work does not change the Bisq Easy screens.
  - Who decides: the developers; recommended: use `DetachedWindowBounds` and the layout of the MuSig screens there too.
- **The page can scroll horizontally in the smallest window.** The header of a case, with "Show details" in the menu, needs up to 585 px with English texts, 618 px with German and 629 px with Russian ones (measured with the widest trade ID; a closed arbitration case needs less, as it has no primary action). A scene of 1000 px has 632 px for it while the left navigation is open and more while it is collapsed. The min width of the window is 1000 px. Its scene is narrower where the platform takes the sides of the window frame from it, and the texts of a language which was not measured can be longer. There the page scrolls (rule 13).
  - Why it is not removed now: the texts of the header would be cut, or its primary action would move into the menu.
  - What removes it: a wider window, collapsing the left navigation, or "Detach chat", which is in the case menu and also moves the header.
  - Who decides: the developers; recommended: accept it.
