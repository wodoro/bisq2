# Peer error reports in MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0009 D3 R4 and INV-0009-29 of bisq-musig
`concept/decisions`.

A trader whose trade fails sends its peer a `MuSigReportErrorMessage` with an error message, a stack trace and a
`TradeProtocolFailure`. This specification defines what the peer does with it.

## Commit point

1. A trade is past the commit point once the trader may have signed the DepositTx in its daemon (`SignDepositTx`).
   The maker does it on message C and the taker on message D. Right before the first `SignDepositTx` call the trader
   writes the write-ahead marker (`MuSigTrade` field 5) to disk (ADR-0009 R1, see `step-failures.md`). From the marker
   on `MuSigTrade.isCommitted()` holds. The states at or after
   `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX` declare the flag themselves
   (`MuSigTradeState.isPastCommitPoint()`); the order of the enum does not decide it.
2. From then on the peer may hold a DepositTx it can publish, so the trader's funds may already be in the escrow.

## Rules

3. Before the commit point, a report ends the trade in `FAILED_AT_PEER`. No own deposit signature has left, so the
   trade can end without loss.
4. Past the commit point, a report changes no state. This also holds for a trade with the marker whose state is still
   before the commit point: the protocol applies such a report as `MuSigPeerErrorReportAfterMarkerEvent`, which stays
   in the state. The trader records the peer's error data
   (`Trade.setPeersErrorData`), and every later event of the trade is processed as before. The first report is kept:
   a later report changes no data, writes no trade chat line and is logged at debug level only. Reason: the peer can
   send any number of reports past the commit point, while an honest peer whose trade failed sends one, so a later
   report must not replace it. The trader logs the peer's texts with line breaks and other control characters
   replaced. If the first write of the marker fails (not only times out), the marker is taken back
   (`step-failures.md` rule 24); a report which was recorded meanwhile then ends the setup as by rule 3, in `FAILED`
   through the failure policy, instead of a retry which would sign for a peer whose trade failed.
5. The same rules apply to all four MuSig protocols (buyer or seller, maker or taker).
6. Only the trade peer can deliver a report: the trade message handler requires the trade ID and the peer's network ID.

## Content of a sent report

7. For a failed musigd call the error message names the status code, the reason and the outcome of the daemon's
   error detail. It does not contain the daemon's description, which can name local wallet or host state (amounts,
   paths, store condition) that a peer could provoke and read. The trader keeps the full text in its own trade error
   data and log. The stack trace holds class names and lines only (`ExceptionUtil.getSafeStackTraceAsString`).
8. For any other failure the error message is the root cause message only for a protocol check: an
   `IllegalArgumentException` or `IllegalStateException` (exactly these classes, as thrown by the precondition checks)
   or a `TradeProtocolException`. Every other failure, such as an I/O, persistence or parser error, can name paths or
   host state that a peer could provoke, so the peer gets "Local failure: " and the class name only. The trader keeps
   the full text in its own trade error data and log. The exception is a failed write of the trade store whose cause is
   no file system error: its message can hold values of the store (`store-write-results.md`, "Failed writes"), so the
   own data and log keep the type and the stack trace of the cause only, and the peer gets the class name of the failed
   write (`FailedStoreWriteException`) in place of the one of the cause.

## Residual risks

- **A report past the commit point is recorded but not yet shown as a peer problem in the open trade view.** ADR-0009
  R4 asks for that notice. What removes it: the notice in the open trade view (WP-12 readiness UX). Who decides: the
  bisq2 developers.
- **The report is more detailed than ADR-0009 D3 asks.** D3 gives the peer one of two categories and no reason name
  or stack trace. A FAIL still sends the reason and the outcome in the text (rule 7) and a stack trace of class names
  and lines. Since a refused step from the marker on is dropped (`step-failures.md` rule 6), only a trade whose
  DepositTx the daemon never signed sends a report: before the commit point, or with the marker when the daemon
  ended the setup. The first holds as far as the trade store shows: a store older than the write of the marker can
  hold a trade before the commit point which the daemon signed (`mu-sig-pending-setups.md`, limitations). Why it is not removed now: the message format is the one of earlier releases, and a
  change belongs to the next protocol version. What removes it: the two categories of D3 in the next change of
  `MuSigReportErrorMessage`. Who decides: the bisq2 developers.
