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

package bisq.desktop_ui_harness_app;

import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.util.StringUtils;
import bisq.contract.TradeId;
import bisq.contract.mu_sig.MuSigContract;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.security.pow.ProofOfWork;
import bisq.trade.TradeRole;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import com.google.protobuf.Any;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Writes a MuSig trade store with closed trades of made-up peers before the application reads its stores, so that a
 * scenario can show the trade history with rows. Only the harness uses it, only in dev mode, and only into a data
 * directory which has no MuSig trade store yet. The records are reduced closed trades (closed-trades.md rule 13):
 * they hold no key, signature or account data.
 */
@Slf4j
final class MuSigClosedTradeFixture {
    static final String COUNT_PROPERTY = "bisq.desktopUiHarness.fixture.muSigClosedTrades";
    // With "true" the trades which did not fail closed on the Warning path, in the order of WARNING_PATH_CLOSURES
    static final String WARNING_PATH_PROPERTY = "bisq.desktopUiHarness.fixture.muSigClosedTrades.warningPath";
    static final List<MuSigTradeState> WARNING_PATH_CLOSURES = List.of(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PENALTY_CLOSED_TRADE);
    static final int MAX_COUNT = 50;
    static final String STORE_CLASS_NAME = "MuSigTradeStore";
    private static final String DATA_DIR_ARG = "--data-dir=";
    private static final long FIAT_PRECISION_FACTOR = 10_000;
    private static final long PRICE_USD = 100_000;
    private static final long SATS_PER_BTC = 100_000_000;
    // 0.004 BTC per XMR, and the atomic units of one XMR
    private static final long XMR_PRICE_SATS = 400_000;
    private static final long XMR_ATOMIC_UNITS = 1_000_000_000_000L;

    private MuSigClosedTradeFixture() {
    }

    static OptionalInt fromProperties(Function<String, String> propertyReader) {
        String count = propertyReader.apply(COUNT_PROPERTY);
        if (count == null || count.isBlank()) {
            return OptionalInt.empty();
        }
        int value;
        try {
            value = Integer.parseInt(count.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + COUNT_PROPERTY, e);
        }
        if (value < 1 || value > MAX_COUNT) {
            throw new IllegalStateException("Invalid system property: " + COUNT_PROPERTY + " (1 to " + MAX_COUNT + ")");
        }
        return OptionalInt.of(value);
    }

    static boolean isWarningPath(Function<String, String> propertyReader) {
        return Boolean.parseBoolean(propertyReader.apply(WARNING_PATH_PROPERTY));
    }

    // HarnessDriver starts the harness with --data-dir=<dir>, which the application uses as its data directory
    static Optional<Path> findAppDataDir(String[] args) {
        for (String arg : args) {
            if (arg.startsWith(DATA_DIR_ARG) && arg.length() > DATA_DIR_ARG.length()) {
                return Optional.of(Paths.get(arg.substring(DATA_DIR_ARG.length())));
            }
        }
        return Optional.empty();
    }

    // Persistence names the file after the class of the store (package-private in the trade module) in snake case
    static Path storeFile(Path appDataDir) {
        return appDataDir.resolve(DbSubDirectory.PRIVATE.getDbPath())
                .resolve(StringUtils.camelCaseToSnakeCase(STORE_CLASS_NAME) + Persistence.EXTENSION);
    }

    /**
     * Writes the store in the format of PersistableStoreReaderWriter (a delimited Any). Never replaces a store file.
     *
     * @return whether the store was written
     */
    static boolean writeStoreIfAbsent(Path appDataDir, int count, long now) throws IOException {
        return writeStoreIfAbsent(appDataDir, createStore(count, now));
    }

    // Also used for the open trade fixture, which shares the store file
    static boolean writeStoreIfAbsent(Path appDataDir, bisq.trade.protobuf.MuSigTradeStore store) throws IOException {
        Path storeFile = storeFile(appDataDir);
        if (Files.exists(storeFile)) {
            log.warn("Harness fixture: {} exists and is not replaced", storeFile);
            return false;
        }
        Files.createDirectories(storeFile.getParent());
        try (OutputStream outputStream = Files.newOutputStream(storeFile, StandardOpenOption.CREATE_NEW)) {
            Any.pack(store).writeDelimitedTo(outputStream);
        }
        log.info("Harness fixture: wrote {} open and {} closed MuSig trades to {}", store.getTradeByIdCount(),
                store.getClosedTradesCount(), storeFile);
        return true;
    }

    static bisq.trade.protobuf.MuSigTradeStore createStore(int count, long now) {
        return createStore(count, now, false);
    }

    // Trade i alternates between buyer and seller as taker; every fifth trade failed before the deposit
    static bisq.trade.protobuf.MuSigTradeStore createStore(int count, long now, boolean isWarningPath) {
        bisq.trade.protobuf.MuSigTradeStore.Builder builder = bisq.trade.protobuf.MuSigTradeStore.newBuilder();
        NetworkId myNetworkId = MuSigOfferFixture.createMakerNetworkId();
        UserProfile myUserProfile = createUserProfile("HarnessUser", myNetworkId);
        int closedTrades = 0;
        for (int i = 0; i < count; i++) {
            boolean isBuyer = i % 2 == 0;
            NetworkId peerNetworkId = MuSigOfferFixture.createMakerNetworkId();
            UserProfile peerUserProfile = createUserProfile("HarnessPeer" + i, peerNetworkId);
            long usdAmount = 100L * (i + 1);
            long takeOfferDate = now - TimeUnit.DAYS.toMillis(i) - TimeUnit.HOURS.toMillis(1);
            MuSigContract contract = createContract(peerNetworkId, myNetworkId, isBuyer, usdAmount, takeOfferDate);
            boolean isFailed = i % 5 == 4;
            MuSigTradeState state;
            if (isFailed) {
                state = MuSigTradeState.FAILED;
            } else if (isWarningPath) {
                state = WARNING_PATH_CLOSURES.get(closedTrades++ % WARNING_PATH_CLOSURES.size());
            } else {
                state = isBuyer ? MuSigTradeState.BUYER_CLOSED_TRADE : MuSigTradeState.SELLER_CLOSED_TRADE;
            }
            String tradeId = TradeId.fromContract(contract);
            bisq.trade.protobuf.MuSigReducedTrade.Builder reducedTrade = bisq.trade.protobuf.MuSigReducedTrade.newBuilder()
                    .setId(tradeId)
                    .setTradeRole((isBuyer ? TradeRole.BUYER_AS_TAKER : TradeRole.SELLER_AS_TAKER).toProtoEnum())
                    .setContract(contract.toProto(false))
                    .setState(state.name());
            if (!isFailed) {
                reducedTrade.setTradeCompletedDate(takeOfferDate + TimeUnit.MINUTES.toMillis(45));
            }
            builder.addTradeIds(tradeId)
                    .addClosedTrades(bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                            .setReducedTrade(reducedTrade)
                            .setMyUserProfile(myUserProfile.toProto(false))
                            .setPeerUserProfile(peerUserProfile.toProto(false)));
        }
        return builder.build();
    }

    // The peer is the maker of a fixed USD amount offer at 100 000 USD/BTC, paid with Zelle; the user took it
    static MuSigContract createContract(NetworkId makerNetworkId,
                                                NetworkId takerNetworkId,
                                                boolean isTakerBuyer,
                                                long usdAmount,
                                                long takeOfferDate) {
        return createContract(makerNetworkId, takerNetworkId, isTakerBuyer, usdAmount, takeOfferDate,
                Optional.empty(), Optional.empty());
    }

    static MuSigContract createContract(NetworkId makerNetworkId,
                                        NetworkId takerNetworkId,
                                        boolean isTakerBuyer,
                                        long usdAmount,
                                        long takeOfferDate,
                                        Optional<UserProfile> mediator,
                                        Optional<UserProfile> arbitrator) {
        Direction makerDirection = isTakerBuyer ? Direction.SELL : Direction.BUY;
        MuSigOffer offer = MuSigOfferFixture.createOffer(makerNetworkId,
                new MuSigOfferFixture.Request(makerDirection, usdAmount, false, 0,
                        MuSigOfferFixture.MarketChoice.USD, false));
        long quoteSideAmount = Math.multiplyExact(usdAmount, FIAT_PRECISION_FACTOR);
        long baseSideAmount = usdAmount * SATS_PER_BTC / PRICE_USD;
        return new MuSigContract(takeOfferDate,
                offer,
                takerNetworkId,
                baseSideAmount,
                quoteSideAmount,
                PaymentMethodSpecUtil.createPaymentMethodSpec(
                        FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE), "USD"),
                new byte[20],
                mediator,
                arbitrator,
                new MarketPriceSpec(),
                Math.multiplyExact(PRICE_USD, FIAT_PRECISION_FACTOR),
                1,
                new byte[MuSigContract.BURNINGMAN_SNAPSHOT_HASH_LENGTH]);
    }

    // An XMR/BTC trade of MuSigOfferFixture's XMR offer: the Bitcoin amount is on the quote side and is paid in XMR
    // at XMR_PRICE_SATS per XMR. The direction of the offer of a crypto market is the one of its base, XMR, so the
    // maker of a taker who buys Bitcoin buys XMR (Offer.getDisplayDirection)
    static MuSigContract createXmrContract(NetworkId makerNetworkId,
                                           NetworkId takerNetworkId,
                                           boolean isTakerBuyer,
                                           long takeOfferDate) {
        return createXmrContract(makerNetworkId, takerNetworkId, isTakerBuyer, takeOfferDate, Optional.empty());
    }

    static MuSigContract createXmrContract(NetworkId makerNetworkId,
                                           NetworkId takerNetworkId,
                                           boolean isTakerBuyer,
                                           long takeOfferDate,
                                           Optional<UserProfile> mediator) {
        Direction makerDirection = isTakerBuyer ? Direction.BUY : Direction.SELL;
        MuSigOffer offer = MuSigOfferFixture.createOffer(makerNetworkId,
                new MuSigOfferFixture.Request(makerDirection, 0, false, 0, MuSigOfferFixture.MarketChoice.XMR,
                        false));
        long quoteSideAmount = MuSigOfferFixture.XMR_OFFER_SATS;
        long baseSideAmount = quoteSideAmount * XMR_ATOMIC_UNITS / XMR_PRICE_SATS;
        return new MuSigContract(takeOfferDate,
                offer,
                takerNetworkId,
                baseSideAmount,
                quoteSideAmount,
                PaymentMethodSpecUtil.createPaymentMethodSpec(new CryptoPaymentMethod("XMR"), "XMR"),
                new byte[20],
                mediator,
                Optional.empty(),
                new MarketPriceSpec(),
                XMR_PRICE_SATS,
                1,
                new byte[MuSigContract.BURNINGMAN_SNAPSHOT_HASH_LENGTH]);
    }

    // The proof of work is not checked for a profile of a stored closed trade
    static UserProfile createUserProfile(String nickName, NetworkId networkId) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickName, proofOfWork, 0, networkId, "", "", "1.0.0");
    }
}
