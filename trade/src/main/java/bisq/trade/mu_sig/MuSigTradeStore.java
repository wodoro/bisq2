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
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@NoArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
final class MuSigTradeStore implements PersistableStore<MuSigTradeStore> {
    @Getter(AccessLevel.PACKAGE)
    private final ObservableHashMap<String, MuSigTrade> tradeById = new ObservableHashMap<>();
    // The ID of every trade which was added, also after the trade was closed and removed (BT-09). Guarded by this.
    private final Set<String> tradeIds = new HashSet<>();

    private MuSigTradeStore(Map<String, MuSigTrade> tradeById, Set<String> tradeIds) {
        this.tradeById.putAll(tradeById);
        this.tradeIds.addAll(tradeIds);
        // A store of a build without the field knows its open trades only
        this.tradeIds.addAll(tradeById.keySet());
    }

    @Override
    public MuSigTradeStore getClone() {
        return new MuSigTradeStore(Map.copyOf(tradeById), copyOfTradeIds());
    }

    @Override
    public void applyPersisted(MuSigTradeStore persisted) {
        tradeById.clear();
        tradeById.putAll(persisted.getTradeById());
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
                .addAllTradeIds(copyOfTradeIds().stream().sorted().toList());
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
            return new MuSigTradeStore(tradeById, tradeIds);
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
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

    // Closing a trade removes it from tradeById, so only an open trade is found
    Optional<MuSigTrade> findOpenTrade(String tradeId) {
        return Optional.ofNullable(tradeById.get(tradeId));
    }

    public Collection<MuSigTrade> getTrades() {
        return tradeById.values();
    }
}