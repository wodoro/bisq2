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

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Rules 8 to 10 of docs/specifications/offer/mu-sig/trigger-price.md
class MyMuSigOffersStoreTriggerPriceTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final PriceQuote TRIGGER = PriceQuote.fromFiatPrice(60_000, "USD");
    private static final NetworkId MAKER_NETWORK_ID = new NetworkId(new AddressByTransportTypeMap(
            Map.of(TransportType.CLEAR, Address.from("127.0.0.1", 9999))),
            new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "maker"));

    private final MuSigOffer marketOffer = offer("market-offer", new MarketPriceSpec());
    private final MuSigOffer floatOffer = offer("float-offer", new FloatPriceSpec(0.01));
    private final MuSigOffer fixedOffer = offer("fixed-offer", new FixPriceSpec(PriceQuote.fromFiatPrice(65_000, "USD")));

    @Test
    void aStoreWrittenWithoutTheFieldLoadsWithoutTriggerPrices() throws Exception {
        bisq.offer.protobuf.MyMuSigOffersStore proto = bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                .addOffers(marketOffer.toProto(false))
                .build();

        MyMuSigOffersStore store = load(proto);

        assertThat(store.getOffers()).containsExactly(marketOffer);
        assertThat(store.findTriggerPrice(marketOffer.getId())).isEmpty();
    }

    @Test
    void twoTriggerPricesSurviveARoundTrip() throws Exception {
        MyMuSigOffersStore store = storeWith(marketOffer, floatOffer);
        PriceQuote otherTrigger = PriceQuote.fromFiatPrice(70_000, "USD");
        assertThat(store.setTriggerPrice(marketOffer, TRIGGER)).isTrue();
        assertThat(store.setTriggerPrice(floatOffer, otherTrigger)).isTrue();

        MyMuSigOffersStore loaded = load(store.toProto(false));

        assertThat(loaded.findTriggerPrice(marketOffer.getId())).contains(TRIGGER);
        assertThat(loaded.findTriggerPrice(floatOffer.getId())).contains(otherTrigger);
        // The entries are written in the order of the offer ids, so equal stores write equal bytes
        assertThat(loaded.toProto(false).getTriggerPricesList())
                .extracting(bisq.offer.protobuf.MuSigOfferTriggerPrice::getOfferId)
                .containsExactly(floatOffer.getId(), marketOffer.getId());
    }

    @Test
    void removingAnOfferRemovesItsTriggerPrice() {
        MyMuSigOffersStore store = storeWith(marketOffer);
        store.setTriggerPrice(marketOffer, TRIGGER);

        store.removeOffer(marketOffer);

        assertThat(store.findTriggerPrice(marketOffer.getId())).isEmpty();
        assertThat(store.toProto(false).getTriggerPricesList()).isEmpty();
    }

    // My offers lists a deactivated offer after a restart, with its trigger price, so the store keeps both
    @Test
    void aDeactivatedOfferAndItsTriggerPriceSurviveAReload() throws Exception {
        MyMuSigOffersStore store = storeWith(marketOffer, floatOffer);
        assertThat(store.setTriggerPrice(marketOffer, TRIGGER)).isTrue();
        store.deactivateOffer(marketOffer);

        MyMuSigOffersStore loaded = load(store.toProto(false));

        assertThat(loaded.getOffers()).containsExactlyInAnyOrder(marketOffer, floatOffer);
        assertThat(loaded.getDeactivatedOfferIds()).containsExactly(marketOffer.getId());
        assertThat(loaded.getActivatedOffers()).containsExactly(floatOffer);
        assertThat(loaded.findTriggerPrice(marketOffer.getId())).contains(TRIGGER);
    }

    @Test
    void deactivatingAnOfferKeepsItsTriggerPrice() {
        MyMuSigOffersStore store = storeWith(marketOffer);
        store.setTriggerPrice(marketOffer, TRIGGER);

        store.deactivateOffer(marketOffer);

        assertThat(store.findTriggerPrice(marketOffer.getId())).contains(TRIGGER);
    }

    @Test
    void anOfferAddedWithATriggerPriceSurvivesARoundTripWithIt() throws Exception {
        MyMuSigOffersStore store = storeWith(floatOffer);

        store.addOffer(marketOffer, TRIGGER);

        MyMuSigOffersStore loaded = load(store.toProto(false));
        assertThat(loaded.getActivatedOffers()).containsExactlyInAnyOrder(floatOffer, marketOffer);
        assertThat(loaded.findTriggerPrice(marketOffer.getId())).contains(TRIGGER);
        assertThat(loaded.findTriggerPrice(floatOffer.getId())).isEmpty();
    }

    @Test
    void anOfferAddedWithAnInvalidTriggerPriceIsNotAdded() {
        MyMuSigOffersStore store = storeWith(marketOffer);

        assertThatThrownBy(() -> store.addOffer(fixedOffer, TRIGGER)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.addOffer(floatOffer, PriceQuote.fromPrice(0, BTC_USD)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(store.getOffers()).containsExactly(marketOffer);
        assertThat(store.toProto(false).getTriggerPricesList()).isEmpty();
    }

    @Test
    void theStoreRefusesATriggerPriceWhichRule9WouldDrop() {
        MyMuSigOffersStore store = storeWith(marketOffer, fixedOffer);

        assertThat(store.setTriggerPrice(fixedOffer, TRIGGER)).isFalse();
        assertThat(store.setTriggerPrice(marketOffer, PriceQuote.fromFiatPrice(60_000, "EUR"))).isFalse();
        assertThat(store.setTriggerPrice(marketOffer, PriceQuote.fromPrice(0, BTC_USD))).isFalse();
        assertThat(store.setTriggerPrice(floatOffer, TRIGGER)).isFalse();

        assertThat(store.findTriggerPrice(fixedOffer.getId())).isEmpty();
        assertThat(store.findTriggerPrice(marketOffer.getId())).isEmpty();
        assertThat(store.findTriggerPrice(floatOffer.getId())).isEmpty();
    }

    @Test
    void theLoadDropsOrphanedFixedPriceOtherMarketAndNonPositiveTriggerPrices() throws Exception {
        bisq.offer.protobuf.MyMuSigOffersStore proto = bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                .addOffers(marketOffer.toProto(false))
                .addOffers(floatOffer.toProto(false))
                .addOffers(fixedOffer.toProto(false))
                .addTriggerPrices(entry("unknown-offer", TRIGGER))
                .addTriggerPrices(entry(fixedOffer.getId(), TRIGGER))
                .addTriggerPrices(entry(floatOffer.getId(), PriceQuote.fromFiatPrice(60_000, "EUR")))
                .addTriggerPrices(entry(marketOffer.getId(), PriceQuote.fromPrice(-1, BTC_USD)))
                .build();

        MyMuSigOffersStore store = load(proto);

        assertThat(store.toProto(false).getTriggerPricesList()).isEmpty();
        assertThat(store.getOffers()).containsExactlyInAnyOrder(marketOffer, floatOffer, fixedOffer);
    }

    // The protection of the maker is lost, so the drop is a warning with the offer id; the value is never logged
    @Test
    void aDroppedTriggerPriceOfAnOwnOfferIsWarnedWithTheOfferIdOnly() throws Exception {
        bisq.offer.protobuf.MyMuSigOffersStore proto = bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                .addOffers(marketOffer.toProto(false))
                .addOffers(floatOffer.toProto(false))
                .addTriggerPrices(entry("unknown-offer", TRIGGER))
                .addTriggerPrices(entry(marketOffer.getId(), PriceQuote.fromPrice(-1, BTC_USD)))
                .addTriggerPrices(bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                        .setOfferId(floatOffer.getId())
                        .build())
                .build();
        Logger storeLogger = (Logger) LoggerFactory.getLogger(MyMuSigOffersStore.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        storeLogger.addAppender(appender);
        try {
            load(proto);
        } finally {
            storeLogger.detachAppender(appender);
            appender.stop();
        }

        List<String> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("trigger price"))
                .toList();
        assertThat(warnings).anySatisfy(message -> assertThat(message).contains(marketOffer.getId()));
        assertThat(warnings).anySatisfy(message -> assertThat(message).contains(floatOffer.getId()));
        assertThat(warnings).noneSatisfy(message -> assertThat(message).contains("unknown-offer"));
        assertThat(warnings).allSatisfy(message -> assertThat(message).doesNotContain("60000").doesNotContain("-1"));
    }

    // Rule 9: an entry which cannot be read is skipped before it is matched with the offers, so it is warned also
    // when its offer is not one of mine
    @Test
    void anUnreadableEntryOfAnOfferWhichIsNotMineIsWarnedWithItsOfferId() throws Exception {
        bisq.offer.protobuf.MyMuSigOffersStore proto = bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                .addOffers(marketOffer.toProto(false))
                .addTriggerPrices(bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                        .setOfferId("unknown-offer")
                        .build())
                .build();
        Logger storeLogger = (Logger) LoggerFactory.getLogger(MyMuSigOffersStore.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        storeLogger.addAppender(appender);
        MyMuSigOffersStore store;
        try {
            store = load(proto);
        } finally {
            storeLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message).contains("cannot be read").contains("unknown-offer"));
        assertThat(store.toProto(false).getTriggerPricesList()).isEmpty();
        assertThat(store.getOffers()).containsExactly(marketOffer);
    }

    @Test
    void anEntryWhichCannotBeParsedIsSkippedAndTheOthersLoad() throws Exception {
        bisq.offer.protobuf.MyMuSigOffersStore proto = bisq.offer.protobuf.MyMuSigOffersStore.newBuilder()
                .addOffers(marketOffer.toProto(false))
                .addOffers(floatOffer.toProto(false))
                .addTriggerPrices(bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                        .setOfferId(floatOffer.getId())
                        .build())
                .addTriggerPrices(bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                        .setTriggerPrice(TRIGGER.toProto(false))
                        .build())
                .addTriggerPrices(entry(marketOffer.getId(), TRIGGER))
                .build();

        MyMuSigOffersStore store = load(proto);

        assertThat(store.findTriggerPrice(marketOffer.getId())).contains(TRIGGER);
        assertThat(store.findTriggerPrice(floatOffer.getId())).isEmpty();
        assertThat(store.getOffers()).containsExactlyInAnyOrder(marketOffer, floatOffer);
    }

    // Rule 7: the trigger price is not part of the offer, its hash or its message
    @Test
    void theOfferAndItsHashInputAreTheSameWithAndWithoutATriggerPrice() {
        byte[] offerBytes = marketOffer.toProto(false).toByteArray();
        byte[] hashInput = marketOffer.serializeForHash();
        MyMuSigOffersStore store = storeWith(marketOffer);

        store.setTriggerPrice(marketOffer, TRIGGER);

        MuSigOffer storedOffer = store.getOffers().iterator().next();
        assertThat(storedOffer.toProto(false).toByteArray()).isEqualTo(offerBytes);
        assertThat(storedOffer.serializeForHash()).isEqualTo(hashInput);
        assertThat(new MuSigOfferMessage(storedOffer).toProto(false).toByteArray())
                .isEqualTo(new MuSigOfferMessage(marketOffer).toProto(false).toByteArray());
    }

    // Rule 10: a set which races with the removal of the offer never leaves a trigger price of a removed offer. A smoke
    // test; the case below shows the lock deterministically
    @Test
    void aSetWhichRacesWithTheRemovalLeavesNoTriggerPrice() throws Exception {
        for (int i = 0; i < 200; i++) {
            MuSigOffer offer = offer("racing-offer-" + i, new MarketPriceSpec());
            MyMuSigOffersStore store = storeWith(offer);
            CountDownLatch start = new CountDownLatch(1);
            AtomicReference<Throwable> threadFailure = new AtomicReference<>();
            Thread setter = new Thread(() -> {
                awaitQuietly(start);
                store.setTriggerPrice(offer, TRIGGER);
            });
            Thread remover = new Thread(() -> {
                awaitQuietly(start);
                store.removeOffer(offer);
            });
            setter.setUncaughtExceptionHandler((thread, throwable) -> threadFailure.set(throwable));
            remover.setUncaughtExceptionHandler((thread, throwable) -> threadFailure.set(throwable));
            setter.start();
            remover.start();
            start.countDown();
            setter.join(10_000);
            remover.join(10_000);

            assertThat(setter.isAlive()).isFalse();
            assertThat(remover.isAlive()).isFalse();
            assertThat(threadFailure.get()).isNull();
            assertThat(store.getOffers()).isEmpty();
            assertThat(store.findTriggerPrice(offer.getId())).isEmpty();
        }
    }

    // Rule 10: setTriggerPrice takes the monitor of removeOffer. While the test holds it, the setter blocks; a removal
    // under the held monitor then runs before the set, and the set finds no offer
    @Test
    void aSetWaitsForTheLockOfTheRemovalAndThenFindsNoOffer() throws Exception {
        MyMuSigOffersStore store = storeWith(marketOffer);
        AtomicReference<Boolean> stored = new AtomicReference<>();
        Thread setter = new Thread(() -> stored.set(store.setTriggerPrice(marketOffer, TRIGGER)));
        synchronized (store) {
            setter.start();
            long deadline = System.currentTimeMillis() + 10_000;
            while (setter.getState() != Thread.State.BLOCKED && setter.isAlive()
                    && System.currentTimeMillis() < deadline) {
                Thread.onSpinWait();
            }
            assertThat(setter.getState()).isEqualTo(Thread.State.BLOCKED);
            store.removeOffer(marketOffer);
        }
        setter.join(10_000);

        assertThat(setter.isAlive()).isFalse();
        assertThat(stored.get()).isFalse();
        assertThat(store.findTriggerPrice(marketOffer.getId())).isEmpty();
    }

    private static MyMuSigOffersStore storeWith(MuSigOffer... offers) {
        MyMuSigOffersStore store = new MyMuSigOffersStore();
        for (MuSigOffer offer : offers) {
            store.addOffer(offer);
        }
        return store;
    }

    // As the persistence loads a store: parse, then apply to the live store
    private static MyMuSigOffersStore load(bisq.offer.protobuf.MyMuSigOffersStore proto) throws Exception {
        MyMuSigOffersStore store = new MyMuSigOffersStore();
        store.applyPersisted(MyMuSigOffersStore.fromProto(proto));
        return store;
    }

    private static bisq.offer.protobuf.MuSigOfferTriggerPrice entry(String offerId, PriceQuote triggerPrice) {
        return bisq.offer.protobuf.MuSigOfferTriggerPrice.newBuilder()
                .setOfferId(offerId)
                .setTriggerPrice(triggerPrice.toProto(false))
                .build();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static MuSigOffer offer(String offerId, PriceSpec priceSpec) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
        return new MuSigOffer(offerId,
                MAKER_NETWORK_ID,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, "a1b2c3d4e5f6a7b8c9d0a1b2c3d4e5f6a7b8c9d0", Optional.empty(),
                                List.of(), Optional.empty(), List.of(), new byte[20])),
                "1.0.0");
    }
}
