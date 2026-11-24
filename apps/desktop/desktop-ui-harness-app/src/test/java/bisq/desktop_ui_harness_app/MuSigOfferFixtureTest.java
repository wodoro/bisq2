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

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.amount.spec.QuoteSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigOfferFixtureTest {
    @Test
    void noOfferWithoutTheProperty() {
        assertThat(MuSigOfferFixture.fromProperties(Map.<String, String>of()::get)).isEmpty();
        assertThat(MuSigOfferFixture.fromProperties(Map.of(MuSigOfferFixture.DIRECTION_PROPERTY, " ")::get)).isEmpty();
    }

    @Test
    void theDirectionIsTheMakersWithADefaultAmount() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(
                Map.of(MuSigOfferFixture.DIRECTION_PROPERTY, "sell")::get).orElseThrow();

        assertThat(request.makerDirection()).isEqualTo(Direction.SELL);
        assertThat(request.usdAmount()).isEqualTo(MuSigOfferFixture.DEFAULT_USD_AMOUNT);
        assertThat(request.malformed()).isFalse();
        assertThat(request.profileDelayMs()).isZero();
        assertThat(request.market()).isEqualTo(MuSigOfferFixture.MarketChoice.USD);
        assertThat(request.range()).isFalse();
    }

    @Test
    void theMarketAndARangeCanBeChosen() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.MARKET_PROPERTY, "xmr",
                MuSigOfferFixture.RANGE_PROPERTY, "true")::get).orElseThrow();

        assertThat(request.market()).isEqualTo(MuSigOfferFixture.MarketChoice.XMR);
        assertThat(request.range()).isTrue();
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.MARKET_PROPERTY, "LTC")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    // As an offer of the create offer screen: a crypto market has its amount on the Bitcoin side (the quote side of
    // XMR/BTC), and the crypto asset is the payment method of the base side
    @Test
    void anXmrOfferIsABitcoinAmountPaidInXmr() {
        MuSigOffer fixed = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(),
                new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0, MuSigOfferFixture.MarketChoice.XMR, false));
        MuSigOffer range = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(),
                new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0, MuSigOfferFixture.MarketChoice.XMR, true));

        assertThat(fixed.getMarket()).isEqualTo(MarketRepository.getXmrBtcMarket());
        assertThat(fixed.getAmountSpec()).isEqualTo(new QuoteSideFixedAmountSpec(MuSigOfferFixture.XMR_OFFER_SATS));
        assertThat(range.getAmountSpec()).isEqualTo(new QuoteSideRangeAmountSpec(MuSigOfferFixture.XMR_OFFER_MIN_SATS,
                MuSigOfferFixture.XMR_OFFER_MAX_SATS));
        assertThat(fixed.getBaseSidePaymentMethodSpecs())
                .singleElement()
                .satisfies(spec -> assertThat(spec.getPaymentMethod()).isEqualTo(new CryptoPaymentMethod("XMR")));
        assertThat(fixed.getOfferOptions()).filteredOn(AccountOption.class::isInstance)
                .singleElement()
                .satisfies(option -> assertThat(((AccountOption) option).getPaymentMethod())
                        .isEqualTo(new CryptoPaymentMethod("XMR")));
    }

    @Test
    void aUsdRangeReachesFromHalfTheAmountToTheAmount() {
        MuSigOffer offer = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(),
                new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0, MuSigOfferFixture.MarketChoice.USD, true));

        assertThat(offer.getAmountSpec()).isEqualTo(new QuoteSideRangeAmountSpec(500_000, 1_000_000));
    }

    // The amount step screens need a EUR offer with a chosen range and a HalCash method
    @Test
    void aEurRangeWithChosenMethodsAndMinimum() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.MARKET_PROPERTY, "EUR",
                MuSigOfferFixture.RANGE_PROPERTY, "true",
                MuSigOfferFixture.RANGE_MIN_PROPERTY, "15",
                MuSigOfferFixture.USD_AMOUNT_PROPERTY, "95",
                MuSigOfferFixture.METHODS_PROPERTY, "HAL_CASH, SEPA")::get).orElseThrow();

        MuSigOffer offer = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(), request);

        assertThat(offer.getMarket()).isEqualTo(new Market("BTC", "EUR", "Bitcoin", "Euro"));
        assertThat(offer.getAmountSpec()).isEqualTo(new QuoteSideRangeAmountSpec(150_000, 950_000));
        assertThat(offer.getQuoteSidePaymentMethodSpecs())
                .extracting(spec -> spec.getPaymentMethod().getPaymentRail().name())
                .containsExactlyInAnyOrder("HAL_CASH", "SEPA");
        assertThat(offer.getOfferOptions()).filteredOn(AccountOption.class::isInstance).hasSize(2);
    }

    @Test
    void aRangeOrMethodsWhichDoNotFitStopTheStart() {
        for (Map<String, String> properties : List.of(
                Map.of(MuSigOfferFixture.RANGE_MIN_PROPERTY, "15"),
                Map.of(MuSigOfferFixture.RANGE_PROPERTY, "true", MuSigOfferFixture.RANGE_MIN_PROPERTY, "0"),
                Map.of(MuSigOfferFixture.RANGE_PROPERTY, "true", MuSigOfferFixture.RANGE_MIN_PROPERTY, "ten"),
                Map.of(MuSigOfferFixture.RANGE_PROPERTY, "true", MuSigOfferFixture.RANGE_MIN_PROPERTY, "100",
                        MuSigOfferFixture.USD_AMOUNT_PROPERTY, "100"),
                Map.of(MuSigOfferFixture.METHODS_PROPERTY, "NO_RAIL"),
                Map.of(MuSigOfferFixture.OWN_PROPERTY, "true", MuSigOfferFixture.MARKET_PROPERTY, "EUR"),
                Map.of(MuSigOfferFixture.OWN_PROPERTY, "true", MuSigOfferFixture.METHODS_PROPERTY, "WISE"),
                Map.of(MuSigOfferFixture.MARKET_PROPERTY, "XMR", MuSigOfferFixture.METHODS_PROPERTY, "SEPA"))) {
            Map<String, String> all = new HashMap<>(properties);
            all.put(MuSigOfferFixture.DIRECTION_PROPERTY, "SELL");
            assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(all::get))
                    .as(properties.toString())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void theAmountCanBeChosen() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "BUY",
                MuSigOfferFixture.USD_AMOUNT_PROPERTY, "3000")::get).orElseThrow();

        assertThat(request.makerDirection()).isEqualTo(Direction.BUY);
        assertThat(request.usdAmount()).isEqualTo(3000);
    }

    // A typo must stop the harness instead of starting it without the offer the scenario expects
    @Test
    void anInvalidValueStopsTheStart() {
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(
                Map.of(MuSigOfferFixture.DIRECTION_PROPERTY, "SEL")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.USD_AMOUNT_PROPERTY, "0")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.USD_AMOUNT_PROPERTY, "ten")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOfferIsAFixedUsdAmountPaidWithZelle() {
        NetworkId maker = MuSigOfferFixture.createMakerNetworkId();

        MuSigOffer offer = MuSigOfferFixture.createOffer(maker,
                new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0, MuSigOfferFixture.MarketChoice.USD, false));

        assertThat(offer.getMakerNetworkId()).isEqualTo(maker);
        assertThat(offer.getDirection()).isEqualTo(Direction.SELL);
        assertThat(offer.getMarket()).isEqualTo(MuSigOfferFixture.BTC_USD);
        assertThat(offer.getAmountSpec()).isEqualTo(new QuoteSideFixedAmountSpec(1_000_000));
        assertThat(offer.getQuoteSidePaymentMethodSpecs())
                .singleElement()
                .satisfies(spec -> assertThat(spec.getPaymentMethod().getPaymentRail()).isEqualTo(FiatPaymentRail.ZELLE));
        assertThat(offer.getOfferOptions()).hasSize(2);
        assertThat(offer.getOfferOptions()).filteredOn(AccountOption.class::isInstance)
                .singleElement()
                .satisfies(option -> assertThat(((AccountOption) option).getPaymentMethod().getPaymentRail())
                        .isEqualTo(FiatPaymentRail.ZELLE));
        assertThat(offer.getOfferOptions()).filteredOn(CollateralOption.class::isInstance).hasSize(1);
    }

    // MB02: a fixed price lets a scenario place the offer inside or outside the price bound of the market price
    @Test
    void aFixedUsdPriceCanBeChosenForAUsdOffer() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.FIXED_PRICE_PROPERTY, "115000")::get).orElseThrow();

        MuSigOffer offer = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(), request);

        assertThat(offer.getPriceSpec()).isEqualTo(new FixPriceSpec(PriceQuote.fromFiatPrice(115_000, "USD")));
        assertThat(MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(),
                new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0, MuSigOfferFixture.MarketChoice.USD, false))
                .getPriceSpec()).isEqualTo(new MarketPriceSpec());
    }

    @Test
    void aFixedPriceIsAPositiveUsdPriceOfTheUsdMarket() {
        for (String price : List.of("0", "-1", "ten", "NaN")) {
            assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                    MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                    MuSigOfferFixture.FIXED_PRICE_PROPERTY, price)::get))
                    .as(price)
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.MARKET_PROPERTY, "XMR",
                MuSigOfferFixture.FIXED_PRICE_PROPERTY, "115000")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOfferCanBeTheUsersOwn() {
        assertThat(MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true")::get).orElseThrow().own()).isTrue();
        assertThat(MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL")::get).orElseThrow().own()).isFalse();
    }

    // My offers lists the own offers of the store, also a deactivated one with a trigger price
    @Test
    void theOwnOfferCanBeDeactivatedAndHaveATriggerPrice() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true",
                MuSigOfferFixture.OWN_DEACTIVATED_PROPERTY, "true",
                MuSigOfferFixture.OWN_TRIGGER_PRICE_PROPERTY, "105000")::get).orElseThrow();

        assertThat(request.ownDeactivated()).isTrue();
        assertThat(request.ownTriggerUsdPrice()).hasValue(105000);
        MuSigOfferFixture.Request plain = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true")::get).orElseThrow();
        assertThat(plain.ownDeactivated()).isFalse();
        assertThat(plain.ownTriggerUsdPrice()).isEmpty();
    }

    // The switch scenario shows the marker and the refusal of an offer without a payment account
    @Test
    void theOwnOfferCanBeWithoutAPaymentAccount() {
        assertThat(MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true",
                MuSigOfferFixture.OWN_WITHOUT_ACCOUNT_PROPERTY, "true")::get).orElseThrow().ownWithoutAccount())
                .isTrue();
        assertThat(MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true")::get).orElseThrow().ownWithoutAccount()).isFalse();
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_WITHOUT_ACCOUNT_PROPERTY, "true")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    // The maker finds the account of an own offer again by its salted ID, as for an offer of the create offer screen;
    // My offers and the activation look it up that way
    @Test
    void theOwnOfferWithAnAccountNamesItAsTheCreateOfferScreenDoes() {
        AccountService accountService = mock(AccountService.class);
        when(accountService.findAccount(MuSigOfferFixture.OWN_ZELLE_ACCOUNT_NAME)).thenReturn(Optional.empty());
        Account<? extends PaymentMethod<?>, ?> account = MuSigOfferFixture.findOrAddOwnZelleAccount(accountService);
        verify(accountService).addPaymentAccount(any());
        MuSigOfferFixture.Request request = new MuSigOfferFixture.Request(Direction.SELL, 100, false, 0,
                MuSigOfferFixture.MarketChoice.USD, false, OptionalDouble.empty(), true);

        MuSigOffer offer = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(), request,
                Optional.of(account));

        assertThat(account.getPaymentMethod()).isEqualTo(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE));
        assertThat(offer.getOfferOptions()).filteredOn(AccountOption.class::isInstance)
                .singleElement()
                .isEqualTo(OfferOptionUtil.createAccountOption(account, offer.getId()))
                .satisfies(option -> assertThat(OfferOptionUtil.findAccountFromSaltedAccountId(Set.of(account),
                        ((AccountOption) option).getSaltedAccountId(), offer.getId())).contains(account));
    }

    @Test
    void theAccountOfTheOwnOfferIsAddedOnce() {
        AccountService accountService = mock(AccountService.class);
        when(accountService.findAccount(MuSigOfferFixture.OWN_ZELLE_ACCOUNT_NAME)).thenReturn(Optional.empty());
        Account<? extends PaymentMethod<?>, ?> account = MuSigOfferFixture.findOrAddOwnZelleAccount(accountService);
        AccountService withTheAccount = mock(AccountService.class);
        when(withTheAccount.findAccount(MuSigOfferFixture.OWN_ZELLE_ACCOUNT_NAME))
                .thenReturn(Optional.of(account));

        assertThat(MuSigOfferFixture.findOrAddOwnZelleAccount(withTheAccount)).isSameAs(account);
        verify(withTheAccount, never()).addPaymentAccount(any());
    }

    @Test
    void aDeactivatedOfferOrATriggerPriceIsForAnOwnOfferAtTheMarketPriceOnly() {
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_DEACTIVATED_PROPERTY, "true")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_TRIGGER_PRICE_PROPERTY, "105000")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true",
                MuSigOfferFixture.FIXED_PRICE_PROPERTY, "100000",
                MuSigOfferFixture.OWN_TRIGGER_PRICE_PROPERTY, "105000")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.OWN_PROPERTY, "true",
                MuSigOfferFixture.OWN_TRIGGER_PRICE_PROPERTY, "-1")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    // The take validation requires one AccountOption per offered payment method
    @Test
    void aMalformedOfferLacksTheAccountOption() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.MALFORMED_PROPERTY, "true")::get).orElseThrow();

        MuSigOffer offer = MuSigOfferFixture.createOffer(MuSigOfferFixture.createMakerNetworkId(), request);

        assertThat(offer.getOfferOptions()).hasOnlyElementsOfType(CollateralOption.class).hasSize(1);
    }

    // Nothing listens there, so a take request never leaves the machine
    @Test
    void theMakerAddressIsLocal() {
        NetworkId maker = MuSigOfferFixture.createMakerNetworkId();

        assertThat(maker.getAddressByTransportTypeMap().values())
                .singleElement()
                .extracting(Address::getHost)
                .isEqualTo("127.0.0.1");
    }

    // Usually the maker's profile is known before the offer
    @Test
    void withoutADelayTheProfileComesFirst() {
        List<String> added = new ArrayList<>();

        MuSigOfferFixture.addInOrder(0, () -> added.add("profile"), () -> added.add("offer"), task -> {
            throw new IllegalStateException("no later step without a delay");
        });

        assertThat(added).containsExactly("profile", "offer");
    }

    // With a delay the offer arrives first, as it can after a start; the profile follows on the later executor
    @Test
    void withADelayTheProfileFollowsTheOffer() {
        List<String> added = new ArrayList<>();
        List<Runnable> later = new ArrayList<>();

        MuSigOfferFixture.addInOrder(40_000, () -> added.add("profile"), () -> added.add("offer"), later::add);

        assertThat(added).containsExactly("offer");
        later.forEach(Runnable::run);
        assertThat(added).containsExactly("offer", "profile");
    }

    @Test
    void theProfileDelayIsRead() {
        MuSigOfferFixture.Request request = MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.PROFILE_DELAY_PROPERTY, "40000")::get).orElseThrow();

        assertThat(request.profileDelayMs()).isEqualTo(40_000);
        assertThatThrownBy(() -> MuSigOfferFixture.fromProperties(Map.of(
                MuSigOfferFixture.DIRECTION_PROPERTY, "SELL",
                MuSigOfferFixture.PROFILE_DELAY_PROPERTY, "-1")::get))
                .isInstanceOf(IllegalStateException.class);
    }
}
