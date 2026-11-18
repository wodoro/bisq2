# Peer error reports in MuSig trades

Status: Proposed (needs maintainer ratification). Source: ADR-0009 D3 R4 and INV-0009-29 of bisq-musig
`concept/decisions`.

A trader whose trade fails sends its peer a `MuSigReportErrorMessage` with an error message, a stack trace and a
`TradeProtocolFailure`. This specification defines what the peer does with it.

## Commit point

1. A trade is past the commit point once the trader has signed the DepositTx in its daemon (`SignDepositTx`). The maker
   does it on message C and the taker on message D. Both then reach a state at or after
   `MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX`, and `MuSigTradeState.isPastCommitPoint()` holds for every
   non-final state from there on. Each state declares the flag itself; the order of the enum does not decide it.
2. From then on the peer holds a DepositTx it can publish, so the trader's funds may already be in the escrow.

## Rules

3. Before the commit point, a report ends the trade in `FAILED_AT_PEER`. No own deposit signature has left, so the
   trade can end without loss.
4. Past the commit point, a report changes no state. The trader records the peer's error data
   (`Trade.setPeersErrorData`), and every later event of the trade is processed as before. The first report is kept:
   a later report changes no data, writes no trade chat line and is logged at debug level only. Reason: the peer can
   send any number of reports past the commit point, while an honest peer whose trade failed sends one, so a later
   report must not replace it. The trader logs the peer's texts with line breaks and other control characters
   replaced.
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
   the full text in its own trade error data and log.

## Residual risks

- **The commit point is a state, not the write-ahead marker of ADR-0009 R1.** A trader that called `SignDepositTx` but
  stopped before it stored the next state is not yet past the point, so a report then still ends its trade. What removes
  it: the write-ahead marker written before `SignDepositTx` (WP-12). Who decides: the developers of bisq-musig and bisq2.
- **A report past the commit point is recorded but not yet shown as a peer problem in the open trade view.** ADR-0009
  R4 asks for that notice. What removes it: the notice in the open trade view (WP-12 readiness UX). Who decides: the
  bisq2 developers.
