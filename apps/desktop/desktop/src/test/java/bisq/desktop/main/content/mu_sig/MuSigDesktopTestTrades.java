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

package bisq.desktop.main.content.mu_sig;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigProtocol;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A BTC/EUR MuSig trade of the taker, who buys 0.01 BTC for 350 EUR from the maker (SEPA), or sells it to the maker,
 * for tests of MuSig screens.
 */
public final class MuSigDesktopTestTrades {
    public static final long TAKE_OFFER_DATE = 1_700_000_000_000L;

    private MuSigDesktopTestTrades() {
    }

    public static MuSigTrade takersTrade(String offerId) {
        return takersTrade(offerId, Direction.SELL);
    }

    // The taker sells 0.01 BTC to the maker, who buys
    public static MuSigTrade sellingTakersTrade(String offerId) {
        return takersTrade(offerId, Direction.BUY);
    }

    // The maker of the same trade: a buying maker (isBuyer) published a BUY offer, which the taker sells into
    public static MuSigTrade makersTrade(String offerId, boolean isBuyer) {
        return trade(offerId, isBuyer ? Direction.BUY : Direction.SELL, false);
    }

    private static MuSigTrade takersTrade(String offerId, Direction offerDirection) {
        return trade(offerId, offerDirection, true);
    }

    private static MuSigTrade trade(String offerId, Direction offerDirection, boolean isTaker) {
        KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId makerNetworkId = networkId(makerKeyPair, 9997);
        NetworkId takerNetworkId = networkId(takerKeyPair, 9998);
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        long btcAmount = 1_000_000;
        MuSigOffer offer = new MuSigOffer(offerId, makerNetworkId, offerDirection, market,
                new BaseSideFixedAmountSpec(btcAmount), new MarketPriceSpec(), List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)), MuSigProtocol.VERSION);
        MuSigContract contract = new MuSigContract(TAKE_OFFER_DATE, offer, takerNetworkId, btcAmount,
                3_500_000, PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, "EUR"), new byte[20],
                Optional.empty(), Optional.empty(), new MarketPriceSpec(), 0, 1,
                new byte[MuSigContract.BURNINGMAN_SNAPSHOT_HASH_LENGTH]);
        KeyPair myKeyPair = isTaker ? takerKeyPair : makerKeyPair;
        Identity myIdentity = new Identity("my-identity", isTaker ? takerNetworkId : makerNetworkId,
                new KeyBundle("my-key-bundle", myKeyPair, TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        // The offer direction is the maker's
        boolean isBuyer = (offerDirection == Direction.BUY) != isTaker;
        return new MuSigTrade(contract, isBuyer, isTaker, myIdentity, offer, takerNetworkId, makerNetworkId);
    }

    // An XMR/BTC trade of the taker, who buys or sells 0.005 BTC for 1.25 XMR. The offer direction of a crypto market
    // is the one of its base, XMR, so the maker of a taker who buys Bitcoin buys XMR
    public static MuSigTrade xmrTakersTrade(String offerId, boolean isBuyer) {
        KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId makerNetworkId = networkId(makerKeyPair, 9997);
        NetworkId takerNetworkId = networkId(takerKeyPair, 9998);
        PaymentMethod<?> paymentMethod = new CryptoPaymentMethod("XMR");
        Market market = new Market("XMR", "BTC", "Monero", "Bitcoin");
        long btcAmount = 500_000;
        MuSigOffer offer = new MuSigOffer(offerId, makerNetworkId, isBuyer ? Direction.BUY : Direction.SELL, market,
                new QuoteSideFixedAmountSpec(btcAmount), new MarketPriceSpec(), List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)), MuSigProtocol.VERSION);
        MuSigContract contract = new MuSigContract(TAKE_OFFER_DATE, offer, takerNetworkId, 1_250_000_000_000L,
                btcAmount, PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, "XMR"), new byte[20],
                Optional.empty(), Optional.empty(), new MarketPriceSpec(), 400_000, 1,
                new byte[MuSigContract.BURNINGMAN_SNAPSHOT_HASH_LENGTH]);
        Identity myIdentity = new Identity("my-identity", takerNetworkId, new KeyBundle("my-key-bundle",
                takerKeyPair, TorKeyGeneration.generateKeyPair(), I2PKeyGeneration.generateKeyPair()));
        return new MuSigTrade(contract, isBuyer, true, myIdentity, offer, takerNetworkId, makerNetworkId);
    }

    private static NetworkId networkId(KeyPair keyPair, int port) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), "key-" + port));
    }
}
