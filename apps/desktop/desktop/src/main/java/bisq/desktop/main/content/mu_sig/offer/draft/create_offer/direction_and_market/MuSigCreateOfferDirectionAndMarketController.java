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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.direction_and_market;

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.observable.Pin;
import bisq.common.util.StringUtils;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.main.content.components.MarketImageComposition;
import bisq.desktop.main.content.mu_sig.offer.listing.MarketType;
import bisq.desktop.main.content.mu_sig.offer.listing.MuSigAllowedMarkets;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferbookPolicy;
import bisq.offer.mu_sig.MuSigOfferbookService;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.settings.SettingsService;
import com.google.common.annotations.VisibleForTesting;
import javafx.scene.layout.StackPane;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static bisq.desktop.main.content.mu_sig.offer.draft.create_offer.direction_and_market.MuSigCreateOfferDirectionAndMarketModel.MARKET_ICON_CACHE;

@Slf4j
public class MuSigCreateOfferDirectionAndMarketController implements Controller {
    private final MuSigCreateOfferDirectionAndMarketModel model;
    @Getter
    private final MuSigCreateOfferDirectionAndMarketView view;
    private final Runnable onNextHandler;
    private final MarketPriceService marketPriceService;
    private final MuSigOfferbookService muSigOfferbookService;
    private final SettingsService settingsService;
    private final IdentityService identityService;
    private final Set<Subscription> subscriptions = new HashSet<>();
    private final Set<Pin> pins = new HashSet<>();
    private final DirectionSelection directionSelection;
    private final MarketSelection marketSelection;

    public MuSigCreateOfferDirectionAndMarketController(ServiceProvider serviceProvider,
                                                        CreateOfferUseCase createOfferUseCase,
                                                        Runnable onNextHandler) {
        marketSelection = createOfferUseCase.getMarketSelection();
        directionSelection = createOfferUseCase.getDirectionSelection();

        this.onNextHandler = onNextHandler;
        marketPriceService = serviceProvider.getBondedRolesService().getMarketPriceService();
        muSigOfferbookService = serviceProvider.getOfferService().getMuSigOfferService().getMuSigOfferbookService();
        identityService = serviceProvider.getIdentityService();
        settingsService = serviceProvider.getSettingsService();

        List<MarketTypeListItem> marketTypeListItems = List.of(
                new MarketTypeListItem(MarketType.FIAT),
                new MarketTypeListItem(MarketType.OTHER)
        );
        model = new MuSigCreateOfferDirectionAndMarketModel(marketTypeListItems);
        view = new MuSigCreateOfferDirectionAndMarketView(model, this);
    }

    @VisibleForTesting
    MuSigCreateOfferDirectionAndMarketModel getModel() {
        return model;
    }

    @Override
    public void onActivate() {
        model.getPaymentCurrencySearchText().set("");
        model.getMarketTypeSelectable().set(MuSigAllowedMarkets.isMarketTypeSelectable());
        Market draftMarket = marketSelection.getMarket();
        if (draftMarket != null && !MuSigAllowedMarkets.isAllowed(draftMarket)) {
            marketSelection.onSetMarket(MuSigAllowedMarkets.getFallbackMarket(
                    Optional.ofNullable(settingsService.getMuSigLastSelectedFiatMarket().get())));
        }

        pins.add(FxBindings.bind(model.getDisplayDirection()).to(directionSelection.displayDirectionObservable()));

        pins.add(marketSelection.marketObservable().addObserver(market
                -> UIThread.run(() -> {
            String baseCurrencyName = market.getBaseCurrencyName();
            String quoteCurrencyName = market.getQuoteCurrencyName();
            model.getHeadlineText().set(Res.get("muSig.offer.create.directionAndMarket.headline", baseCurrencyName, quoteCurrencyName));
            model.getBuyButtonText().set(Res.get("muSig.offer.create.directionAndMarket.buyButton", baseCurrencyName));
            model.getSellButtonText().set(Res.get("muSig.offer.create.directionAndMarket.sellButton", baseCurrencyName));

            StackPane marketIcons = MarketImageComposition.getMarketIcons(market, MARKET_ICON_CACHE);
            model.getTradePairImage().set(marketIcons);

            model.getSelectedMarketTypeListItem().set(new MarketTypeListItem(MarketType.from(market)));
        })));

        subscriptions.add(EasyBind.subscribe(model.getSelectedMarketTypeListItem(), selectedMarketTypeListItem -> {
            if (selectedMarketTypeListItem == null) {
                return;
            }

            Market selectedMarket = marketSelection.getMarket();
            List<Market> markets = MuSigAllowedMarkets.getMarkets(selectedMarketTypeListItem.getMarketType());
            // We do not update num offers dynamically as the selection drop down is not expected to stay open long.
            // One pass over the offers, not one per market, as this runs on the UI thread. Counts the offers which
            // the offerbook lists.
            Map<Market, Long> numOffersByMarket = muSigOfferbookService.getOffers().stream()
                    .filter(offer -> MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService))
                    .collect(Collectors.groupingBy(MuSigOffer::getMarket, Collectors.counting()));
            List<MarketListItem> items = markets.stream()
                    .filter(marketPriceService::hasMarketPrice)
                    .map(market -> {
                        long numOffersInMarket = numOffersByMarket.getOrDefault(market, 0L);
                        MarketListItem item = new MarketListItem(market, numOffersInMarket);
                        if (market.equals(selectedMarket)) {
                            model.getSelectedMarketListItem().set(item);
                        }
                        return item;
                    })
                    .collect(Collectors.toList());
            model.getMarketListItems().setAll(items);
        }));

        subscriptions.add(EasyBind.subscribe(model.getPaymentCurrencySearchText(), searchText -> {
            if (StringUtils.isEmpty(searchText)) {
                model.getFilteredMarketListItems().setPredicate(item -> true);
            } else {
                String search = searchText.toLowerCase();
                model.getFilteredMarketListItems().setPredicate(item ->
                        item.getDisplayString().toLowerCase().contains(search)
                );
            }
        }));
    }

    @Override
    public void onDeactivate() {
        subscriptions.forEach(Subscription::unsubscribe);
        subscriptions.clear();
        pins.forEach(Pin::unbind);
        pins.clear();
    }

    void onSelectDisplayDirection(Direction displayDirection) {
        directionSelection.onSetDisplayDirection(displayDirection);
        onNextHandler.run();
    }

    void onSelectMarketListItem(MarketListItem item) {
        if (item != null) {
            marketSelection.onSetMarket(item.getMarket());
        }
    }

    void onSelectMarketTypeListItem(MarketTypeListItem listItem) {
        if (listItem != null
                && (listItem.getMarketType() == MarketType.FIAT || model.getMarketTypeSelectable().get())) {
            model.getSelectedMarketTypeListItem().set(listItem);
        }
    }

    private Optional<MarketListItem> findMarketListItem(Market market) {
        return model.getMarketListItems().stream()
                .filter(m -> m.getMarket().equals(market))
                .findAny();
    }
}
