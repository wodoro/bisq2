# Chat notifications

Status: Proposed (needs maintainer ratification). Added by the MuSig completion work.

This specification defines when a received chat line makes a desktop pop up, what its body shows, and how the decision
about the mobile notification relay is made. The rules hold for every chat domain: Bisq Easy and MuSig trade chats,
offerbook chats, public chats and two-party chats. The rules of one domain refer to them, for example
[MuSig notifications](../desktop/mu-sig-notifications.md).

A notification is the unread entry which a received line creates. A pop up is the desktop notification of the
operating system for it.

## Rules

1. A line makes a pop up only while the application window does not have the focus, and only if the line is dated
   after the application started. The date is the one which the sender put in the line; the receiver does not bound
   it. A line that was unread before an update is counted once after the update but makes no pop up.
   - Tested for the MuSig trade chat by `ChatNotificationServiceMuSigTradeChatTest`:
     `whileTheWindowHasTheFocusALineIsCountedWithoutAPopUp` and `aLineDatedBeforeTheStartIsCountedWithoutAPopUp`.
2. A line dated more than 30 days back creates no notification. The store of the notifications drops notifications
   older than 30 days, so such a notification would come back after each drop, for example for the lines of an old
   case of a mediator.
   - Tested by `ChatNotificationServiceMuSigTradeChatTest.aLineDatedMoreThan30DaysBackCreatesNoNotification`.
3. A line pops up at most once. The notification service observes all channels of a channel service again when a
   channel is added, and so it sees every line of these channels again. A line that already has a notification is
   counted as before but makes no second pop up. This also stops a repeated pop up on the mobile relay.
   - Tested by `ChatNotificationServiceBisqEasyTradeChatTest.aSecondTradeChannelDoesNotDispatchAnUnreadLineAgain`
     and, for the MuSig trade chat, by `aSecondTradeChannelDoesNotDispatchAnUnreadLineAgain` and
     `aLineInAChannelPresentBeforeInitializeIsCountedOnceWithoutAPopUp` in `ChatNotificationServiceMuSigTradeChatTest`.
4. The decision whether a pop up may also go to the mobile relay uses the domain of the channel which holds the line,
   not the domain field of the message. The sender chooses that field, and a channel does not check it when a line is
   added: a dispute agent, for example, adds the trader lines of a mediation or arbitration request to the case
   channel this way. A line which claims another domain therefore cannot reach the relay through that claim. Which
   domains may use the relay is decided per domain.
   - Tested by `ChatNotificationServiceMuSigTradeChatTest.aLineWhichClaimsAnotherDomainIsStillDispatchedToTheDesktopOnly`
     and `ChatNotificationServiceMobileEligibilityTest`.
5. The type of a line decides what the body of its notification shows, in every kind of channel.
   - A text of a person is shown as it was sent, also if it looks like an encoded key.
   - A leave line shows the fixed text "{name} left that chat" in the language of the user. The name is the user name
     of the profile of the sender which the node holds locally, found by the profile ID of the sender, or "N/A" if the
     node holds none. Nothing else of the line is used: not the key and the arguments in its text, and not the name in
     the profile which the line carries, which its sender can choose for each line. The headline of a leave line in the
     Bisq Easy trade chat takes the name in the same way. The MuSig trade chat and the two-party chat still decode the
     text of the line.
   - A protocol log line travels as an encoded i18n key with arguments, so that each side reads it in its own language.
     The notification decodes it, as the chat does.
   - The other types never reach a notification. A take offer line makes none. No channel holds the chat rules warning
     and the indicator of expired messages, which the chat adds to its own list, so a peer cannot send them. A two-party
     channel holds no protocol log line of a peer, and a public channel holds only texts.
   - Tested by `aLeaveLineOfThePeerNamesThePeer` in `ChatNotificationServiceBisqEasyTradeChatTest`,
     `ChatNotificationServiceMuSigTradeChatTest` and `ChatNotificationServiceTwoPartyChatTest`, by
     `aForgedLeaveLineNamesOnlyItsSenderAndTheNextLineNotifies`, `theProfileInALeaveLineDoesNotNameItsSender` and
     `aLeaveLineOfASenderWithoutALocalProfileShowsNoName` in the first two, by
     `ChatNotificationServiceBisqEasyTradeChatTest.aTradeLogLineOfThePeerIsShownDecoded` and by
     `ChatNotificationServiceMuSigTradeChatTest.aTextWhichLooksEncodedIsShownAsSent`.
6. The sender chooses the key and the arguments of a protocol log line, so no text may make the decoding fail. A
   malformed line shows what the chat shows for it: a key which no bundle knows in brackets, a known key without its
   arguments with the placeholder, any other text as it was sent. The lines after it notify as usual. In the MuSig
   trade chat a log line without a known key creates no notification.
   - Tested by `ChatNotificationServiceBisqEasyTradeChatTest.aMalformedLogLineNotifiesAndTheNextLineToo` and
     `ChatNotificationServiceMuSigTradeChatTest.aMalformedLogLineWithAKnownKeyNotifiesAndTheNextLineToo`. That no text
     at all and no value of a translation makes the decoding fail is tested by `ResTest.testDecodeNeverThrows` and
     `ResTest.testAllTranslationsFormatWithStringArguments`.

Rule 4 is a mitigation at the relay decision. The cause, that a MuSig trade chat line with a foreign domain field is
admitted to a channel, is a network validation change which is not made yet.

## Known limitations

1. A peer who runs a modified client can send a protocol log line with any key and any arguments, in a Bisq Easy or
   MuSig trade chat. The notification then shows a system text which the peer chose, for example the text with which a
   mediator closes a case, or a payment step with a wrong name or amount. The signature of a MuSig line and the
   encryption of every private line bind the line to its sender, but the sender chooses its type, its key and its
   arguments. The title names the sender (see 2), and the same peer can send the same words as a text, which a
   notification shows in the same form, so a check in the notification alone would take nothing away from such a peer.
   The chat shows the line decoded and without a sender name, so there the line looks more like a statement of the
   application.
   - A check which accepts a key only from the role which sends it (trader, mediator, arbitrator) needs no protocol
     change. It belongs to the place where a channel admits or shows a line, so that the chat and the notification
     agree. It needs the closed list of the keys of each role, which the trade, support, desktop and API modules define
     and which differ between releases. A key which is missing in the list would make a true line silent. It is not
     made here.
   - The arguments cannot be checked this way: a name, an amount or a currency code stays a statement of the sender.
     A signal which the user has to rely on comes from the state of the trade of the own node, not from a chat line.
2. The title of a notification of a private line takes the name of the sender from the profile which the line carries.
   The profile ID is bound to the key of the sender, the nickname is not, so a modified client can send a line with
   another nickname. If the node knows another profile with that nickname, the name also has the nym of the sender, but
   the title cuts the name to 20 characters. The chat uses the profile which the node holds locally, if it holds one.
   The title should do the same; this is not changed here.
