# Closed MuSig trades

Status: Proposed (needs maintainer ratification). Source: BU-43 (trade history) and BT-39 (completed date) of the MuSig completion work.

When the user closes a MuSig trade, it leaves the open trades and goes to the trade history. This specification defines what the node keeps of a closed trade and when a trade counts as completed. It mirrors the closed trades of Bisq Easy.

## Close

1. Only the user closes a trade (`MuSigService.closeTrade`), from the trade screen. A trade in a final state stays an open trade until then. Only a trade in a final state can be closed: `MuSigTradeService.closeTrade` refuses a trade in another state with an `IllegalArgumentException`, so that the close never stops a running trade (its deposit observation, close timeout or step retry). A trade which is not open, because it was closed already, is left as it is: a repeated close adds no second closed trade.
2. The close stores a `MuSigClosedTrade`: the trade, the user's profile and the peer's profile of the trade channel. The peer's profile is kept, as it can leave the network after the trade.
3. The close clears the event queue of the trade's protocol before it stores the closed trade (rule 8 of [queued trade messages](../queued-trade-messages.md)). The protocol of a trade in a final state takes no event anymore (`Fsm.handle`), so no event can be queued after the clear. The close then removes the open trade as before: its protocol is retired, its deposit observation, close timeout and step retry stop.
4. The closed trade is added before the open trade is removed. A store written between the two steps contains the trade twice; at the next start the node keeps only the closed trade (`MuSigTradeService.prunePersisted`), so the trade gets no protocol (rule 7 of [trade ID](../trade-id.md)).
5. The ID of a closed trade stays in the used trade IDs (BT-09).
6. A closed trade is never opened again. Deleting closed trades is not part of this specification.

## Completed date

7. A trade is completed when it reaches `BUYER_CLOSED_TRADE`, `SELLER_CLOSED_TRADE`, `BUYER_FORCE_CLOSED_TRADE`, `SELLER_FORCE_CLOSED_TRADE` or `CUSTOM_PAYOUT_CLOSED_TRADE` (`MuSigTrade.isCompleted`). `FAILED` and `FAILED_AT_PEER` are final but not completed: a failed trade has no completed date.
8. The trade sets its completed date (`tradeCompletedDate`) at the transition from a state which is not final into a completed state, to the time of that transition. It is set once.
9. A stored trade is created in its stored state; that is no transition. It keeps its stored completed date, and a stored completed trade without one gets none. Up to this change the trade screen set the date when it first showed the closed state, so trades of earlier builds have that date or none.

## Persistence and compatibility

10. The closed trades are field 3 of `MuSigTradeStore` (`repeated MuSigClosedTrade closedTrades`). The last release (v2.1.13) knows field 1 only, so the field is new. A build without it ignores the field and drops it at its next write: the history of a downgraded node is lost, its open trades are not.
11. A closed trade which cannot be read is skipped and logged without its data; the other trades load, as for an unreadable open trade (rule 4 of [validation at parsing](../../network/validation-at-parsing.md)).
12. The store writes the closed trades sorted by trade ID, so the same store gives the same bytes.

## Privacy

13. A closed trade keeps the full trade, with the contract and the account data of both traders, as the Bisq Easy closed trades do. Unlike a Bisq Easy trade, a MuSig trade also holds key and signature material of the protocol, and the closed trade keeps it: per party `peersOutputPrvKeyShare`, `myPartialSignaturesMessage`, `peersPartialSignatures`, `myDepositPsbt`, `mySwapTxSignatureResponse`, `peersSwapTxSignature` and `myCloseTradeResponse`, and the trade's `Identity` with its key pair. Before closed trades existed, closing a trade removed this data from the store. It stays in the local store file only and is never sent. It can serve as evidence in a dispute about a failed trade whose deposit is not spent yet. Whether a completed trade keeps it, or a reduced trade without it, is open, as is removing data after a time (BU-21). `MuSigTradeStore.closedTrades` (field 3) and `tradeIds` (field 2) are not in v2.1.13. That release reads the store without them and writes it back without them, so a downgrade to it loses the trade history and the IDs of closed trades. The open trades stay.

## Trade history screen

14. The history tab of MuSig lists every closed trade. Its outcome is "Completed" for a completed trade (rule 7), "Failed" for `FAILED` and `FAILED_AT_PEER`, and "Closed" for any other state. Every final state of this build is completed or failed (rule 1), so "Closed" is only a fallback for a final state which a later build adds.
15. A trade is dated by its completed date, or by its take offer date when it has none.

## Open questions for ratification

- Whether a failed trade belongs in the history, or whether its close should only remove it.
- Whether the forced closes count as completed (rule 7).
- The retention of closed trades, their account data and their key and signature material (rule 13): keep it for disputes, or store a reduced trade for a completed one.
