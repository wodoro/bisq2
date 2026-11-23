# MuSig notifications

Status: Proposed (needs maintainer ratification). Added by the MuSig completion work.

A MuSig trader gets an unread count and a desktop notification for each new line in the trade chat of their MuSig
trades, the same way as a Bisq Easy trader does for the Bisq Easy trade chat. The exceptions are the plain English
protocol notes of the MuSig trade handlers, which create no notification (rule 6). New offers in the MuSig offerbook
create no notification yet; the rules for when they are built are in the last section. The rules of
[Chat notifications](../chat/notifications.md), which hold for every chat domain, apply as well.

The trade chat is the private chat of one MuSig trade between the two traders, and later the mediator or arbitrator of
the trade. A line is a message in that chat: a text of a person, a protocol log line, which records a step of the
trade, or a leave line, which a trader or an agent sends when they leave the chat.

## Trade chat notifications

### Rules

1. The trade chat of every open MuSig trade creates notifications. A new line, other than a protocol note of rule 6,
   creates one unread notification.
   - Tested by `ChatNotificationServiceMuSigTradeChatTest.aTextOfThePeerCreatesOneNotificationWithTheTradeIdAndTheDomainInTheTitle`.
2. The user's own lines and the lines of a user whom the user ignores create no notification.
   - Tested by `myOwnMessageCreatesNoNotification` and `aMessageOfAnIgnoredUserCreatesNoNotification` in the same
     test class.
3. The notification type of the trade channel decides, not the global notification setting. A MuSig trade channel has
   the type ALL, like a Bisq Easy trade channel. A user with the global setting OFF or MENTION still gets every line
   of the trade chat that notifies (rule 6). The trade chat is how the peer and the mediator reach the user about a
   trade with locked funds, so it must not be silenced by a setting made for public chats.
   - Tested by `theGlobalSettingOffOrMentionDoesNotSilenceTheTradeChat`.
4. The title names the sender, the domain text "Bisq MuSig trade" and the label "Private message". The body shows the
   text of the line. The pop up does not show the trade id, as in Bisq Easy: the notification holds the id of its trade
   as a field, which the desktop does not show. A user who has two trades with the same peer sees in the open trades
   list which of them has the unread line.
   - Tested by `aTextOfThePeerCreatesOneNotificationWithTheTradeIdAndTheDomainInTheTitle` and
     `ChatNotificationTest.aMuSigTradeChatReportsItsTradeIdAndNoMediator`.
5. A protocol log line notifies only if it is written for the user. Such a line travels as an encoded i18n key with
   arguments, and the notification shows it decoded in the language of the user, as for Bisq Easy. The MuSig lines of
   this kind are the take offer line, the payment initiated line of phase 2a, the receipt confirmed line of phase 3a,
   and the mediation and arbitration lines. The sender chooses the key and the arguments, and the receiver checks
   neither against a list of keys. An honest MuSig client sends user names, a currency code, a formatted amount and a
   short offer id as arguments, never payment account data; this rests on the senders and is not tested. A log line is
   a statement of its signed sender and is shown under the sender's name. It is not the state of the trade, which the
   trade screen shows. What a modified client of the peer can show this way is in the known limitations of
   [Chat notifications](../chat/notifications.md). The body shows at most 210 characters of the line, as for every chat
   notification.
   - Tested by `aLogLineWrittenForTheUserNotifiesWithItsDecodedText` (each key of these lines with arguments of the
     shape its sender uses), `anEncodedTradeLogLineIsShownDecoded`,
     `anEncodedLogLineWithSurplusArgumentsShowsOnlyTheArgumentsOfItsKey` and `aLongLineOfThePeerIsCutTo210Characters`.
     That each of these senders encodes its line, and does not send the resolved text, is not tested: a sender which
     sends the resolved text makes its line a note of rule 6, which does not notify.
6. Most MuSig log lines are plain English protocol notes of the trade handlers, for example "Taker received peers
   partialSignatures and depositPsbt. Taker created depositPsbt.". A trade on the normal path sends several of them
   to each side, and some steps send two lines of the peer: an encoded line and a note. The notes of the warning path
   are written from the sender's point of view ("the own Warning Tx"), so the receiver would read them with own and
   peer swapped. A note, and an encoded line with a key that no bundle knows, create no notification: no count and no
   pop up. The trade chat still shows every line as it was sent. The rule applies to the MuSig domain only, so Bisq
   Easy is unchanged; the Bisq Easy senders encode their log lines. Moving the notes to encoded i18n keys is a
   change of the trade module and is not part of this specification. A note which becomes an encoded key then
   notifies without a change here, but only on a receiver whose release has the key. A receiver of an earlier release
   treats the new key as unknown: the line creates no notification, and its chat shows the key in brackets.
   The warning path therefore makes no pop up: the notes of the peer are plain, and the line which the user's own node
   writes about the peer's Warning transaction is the user's own line (rule 2). If the warning path needs an
   out-of-app signal, it should come from a trade event of the own node, not from a chat line of the peer, because a
   chat line is a statement of its sender (rule 5).
   - Tested by `aPlainProtocolNoteOfThePeerCreatesNoNotification` and
     `anEncodedLogLineWithAnUnknownKeyCreatesNoNotification`.
7. A notification is consumed when the user selects the trade chat, when the window gets the focus while the chat is
   shown, and when the user leaves the channel. A consumed notification no longer counts. A line that arrives while
   the chat is already shown stays unread until one of these happens; this is the same as for Bisq Easy.
   The chat counts as shown when its trade is selected, also if it is below the visible part of the screen (see Known
   limitations).
   - Tested by `consumingTheChannelConsumesItsNotification` and `leavingTheChannelConsumesItsNotification`. The
     consumption on selection and on focus runs in the chat list of the desktop app, which Bisq Easy shares and which
     has no MuSig specific test. The harness capture of the cleared badges after the trade chat opens shows it; this
     is manual evidence, because the harness can wait for a node to show but not for it to hide.
8. The desktop notification of the operating system follows rules 1 to 3 of
   [Chat notifications](../chat/notifications.md): it appears only while the application window does not have the
   focus and only for a line dated after the application started, a line dated more than 30 days back creates no
   notification, and a line pops up at most once.
   - Tested for the MuSig trade chat by `whileTheWindowHasTheFocusALineIsCountedWithoutAPopUp`,
     `aLineDatedBeforeTheStartIsCountedWithoutAPopUp`, `aLineDatedMoreThan30DaysBackCreatesNoNotification`,
     `aLineInAChannelPresentBeforeInitializeIsCountedOnceWithoutAPopUp` and
     `aSecondTradeChannelDoesNotDispatchAnUnreadLineAgain`.
9. The trade chat never reaches the mobile notification relay. Bisq mobile cannot show or act on a MuSig trade yet. A
   push would open an app that cannot show the trade, and the text of the chat would pass through the relay for no
   use. Enabling the relay for MuSig is a decision for the time when Bisq mobile supports MuSig trades. The relay
   decision uses the domain of the channel which holds the line, see rule 4 of
   [Chat notifications](../chat/notifications.md). So a MuSig line which claims another domain in its domain field
   still stays off the relay.
   - Tested by `aTextOfThePeerIsDispatchedToTheDesktopOnly`,
     `aLineWhichClaimsAnotherDomainIsStillDispatchedToTheDesktopOnly` and
     `ChatNotificationServiceMobileEligibilityTest.muSigOpenTradeChannelsAreSuppressedFromMobile`.
10. The subscription ends with the chat notification service. After a shutdown a new line creates no notification,
    and a second start observes the channels once, not twice.
    - Tested by `afterShutdownAMessageCreatesNoNotification`, `aChannelAddedAfterShutdownCreatesNoNotification` and
      `shutdownAndInitializeAgainLeaveOneObserverOnTheChannels`.
11. The count of the domain includes the channels in which the user is the mediator or the arbitrator of a MuSig case.
    Bisq Easy excludes such channels from its trade count. For MuSig, every mediator or arbitrator therefore sees the
    unread case lines on the MuSig button and on the "My open trades" tab, even if they never trade, and the trade list
    does not show the case. The count clears only in the mediator or arbitrator view, which consumes on selection.
    This is kept for now for two reasons. First, there is no cheap exclusion: a domain filter of the notification
    service also filters the per channel counts which the case list rows need, and a MuSig branch in the left
    navigation handler is the code which open upstream work rewrites. Second, the authorized role button counts Bisq
    Easy mediator notifications only, so this count is the only signal in the left navigation which a MuSig agent
    gets. A later change of this rule must be deliberate. The "My open trades" tab counts these lines too, and they
    cannot be cleared from that tab. Counting only the trader channels on the tab would be cheap, but the tab and the
    MuSig button would then show different numbers; the maintainers decide both places together.
    When a mediation or arbitration request arrives, the agent's node adds the trader lines of the request to the case
    channel. Each of them, other than a protocol note of rule 6, creates a notification, and each one dated after the
    start of the application pops up while the window has no focus, so an agent can get a burst of pop ups for one
    request. Bisq Easy behaves the same. A change would consume the imported lines on import in the support module.
    - Tested by `aMessageInAChannelWhereIAmTheAgentIsCountedInTheDomain` (mediator and arbitrator).
12. A leave line notifies, and its body is the fixed text with the name of its sender, as rule 5 of
    [Chat notifications](../chat/notifications.md) says. It is not a protocol note, so the key check of rule 6 does not
    apply to it. The peer sends it when they close a finished trade first, and an agent sends it when they leave a
    case. It is a statement of its sender, like a log line (rule 5).
    - Tested by `aLeaveLineOfThePeerNamesThePeer`, `aForgedLeaveLineNamesOnlyItsSenderAndTheNextLineNotifies`,
      `theProfileInALeaveLineDoesNotNameItsSender` and `aLeaveLineOfASenderWithoutALocalProfileShowsNoName`.

### Where the count shows

1. The MuSig button of the left navigation shows the number of unread trade chat notifications of all MuSig trades.
   - The mapping is tested by `NavigationUtilTest.aMuSigTradeChatNotificationBelongsToTheMuSigButton` and
     `theMuSigButtonAndItsOpenTradesTabCountTheMuSigTradeChat`. The badge of the button is visible only while it has
     notifications (`BadgeTest.theBadgeIsVisibleOnlyWhileItShowsAText` and
     `LeftNavAutomationBinderTest.theBadgeOfAButtonIsVisibleOnlyWhileItHasNotifications`); the harness scenario waits
     for it after a line of the peer arrives.
2. The "My open trades" tab of the MuSig tab bar shows the same number. The tab sets its number when the MuSig screen
   opens and on each change, so a number that dropped while another screen was shown is not stale.
   The tab is updated on the JavaFX thread, also when the change comes from another thread.
   - Tested by `MuSigControllerTest.theTabShowsTheCountAtActivation`, `aChangedMuSigNotificationUpdatesTheTab`,
     `aNotificationOfAnotherDomainDoesNotTouchTheTab` and `aNotificationFromAnotherThreadUpdatesTheTabOnTheFxThread`.
3. The row of the trade in the open trades list shows the number of the peer and the number of the mediator
   separately. Each number counts the unread lines of its sender, and both are counted again from the channel at each
   change, so a row shows both numbers at once, and a channel which was read leaves none. The mediator has a column in
   the list only while a trade is in mediation. The arbitrator has none, so a line of the arbitrator counts with the
   lines of the peer. While the column is not shown, an unread line of a mediator shows on no row, because the number
   of the peer does not include it. An example is the leave line of
   the mediator after its trade went to arbitration. The tab and the left navigation still count the line until the
   chat of the trade is read.
   - Tested by `MuSigPendingTradeListItemNotificationsTest`: `aRowBuiltWithUnreadLinesOfBothShowsTheLinesOfEach`,
     `newLinesOfBothAreCountedForTheirSender`, `aReadChannelLeavesNoCount`,
     `aChannelReadRightAfterItsLinesArrivedLeavesNoCount`, `aLineOfAnotherTradeIsNotCounted`,
     `aLineOfTheArbitratorIsCountedWithTheLinesOfThePeer` and `theCountsChangeOnTheFxThread`, by
     `MuSigPendingTradeListItemTest` (whether a line is from the mediator), and shown in the harness captures of the
     open trades list.
4. The badge is a number. It does not depend on colour, so it is readable without colour vision. At 0 the badge is
   hidden, so no number is shown.
   - Tested by `MuSigControllerTest.aConsumedNotificationSetsTheCountToZero` (the tab is set to 0) and
     `TabViewAutomationBinderTest.theBadgeOfATabIsVisibleOnlyWhileItHasNotifications` (a tab hides its badge at 0).
5. The green selection marker under the selected tab follows the width of the tab when its badge shows or hides, also
   with animations. Only the last of several quick changes moves the marker, and a tab bar which is no longer shown
   gets no late marker update.
   - Tested by `TabViewSelectionMarkerTest.theMarkerFollowsTheWidthOfTheSelectedTabWhenItsBadgeShowsAndHides`,
     `withAnimationsTheMarkerEndsWithTheWidthOfTheTabWhoseBadgeShowedRightAfterItsSelection` and
     `aViewDetachedRightAfterAWidthChangeOfTheSelectedTabGetsNoMarkerUpdate`.
6. The badges of Bisq Easy are not changed. The MuSig badge in the left navigation has the default badge style, not
   the green style of the Bisq Easy trade badge; the style is a design decision for the maintainers.
   - Tested by `NavigationUtilTest.theBisqEasyMappingsAreUnchanged`.

### Known limitations

1. Selecting a trade consumes all unread lines of its chat, also when the chat is not on the screen. The chat is below
   the trade state: in a window of 1440x900 only the top of its header shows, at 1024x730 not even that. A user who
   follows the badge to "My open trades" sees the badges disappear and has to scroll down to read the line. The list of
   the chat messages consumes on selection, and Bisq Easy shares that code, so this specification does not change when
   a channel is consumed. Whether a line is consumed only once the chat list is in the visible part, or the screen
   scrolls to the chat or marks its header, is a decision of the maintainers for both protocols.

## Offerbook new-offer notifications

Not implemented. This section fixes the rules for a later change, so that it can be built in one small step when the
maintainers ask for it.

### Rules

1. The Buy, Sell, All offers and My offers buttons of the offerbook do not narrow the notification. They are a filter
   of the view, stored as a setting of the desktop view. A domain service must not read a setting of a view, and a
   filter set weeks ago must not silently hide notifications. The visit of the offerbook page consumes the
   notification anyway.
2. The favourite markets are the scope. The user marks at most five favourite markets with the star in the market
   list. There are about 150 fiat markets plus crypto markets, so a notification for every new offer in every market
   would be noise. With no favourite market, the user gets no new-offer notification. The set of favourite markets is
   shared with the Bisq Easy offerbook: a change in one offerbook changes the scope of the other. A separate set would
   be a new persisted setting.
3. Only offers of other makers count: not the user's own offers and not offers of ignored users.
4. Only offers which arrived after the application started or after the offerbook was last open count. The offers
   which the offerbook loads at start are not new.
5. The count is derived from the live set of offers and is not stored. An offer that is removed lowers the count. So
   no entry can stay after the offer was removed while the user was offline, and no old offer can become new again
   after a restart. Nothing needs pruning, migration or rollback.
6. The count shows as a badge only, on the offerbook tab and on the row of the favourite market. It makes no desktop
   pop up and no mobile push, and it does not use the left navigation, which is for items the user has to act on.
7. Opening the offerbook clears the count.
8. The global notification setting OFF or MENTION silences the count.

### What the implementation must not do

1. Add a persisted `ChatChannelDomain` value. The enum value is stored and sent over the network.
2. Change the constructor of `ChatService`. Bisq mobile calls it.
3. Edit the notification handler of the left navigation controller. Open upstream work rewrites that method.

## Related upstream work

- bisq2#5172 (open) adds MuSig offerbook notifications and MuSig trade chat notifications in a different design. It
  overlaps the trade chat subscription, the navigation mapping, the trade id of a notification and the MuSig tab bar.
- bisq2#5123 (open) adds notifications for the moderator and mediator roles and rewrites the left navigation
  notification handler.
