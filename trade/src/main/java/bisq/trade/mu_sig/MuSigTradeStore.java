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

package bisq.trade.mu_sig;

import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.common.proto.ProtoResolver;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.proto.UnresolvableProtobufMessageException;
import bisq.common.util.StringUtils;
import bisq.persistence.PersistableStore;
import com.google.protobuf.InvalidProtocolBufferException;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

@NoArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
final class MuSigTradeStore implements PersistableStore<MuSigTradeStore> {
    @Getter(AccessLevel.PACKAGE)
    private final ObservableHashMap<String, MuSigTrade> tradeById = new ObservableHashMap<>();
    // The ID of every trade which was added, also after the trade was closed and removed. Guarded by this.
    private final Set<String> tradeIds = new HashSet<>();
    @Getter(AccessLevel.PACKAGE)
    private final ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
    // True if the load reduced a stored full closed trade (closed-trades.md rule 13); its file still holds the secrets
    private transient boolean closedTradesReducedAtLoad;

    private MuSigTradeStore(Map<String, MuSigTrade> tradeById, Set<String> tradeIds, Set<MuSigClosedTrade> closedTrades) {
        this(tradeById, tradeIds, closedTrades, false);
    }

    private MuSigTradeStore(Map<String, MuSigTrade> tradeById,
                            Set<String> tradeIds,
                            Set<MuSigClosedTrade> closedTrades,
                            boolean closedTradesReducedAtLoad) {
        this.closedTradesReducedAtLoad = closedTradesReducedAtLoad;
        this.tradeById.putAll(tradeById);
        this.tradeIds.addAll(tradeIds);
        // A store of a build without the field knows its open trades only
        this.tradeIds.addAll(tradeById.keySet());
        this.closedTrades.addAll(closedTrades);
        closedTrades.forEach(closedTrade -> this.tradeIds.add(closedTrade.getTradeId()));
    }

    // A thread-safe shallow copy, which WriteWithoutDropPersistenceClient relies on, as it can copy on the persistence
    // thread: it fixes which trades the store holds, and the write serializes the live trades
    @Override
    public MuSigTradeStore getClone() {
        return new MuSigTradeStore(Map.copyOf(tradeById), copyOfTradeIds(), Set.copyOf(closedTrades));
    }

    @Override
    public void applyPersisted(MuSigTradeStore persisted) {
        tradeById.clear();
        tradeById.putAll(persisted.getTradeById());
        closedTrades.setAll(persisted.getClosedTrades());
        Set<String> persistedTradeIds = persisted.copyOfTradeIds();
        synchronized (this) {
            tradeIds.clear();
            tradeIds.addAll(persistedTradeIds);
        }
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeStore.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .putAllTradeById(tradeById.entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey,
                                e -> e.getValue().toProto(serializeForHash))))
                // Sorted, so that the same store gives the same bytes
                .addAllTradeIds(copyOfTradeIds().stream().sorted().toList())
                .addAllClosedTrades(closedTrades.stream()
                        .sorted(Comparator.comparing(MuSigClosedTrade::getTradeId))
                        .map(closedTrade -> closedTrade.toProto(serializeForHash))
                        .toList());
    }

    @Override
    public bisq.trade.protobuf.MuSigTradeStore toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigTradeStore fromProto(bisq.trade.protobuf.MuSigTradeStore proto)
            throws UnresolvableProtobufException {
        try {
            // A trade of an older protocol version (for example without the burningman snapshot reference)
            // cannot be read. The next write drops it, so the id is logged to make the loss explainable.
            var tradeById = ProtobufUtils.fromProtoEntryStreamSkippingInvalid(proto.getTradeByIdMap(),
                            MuSigTrade::fromProto,
                            tradeId -> log.warn("Stored MuSig trade {} cannot be read and is not loaded",
                                    StringUtils.sanitizeForLog(tradeId)))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            // The ID of a skipped trade stays known as well
            Set<String> tradeIds = new HashSet<>(proto.getTradeIdsList());
            tradeIds.addAll(proto.getTradeByIdMap().keySet());
            AtomicBoolean closedTradesReducedAtLoad = new AtomicBoolean();
            Map<String, MuSigClosedTrade> closedTradeById = ProtobufUtils.fromProtoStreamSkippingInvalid(
                            proto.getClosedTradesList(),
                            closedTradeProto -> {
                                MuSigClosedTrade closedTrade = MuSigClosedTrade.fromProto(closedTradeProto);
                                // The stored record holds the full trade, which this build does not keep
                                if (closedTradeProto.hasTrade() && closedTrade.findDisputeEvidence().isEmpty()) {
                                    closedTradesReducedAtLoad.set(true);
                                }
                                return closedTrade;
                            },
                            MuSigTradeStore::logSkippedClosedTrade)
                    // A trade ID is closed once. If a file holds it twice, the dispute evidence is kept.
                    .collect(Collectors.toMap(MuSigClosedTrade::getTradeId, Function.identity(),
                            (first, second) -> first.findDisputeEvidence().isPresent() ? first : second));
            return new MuSigTradeStore(tradeById, tradeIds, Set.copyOf(closedTradeById.values()),
                    closedTradesReducedAtLoad.get());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    // The next write drops the record, so the ID is logged to make the loss explainable. A full record can be the
    // dispute evidence of a failed trade (closed-trades.md rule 13a), so its loss is an error.
    private static void logSkippedClosedTrade(bisq.trade.protobuf.MuSigClosedTrade skipped) {
        if (skipped.hasTrade()) {
            log.error("Stored closed MuSig trade {} (full record, possibly dispute evidence) cannot be read and is "
                    + "not loaded", StringUtils.sanitizeForLog(skipped.getTrade().getId()));
        } else {
            log.warn("Stored closed MuSig trade {} (reduced record) cannot be read and is not loaded",
                    StringUtils.sanitizeForLog(skipped.getReducedTrade().getId()));
        }
    }

    @Override
    public ProtoResolver<PersistableStore<?>> getResolver() {
        return any -> {
            try {
                return fromProto(any.unpack(bisq.trade.protobuf.MuSigTradeStore.class));
            } catch (InvalidProtocolBufferException e) {
                throw new UnresolvableProtobufMessageException(e);
            }
        };
    }

    // The open trade is added before its ID, so that a used ID without an open trade means a closed trade
    // (MuSigTradeService.isClosedTrade). A copy for a write between the two steps gets the ID from the open trades.
    void addTrade(MuSigTrade trade) {
        String tradeId = trade.getId();
        if (!tradeById.containsKey(tradeId)) {
            tradeById.put(tradeId, trade);
        }
        synchronized (this) {
            tradeIds.add(tradeId);
        }
    }

    // Also true for a trade which was closed and removed since; findOpenTrade finds only an open trade
    synchronized boolean wasTradeIdUsed(String tradeId) {
        return tradeIds.contains(tradeId);
    }

    private synchronized Set<String> copyOfTradeIds() {
        return Set.copyOf(tradeIds);
    }

    void removeTrade(String tradeId) {
        tradeById.remove(tradeId);
    }

    // The closed trade is added before the open trade is removed (MuSigTradeService.closeTrade). A copy for a write
    // between the two steps contains the trade twice instead of not at all; withoutOpenCopiesOfClosedTrades removes the
    // open copy at the next start.
    void addClosedTrade(MuSigClosedTrade closedTrade) {
        closedTrades.add(closedTrade);
    }

    // The close of a trade in one step under the lock of the store, so that of two closes which both found the trade
    // open only one moves it. Returns whether the trade was open and is moved now.
    synchronized boolean moveToClosedTrades(MuSigClosedTrade closedTrade) {
        String tradeId = closedTrade.getTradeId();
        if (!tradeById.containsKey(tradeId)) {
            return false;
        }
        addClosedTrade(closedTrade);
        removeTrade(tradeId);
        return true;
    }

    // Only the close of a trade adds a closed trade, and a trade ID is never used again, so an open trade with the ID
    // of a closed trade is such a copy
    MuSigTradeStore withoutOpenCopiesOfClosedTrades() {
        Set<String> closedTradeIds = closedTrades.stream()
                .map(MuSigClosedTrade::getTradeId)
                .collect(Collectors.toSet());
        Map<String, MuSigTrade> openTrades = tradeById.entrySet().stream()
                .filter(entry -> !closedTradeIds.contains(entry.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        if (openTrades.size() == tradeById.size()) {
            return this;
        }
        log.info("We remove {} open MuSig trades which are copies of closed trades", tradeById.size() - openTrades.size());
        return new MuSigTradeStore(openTrades, copyOfTradeIds(), Set.copyOf(closedTrades), closedTradesReducedAtLoad);
    }

    // True without an open trade, without dispute evidence and without a used trade ID that has no loaded record: the
    // store then holds no key or signature material, and the backups hold no trade which only they still have
    // (closed-trades.md rule 13c). A trade leaves the open trades only by its close, so a used ID without an open or
    // closed trade belongs to a record which a load could not read and the next write dropped.
    boolean holdsHistoryOnly() {
        if (!tradeById.isEmpty() || closedTrades.stream()
                .anyMatch(closedTrade -> closedTrade.findDisputeEvidence().isPresent())) {
            return false;
        }
        Set<String> closedTradeIds = closedTrades.stream()
                .map(MuSigClosedTrade::getTradeId)
                .collect(Collectors.toSet());
        return closedTradeIds.containsAll(copyOfTradeIds());
    }

    // Read by MuSigTradeService after the load, so that the reduced store is written at once
    boolean hasClosedTradesReducedAtLoad() {
        return closedTradesReducedAtLoad;
    }

    // Closing a trade removes it from tradeById, so only an open trade is found
    Optional<MuSigTrade> findOpenTrade(String tradeId) {
        return Optional.ofNullable(tradeById.get(tradeId));
    }

    public Collection<MuSigTrade> getTrades() {
        return tradeById.values();
    }
}