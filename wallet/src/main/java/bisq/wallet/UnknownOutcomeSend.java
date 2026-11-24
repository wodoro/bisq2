/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.wallet;

import bisq.common.mu_sig.MusigdReason;
import bisq.wallet.vo.Transaction;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A payment whose SendToAddress ended without a known outcome and where the check of it stands, or one which the daemon
 * recorded but could not broadcast, which is settled at once (wallet-state.md, Broadcast failure of a send rules 3 and
 * 8). While it blocks, WalletService refuses another send, so that a second payment cannot go out while the first may
 * still pay. It holds what the check needs and never the password.
 *
 * @param id             distinguishes the sends of a session, so that a late answer of a check never changes a newer
 *                       one
 * @param address        the address of the request
 * @param amount         the amount of the request in satoshis
 * @param startNanos     the monotonic time just before the request was handed to the channel
 * @param txIdsBefore    the transaction ids which the wallet listed just before the request
 * @param earlier        an earlier send of the same payment which can still confirm
 * @param phase          where the check stands
 * @param candidateTxIds the transactions which can be this payment, as the last check found them, sorted; for a settled
 *                       phase other than NOT_SENT every transaction which can still confirm
 * @param foundTxIds     every transaction which a check of this send found, also one which a later check no longer lists
 * @param failure        why the last check did not decide, for CHECK_FAILED and RECORDED
 */
public record UnknownOutcomeSend(long id,
                                 String address,
                                 long amount,
                                 long startNanos,
                                 Set<String> txIdsBefore,
                                 Optional<UnknownOutcomeSend> earlier,
                                 Phase phase,
                                 List<String> candidateTxIds,
                                 Set<String> foundTxIds,
                                 Optional<Throwable> failure) {
    private static final Pattern BECH32 = Pattern.compile("^(?i)(bc|tb|bcrt)1[0-9a-z]+$");

    public enum Phase {
        CHECKING(Kind.PENDING),
        // The wallet is not open or has not completed its sync: ListTransactions would wait for the wallet lock which
        // the sync holds. The check starts once the wallet reports that it is synced.
        WAITING_FOR_SYNC(Kind.PENDING),
        // The daemon's wait limit for the send has not passed, so the send may still record. No candidate yet, or one
        // which can be the transaction of the earlier send.
        WAITING_FOR_WAIT_LIMIT(Kind.PENDING),
        // A call of the check failed, or the rebroadcast of the candidate ended with a reason which the app does not
        // map. The check runs again on request, and after the wallet completed a sync if no daemon answered it.
        CHECK_FAILED(Kind.BLOCKED),
        // More than one listed transaction can be this payment
        SEVERAL_CANDIDATES(Kind.BLOCKED),
        // The wallet holds the candidate, but its rebroadcast failed (BROADCAST_FAILED). Broadcast failure of a send
        // rules 3 and 4: the rebroadcast stays the way to send it.
        RECORDED(Kind.BLOCKED),
        // The payment was not made. Another send of it needs a confirmation.
        NOT_SENT(Kind.SETTLED),
        // The wallet listed a candidate, but no longer tracks it (ILLEGAL_STATE, or a candidate of an earlier check
        // which is gone). The payment may still confirm, so another send of it can pay twice.
        NO_LONGER_TRACKED(Kind.SETTLED),
        // The wallet recorded the payment, and a broadcast of it failed, so it may still confirm: the daemon named its
        // transaction when it answered the send, or the user stopped waiting for a recorded one.
        RECORDED_UNBLOCKED(Kind.SETTLED),
        // Nothing is known of the payment, as the user stopped waiting or the wallet was restored from its seed
        // words, or different things of it and of the earlier send. It may still be made.
        OUTCOME_UNKNOWN(Kind.SETTLED),
        // The candidate reached the network and is not confirmed
        SENT(Kind.RESOLVED),
        // The candidate, or each of several
        CONFIRMED(Kind.RESOLVED);

        private final Kind kind;

        Phase(Kind kind) {
            this.kind = kind;
        }

        public boolean blocksSend() {
            return kind == Kind.PENDING || kind == Kind.BLOCKED;
        }

        // The check has an answer which the user should see; a pending check has none yet
        public boolean isAnswered() {
            return kind != Kind.PENDING;
        }

        // The user can ask for the check again. Of several candidates one can be gone later, for example replaced.
        public boolean isCheckable() {
            return kind == Kind.BLOCKED;
        }

        // The wait can last for long, so the user can end it (WalletService.stopWaitingForUnknownOutcomeSend). A check
        // which runs, or waits for the wait limit, ends by itself.
        public boolean canStopWaiting() {
            return kind == Kind.BLOCKED || this == WAITING_FOR_SYNC;
        }

        // The payment was made
        public boolean isResolved() {
            return kind == Kind.RESOLVED;
        }

        private enum Kind {
            PENDING,
            BLOCKED,
            SETTLED,
            RESOLVED
        }
    }

    public UnknownOutcomeSend {
        txIdsBefore = Set.copyOf(txIdsBefore);
        candidateTxIds = List.copyOf(candidateTxIds);
        foundTxIds = Set.copyOf(foundTxIds);
    }

    // A send whose request just ended without a known outcome
    static UnknownOutcomeSend startCheck(long id, String address, long amount, long startNanos, Set<String> txIdsBefore) {
        return new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, Optional.empty(), Phase.CHECKING,
                List.of(), Set.of(), Optional.empty());
    }

    // A payment which the daemon recorded under the given transaction id, but could not broadcast
    static UnknownOutcomeSend recorded(long id,
                                       String address,
                                       long amount,
                                       long startNanos,
                                       Set<String> txIdsBefore,
                                       String txId) {
        return new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, Optional.empty(),
                Phase.RECORDED_UNBLOCKED, List.of(txId), Set.of(txId), Optional.empty());
    }

    public boolean blocksSend() {
        return phase.blocksSend();
    }

    // Settled, so the user decides: another send must name this one as confirmed
    public boolean needsConfirmation() {
        return phase.kind == Phase.Kind.SETTLED;
    }

    // Settled, and not known to be unsent
    public boolean mayStillConfirm() {
        return needsConfirmation() && phase != Phase.NOT_SENT;
    }

    public boolean isPaymentOf(String address, long amount) {
        return this.amount == amount && isPaymentTo(address);
    }

    public boolean isPaymentTo(String address) {
        return canonicalAddress(this.address).equals(canonicalAddress(address));
    }

    /**
     * The listed transactions which can be this payment, sorted by their id. A candidate was not listed before the send,
     * is not incoming, and has an output which pays the amount to the address. The amount of the transaction is not
     * compared, as it includes the fee, and its date is not read: a confirmed one is dated by its block, which can lie
     * before the start of the send.
     */
    public List<Transaction> findCandidates(Collection<Transaction> transactions) {
        String requested = canonicalAddress(address);
        return transactions.stream()
                .filter(tx -> !txIdsBefore.contains(tx.getTxId()))
                .filter(tx -> !tx.isIncoming())
                .filter(tx -> tx.getOutputs().stream().anyMatch(output -> output.getValue() == amount
                        && canonicalAddress(output.getAddress()).equals(requested)))
                .distinct()
                .sorted(Comparator.comparing(Transaction::getTxId))
                .toList();
    }

    // Without a daemon answer the check can run again by itself once the wallet is synced. A rebroadcast which the
    // daemon answered is not repeated without a request of the user.
    boolean checksAgainAfterSync() {
        if (phase == Phase.WAITING_FOR_SYNC) {
            return true;
        }
        return phase == Phase.CHECK_FAILED && failure
                .flatMap(WalletCallOutcome::findWalletException)
                .flatMap(WalletException::getDaemonReason)
                .filter(reason -> reason != MusigdReason.WALLET_NOT_OPEN)
                .isEmpty();
    }

    // bech32 is case-insensitive, base58 is not; the daemon lists bech32 in lower case. The rules of the validators do not
    // fit: BitcoinAddressValidation takes mainnet addresses only, and a held send can pay on a test network.
    private static String canonicalAddress(String address) {
        String trimmed = address.trim();
        return BECH32.matcher(trimmed).matches() ? trimmed.toLowerCase(Locale.ROOT) : trimmed;
    }

    // This send, held after an earlier one of the same payment. If the earlier one can still confirm, no check of this
    // send may call the payment not sent, also if the earlier one has no known transaction, as after a restore.
    UnknownOutcomeSend after(UnknownOutcomeSend earlier) {
        return earlier.mayStillConfirm()
                ? new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, Optional.of(earlier), phase,
                candidateTxIds, foundTxIds, failure)
                : this;
    }

    // The wallet does not hold the payment, with the given candidates as the last ones. That is no proof that it was
    // not sent if a check found a candidate, which it may have broadcast, or if an earlier send of it can still confirm.
    UnknownOutcomeSend notHeld(List<String> candidates) {
        if (!foundTxIds.isEmpty()) {
            return noLongerTracked(candidates);
        }
        return earlier.map(send -> settledAs(send.phase, candidates))
                .orElseGet(() -> with(Phase.NOT_SENT, candidates, Optional.empty()));
    }

    UnknownOutcomeSend noLongerTracked(List<String> candidates) {
        return settledAs(Phase.NO_LONGER_TRACKED, candidates);
    }

    // The wallet cannot tell any more what became of the payment
    UnknownOutcomeSend outcomeUnknown() {
        return settledAs(Phase.OUTCOME_UNKNOWN, candidateTxIds);
    }

    // The user stopped waiting, so nothing is known beyond what the last check found
    UnknownOutcomeSend waitStopped() {
        return phase == Phase.RECORDED ? settledAs(Phase.RECORDED_UNBLOCKED, candidateTxIds) : outcomeUnknown();
    }

    // Names every transaction which can still confirm: the candidates of this check, of the checks before it and of the
    // earlier send. A phase which says something else of the earlier send says too much of the two.
    private UnknownOutcomeSend settledAs(Phase phase, List<String> candidates) {
        List<String> txIds = sorted(Stream.concat(candidates.stream(), knownTxIds().stream()));
        boolean sameForTheEarlier = earlier.map(send -> send.phase == phase).orElse(true);
        return with(sameForTheEarlier ? phase : Phase.OUTCOME_UNKNOWN, txIds, Optional.empty());
    }

    // Every transaction which can be this payment or the earlier send, as far as a check found it, sorted
    public List<String> knownTxIds() {
        List<String> earlierTxIds = earlier.map(UnknownOutcomeSend::candidateTxIds).orElse(List.of());
        return sorted(Stream.of(candidateTxIds, foundTxIds, earlierTxIds).flatMap(Collection::stream));
    }

    // Those which are not of the last answer, for example as they left the list. Each may still confirm.
    public List<String> otherTxIds() {
        return knownTxIds().stream().filter(txId -> !candidateTxIds.contains(txId)).toList();
    }

    // This settled send after a confirmed retry which the daemon recorded, but could not broadcast. A new id, as the
    // user has not confirmed the transaction of the retry.
    UnknownOutcomeSend withRecordedRetry(long id, String txId) {
        List<String> txIds = sorted(Stream.concat(mayStillConfirm() ? candidateTxIds.stream() : Stream.empty(),
                Stream.of(txId)));
        Phase recorded = phase == Phase.OUTCOME_UNKNOWN ? phase : Phase.RECORDED_UNBLOCKED;
        return new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, earlier, recorded, txIds,
                Set.copyOf(txIds), Optional.empty());
    }

    // This settled send with transactions which a later list shows and which no text of it names. They can be the
    // payment, so it is not known to be unsent or gone. A new id, as the user has not confirmed them.
    UnknownOutcomeSend withListed(long id, List<String> listedTxIds) {
        List<String> txIds = sorted(Stream.concat(mayStillConfirm() ? candidateTxIds.stream() : Stream.empty(),
                listedTxIds.stream()));
        Phase listed = phase == Phase.RECORDED_UNBLOCKED ? phase : Phase.OUTCOME_UNKNOWN;
        return new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, earlier, listed, txIds,
                Set.copyOf(txIds), Optional.empty());
    }

    private static List<String> sorted(Stream<String> txIds) {
        return txIds.distinct().sorted().toList();
    }

    // The check did not look for candidates, so those of the check before stay
    UnknownOutcomeSend with(Phase phase, Optional<Throwable> failure) {
        return with(phase, candidateTxIds, failure);
    }

    UnknownOutcomeSend with(Phase phase, List<String> candidateTxIds, Optional<Throwable> failure) {
        Set<String> found = Stream.of(foundTxIds, candidateTxIds)
                .flatMap(Collection::stream)
                .collect(Collectors.toUnmodifiableSet());
        return new UnknownOutcomeSend(id, address, amount, startNanos, txIdsBefore, earlier, phase, candidateTxIds, found,
                failure);
    }
}
