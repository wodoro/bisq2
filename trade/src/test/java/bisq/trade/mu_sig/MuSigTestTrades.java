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

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.burningman.BurningmanService;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.burningman.mu_sig.MuSigBurningmanSnapshotService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.I2PKeyPair;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.keys.TorKeyPair;
import bisq.trade.mu_sig.protocol.MuSigProtocol;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Builds a BTC/EUR MuSig trade with a fixed amount for tests that need real contract amounts.
 */
public final class MuSigTestTrades {
    public static final BurningmanSnapshot SNAPSHOT = regtestSnapshotService().findNewestUsableSnapshot().orElseThrow();
    // The account data whose salted hashes createTradeWithAccountData puts into the offer and the contract
    public static final NationalBankAccountPayload MAKERS_ACCOUNT = bankAccount("maker-account", "DE111");
    public static final NationalBankAccountPayload TAKERS_ACCOUNT = bankAccount("taker-account", "DE222");
    private static final String OFFER_ID = "test-offer";

    private MuSigTestTrades() {
    }

    // Puts the trade into the store of a service which is not initialized yet, as a read of the stored trades does. For
    // tests of other packages, as the type of the store is not public
    public static void addToStore(MuSigTradeService service, MuSigTrade trade) {
        service.getPersistableStore().addTrade(trade);
    }

    public static MuSigTrade createTrade(long btcAmount, double depositFraction, Direction makersDirection,
                                         boolean isMaker) {
        return createTrade(btcAmount, depositFraction, makersDirection, isMaker,
                new Market("BTC", "EUR", "Bitcoin", "Euro"));
    }

    public static MuSigTrade createTrade(long btcAmount, double depositFraction, Direction makersDirection,
                                         boolean isMaker, Market market) {
        PaymentMethod<?> paymentMethod = market.isBaseCurrencyBitcoin()
                ? FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK)
                : new CryptoPaymentMethod(market.getBaseCurrencyCode());
        return createTrade(btcAmount, depositFraction, makersDirection, isMaker, market, paymentMethod);
    }

    public static MuSigTrade createTrade(long btcAmount, double depositFraction, Direction makersDirection,
                                         boolean isMaker, Market market, PaymentMethod<?> paymentMethod) {
        return createTrade(btcAmount, depositFraction, makersDirection, isMaker, market, paymentMethod, false);
    }

    /**
     * A trade whose offer and contract hold the salted hashes of {@link #MAKERS_ACCOUNT} and {@link #TAKERS_ACCOUNT},
     * so that the handlers of the account data accept them. The parties hold no account data yet.
     */
    public static MuSigTrade createTradeWithAccountData(long btcAmount, double depositFraction,
                                                        Direction makersDirection, boolean isMaker) {
        return createTrade(btcAmount, depositFraction, makersDirection, isMaker,
                new Market("BTC", "EUR", "Bitcoin", "Euro"),
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK), true);
    }

    private static MuSigTrade createTrade(long btcAmount, double depositFraction, Direction makersDirection,
                                          boolean isMaker, Market market, PaymentMethod<?> paymentMethod,
                                          boolean withAccountData) {
        return createTrade(btcAmount, depositFraction, makersDirection, isMaker, market, paymentMethod,
                withAccountData, KeyGeneration.generateDefaultEcKeyPair(), KeyGeneration.generateDefaultEcKeyPair(),
                TorKeyGeneration.generateKeyPair(), I2PKeyGeneration.generateKeyPair());
    }

    /**
     * A trade which is the same in every run, with the throwaway keys of {@link MuSigTestKeys}, for stored test data
     * such as the golden trades.
     */
    public static MuSigTrade createTradeWithFixedKeys(Direction makersDirection, boolean isMaker) {
        return createTrade(100_000, 0.25, makersDirection, isMaker, new Market("BTC", "EUR", "Bitcoin", "Euro"),
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK), false, MuSigTestKeys.ecKeyPair(1),
                MuSigTestKeys.ecKeyPair(2), MuSigTestKeys.torKeyPair(isMaker ? 3 : 5),
                MuSigTestKeys.i2pKeyPair(isMaker ? 7 : 9));
    }

    private static MuSigTrade createTrade(long btcAmount, double depositFraction, Direction makersDirection,
                                          boolean isMaker, Market market, PaymentMethod<?> paymentMethod,
                                          boolean withAccountData, KeyPair makerKeyPair, KeyPair takerKeyPair,
                                          TorKeyPair myTorKeyPair, I2PKeyPair myI2PKeyPair) {
        NetworkId makerNetworkId = createNetworkId(makerKeyPair, 9997, "maker-key");
        NetworkId takerNetworkId = createNetworkId(takerKeyPair, 9998, "taker-key");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        List<OfferOption> offerOptions = withAccountData
                ? List.of(new CollateralOption(depositFraction, depositFraction), makersAccountOption(paymentMethod))
                : List.of(new CollateralOption(depositFraction, depositFraction));
        MuSigOffer offer = new MuSigOffer(
                OFFER_ID,
                makerNetworkId,
                makersDirection,
                market,
                new BaseSideFixedAmountSpec(btcAmount),
                priceSpec,
                List.of(paymentMethod),
                offerOptions,
                MuSigProtocol.VERSION);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getRelevantCurrencyCode());
        MuSigContract contract = new MuSigContract(
                1_700_000_000_000L,
                offer,
                takerNetworkId,
                btcAmount,
                btcAmount * 35,
                paymentMethodSpec,
                withAccountData
                        ? OfferOptionUtil.createSaltedAccountPayloadHash(TAKERS_ACCOUNT, OFFER_ID)
                        : new byte[20],
                Optional.empty(),
                Optional.empty(),
                priceSpec,
                0,
                SNAPSHOT.getHeight(),
                SNAPSHOT.getHash());
        KeyPair myKeyPair = isMaker ? makerKeyPair : takerKeyPair;
        NetworkId myNetworkId = isMaker ? makerNetworkId : takerNetworkId;
        Identity myIdentity = new Identity(
                "my-identity",
                myNetworkId,
                new KeyBundle("my-key-bundle",
                        myKeyPair,
                        myTorKeyPair,
                        myI2PKeyPair));
        boolean isBuyer = isMaker ? makersDirection.isBuy() : makersDirection.isSell();
        MuSigTrade trade = new MuSigTrade(contract,
                isBuyer,
                !isMaker,
                myIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
        trade.setBurningmanSnapshot(SNAPSHOT);
        return trade;
    }

    /**
     * The peer's trade of the same contract, with the peer's role and an own identity.
     */
    public static MuSigTrade createPeersTrade(MuSigTrade trade) {
        MuSigContract contract = trade.getContract();
        boolean isMaker = !trade.isMaker();
        NetworkId myNetworkId = isMaker ? contract.getMaker().getNetworkId() : contract.getTaker().getNetworkId();
        Identity myIdentity = new Identity(
                "peers-identity",
                myNetworkId,
                new KeyBundle("peers-key-bundle",
                        KeyGeneration.generateDefaultEcKeyPair(),
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        MuSigTrade peersTrade = new MuSigTrade(contract,
                !trade.isBuyer(),
                !isMaker,
                myIdentity,
                contract.getOffer(),
                contract.getTaker().getNetworkId(),
                contract.getMaker().getNetworkId());
        peersTrade.setBurningmanSnapshot(trade.getBurningmanSnapshot().orElseThrow());
        return peersTrade;
    }

    /**
     * The snapshot service on regtest with no oracle list, so it serves the developer fixture.
     */
    public static MuSigBurningmanSnapshotService regtestSnapshotService() {
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenReturn(List.of());
        return new MuSigBurningmanSnapshotService(burningmanService, BitcoinNetwork.REGTEST);
    }

    private static AccountOption makersAccountOption(PaymentMethod<?> paymentMethod) {
        return new AccountOption(paymentMethod,
                OfferOptionUtil.createdSaltedAccountId(MAKERS_ACCOUNT.getId(), OFFER_ID),
                Optional.of("DE"),
                List.of(),
                Optional.empty(),
                List.of(),
                OfferOptionUtil.createSaltedAccountPayloadHash(MAKERS_ACCOUNT, OFFER_ID));
    }

    private static NationalBankAccountPayload bankAccount(String id, String accountNr) {
        return new NationalBankAccountPayload(id, "DE", "EUR", Optional.of("Holder " + id), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), accountNr, Optional.empty(), Optional.empty());
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }
}
