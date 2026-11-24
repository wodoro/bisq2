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

package bisq.offer.mu_sig;

import bisq.common.monetary.PriceQuote;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.proto.ProtoResolver;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.proto.UnresolvableProtobufMessageException;
import bisq.common.util.StringUtils;
import bisq.offer.Offer;
import bisq.persistence.PersistableStore;
import com.google.protobuf.InvalidProtocolBufferException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static com.google.common.base.Preconditions.checkArgument;

@NoArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
final class MyMuSigOffersStore implements PersistableStore<MyMuSigOffersStore> {
    // ObservableSet use concurrent set implementation
    private final ObservableSet<MuSigOffer> offers = new ObservableSet<>();
    private final ObservableSet<String> deactivatedOfferIds = new ObservableSet<>();
    // Offer id to trigger price; local only (trigger-price.md rules 7 to 10)
    private final Map<String, PriceQuote> triggerPrices = new ConcurrentHashMap<>();

    private MyMuSigOffersStore(Set<MuSigOffer> offers,
                               Set<String> deactivatedOfferIds,
                               Map<String, PriceQuote> triggerPrices) {
        this.offers.addAll(offers);
        this.deactivatedOfferIds.addAll(deactivatedOfferIds);
        this.triggerPrices.putAll(triggerPrices);
    }

    // A thread-safe shallow copy, which WriteWithoutDropPersistenceClient relies on, as it can copy on the persistence
    // thread. Under the lock of removeOffer, so a copy never holds half of a removal
    @Override
    public synchronized MyMuSigOffersStore getClone() {
        return new MyMuSigOffersStore(Set.copyOf(offers), Set.copyOf(deactivatedOfferIds), Map.copyOf(triggerPrices));
    }

    @Override
    public void applyPersisted(MyMuSigOffersStore persisted) {
        synchronized (this) {
            offers.setAll(persisted.getOffers());
            Set<String> allOfferIds = offers.stream().map(Offer::getId).collect(Collectors.toSet());
            // We filter out orphaned deactivatedOfferIds
            deactivatedOfferIds.setAll(persisted.getDeactivatedOfferIds().stream()
                    .filter(allOfferIds::contains)
                    .collect(Collectors.toSet()));
            // Rule 9 of trigger-price.md: only trigger prices which setTriggerPrice would accept are kept
            Map<String, PriceQuote> kept = new HashMap<>();
            List<String> droppedOfferIds = new ArrayList<>();
            int numOrphaned = 0;
            for (Map.Entry<String, PriceQuote> entry : persisted.triggerPrices.entrySet()) {
                Optional<MuSigOffer> offer = findOffer(entry.getKey());
                if (offer.isEmpty()) {
                    numOrphaned++;
                } else if (isValidTriggerPrice(offer.get(), entry.getValue())) {
                    kept.put(entry.getKey(), entry.getValue());
                } else {
                    droppedOfferIds.add(StringUtils.sanitizeForLog(entry.getKey()));
                }
            }
            if (numOrphaned > 0) {
                log.info("Dropped {} stored trigger prices of offers which are not in My offers", numOrphaned);
            }
            // The protection which the maker set is lost, so this is a warning; the value is never logged
            if (!droppedOfferIds.isEmpty()) {
                Collections.sort(droppedOfferIds);
                log.warn("Dropped the stored trigger prices of my MuSig offers with a fixed price, another market or a "
                                + "price which is not positive. These offers have no trigger price now. offerIds={}",
                        droppedOfferIds);
            }
            triggerPrices.clear();
            triggerPrices.putAll(kept);
        }
    }

    @Override
    public bisq.offer.protobuf.MyMuSigOffersStore.Builder getBuilder(boolean serializeForHash) {
        synchronized (this) {
            return bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                    .addAllOffers(offers.stream()
                            .map(e -> e.toProto(serializeForHash))
                            .collect(Collectors.toList()))
                    .addAllDeactivatedOfferIds(new ArrayList<>(deactivatedOfferIds))
                    .addAllTriggerPrices(triggerPrices.entrySet().stream()
                            .sorted(Map.Entry.comparingByKey())
                            .map(entry -> bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                                    .setOfferId(entry.getKey())
                                    .setTriggerPrice(entry.getValue().toProto(serializeForHash))
                                    .build())
                            .collect(Collectors.toList()));
        }
    }

    @Override
    public bisq.offer.protobuf.MyMuSigOffersStore toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MyMuSigOffersStore fromProto(bisq.offer.protobuf.MyMuSigOffersStore proto)
            throws UnresolvableProtobufException {
        try {
            return new MyMuSigOffersStore(ProtobufUtils.fromProtoStreamSkippingInvalid(proto.getOffersList(),
                            MuSigOffer::fromProto).collect(Collectors.toSet()),
                    new HashSet<>(proto.getDeactivatedOfferIdsList()),
                    ProtobufUtils.fromProtoStreamSkippingInvalid(proto.getTriggerPricesList(),
                                    MyMuSigOffersStore::triggerPriceFromProto,
                                    skipped -> log.warn("Dropped a stored trigger price which cannot be read. Its "
                                                    + "offer has no trigger price now. offerId={}",
                                            StringUtils.sanitizeForLog(skipped.getOfferId())))
                            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                                    (first, second) -> first)));
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public ProtoResolver<PersistableStore<?>> getResolver() {
        return any -> {
            try {
                return fromProto(any.unpack(bisq.offer.protobuf.MyMuSigOffersStore.class));
            } catch (InvalidProtocolBufferException e) {
                throw new UnresolvableProtobufMessageException(e);
            }
        };
    }

    private static Map.Entry<String, PriceQuote> triggerPriceFromProto(bisq.offer.protobuf.MuSigOfferTriggerPrice proto)
            throws UnresolvableProtobufException {
        checkArgument(!proto.getOfferId().isEmpty(), "offerId must not be empty");
        checkArgument(proto.hasTriggerPrice(), "triggerPrice must be set");
        return Map.entry(proto.getOfferId(), PriceQuote.fromProto(proto.getTriggerPrice()));
    }

    private static boolean isValidTriggerPrice(MuSigOffer offer, PriceQuote triggerPrice) {
        return TriggerPrice.findRefusal(offer, triggerPrice, Optional.empty()).isEmpty();
    }

    private Optional<MuSigOffer> findOffer(String offerId) {
        return offers.stream().filter(offer -> offer.getId().equals(offerId)).findAny();
    }

    void addOffer(MuSigOffer offer) {
        offers.add(offer);
    }

    // The trigger price first, as the observers of the offers read it. Under the lock of getBuilder, so that no written
    // store holds one without the other
    synchronized void addOffer(MuSigOffer offer, PriceQuote triggerPrice) {
        checkArgument(isValidTriggerPrice(offer, triggerPrice),
                "The trigger price is not valid for the offer. offerId=%s", offer.getId());
        triggerPrices.put(offer.getId(), triggerPrice);
        offers.add(offer);
    }

    // Under the lock of removeOffer, so a removed offer is never activated. Returns whether the offer is activated.
    synchronized boolean activateOffer(MuSigOffer offer) {
        if (!offers.contains(offer)) {
            return false;
        }
        deactivatedOfferIds.remove(offer.getId());
        return true;
    }

    void deactivateOffer(MuSigOffer offer) {
        deactivatedOfferIds.add(offer.getId());
    }

    synchronized void removeOffer(MuSigOffer offer) {
        offers.remove(offer);
        deactivateOffer(offer);
        triggerPrices.remove(offer.getId());
    }

    // Under the lock of removeOffer, so a trigger price is never kept for a removed offer. Returns whether it is stored.
    synchronized boolean setTriggerPrice(MuSigOffer offer, PriceQuote triggerPrice) {
        if (!offers.contains(offer) || !isValidTriggerPrice(offer, triggerPrice)) {
            return false;
        }
        triggerPrices.put(offer.getId(), triggerPrice);
        return true;
    }

    synchronized boolean clearTriggerPrice(MuSigOffer offer) {
        return triggerPrices.remove(offer.getId()) != null;
    }

    Optional<PriceQuote> findTriggerPrice(String offerId) {
        return Optional.ofNullable(triggerPrices.get(offerId));
    }

    synchronized Set<MuSigOffer> getActivatedOffers() {
        return offers.stream()
                .filter(offer -> !deactivatedOfferIds.contains(offer.getId()))
                .collect(Collectors.toUnmodifiableSet());
    }

    ReadOnlyObservableSet<MuSigOffer> getOffersAsObservableSet() {
        return offers;
    }

    Set<MuSigOffer> getOffers() {
        return offers.getUnmodifiableSet();
    }

    ReadOnlyObservableSet<String> getDeactivatedOfferIdsAsObservableSet() {
        return deactivatedOfferIds;
    }

    Set<String> getDeactivatedOfferIds() {
        return deactivatedOfferIds.getUnmodifiableSet();
    }
}