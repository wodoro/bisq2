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

package bisq.desktop.main.content.mu_sig.offer;

import bisq.account.AccountService;
import bisq.account.accounts.fiat.UserDefinedFiatAccount;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.data.Pair;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.desktop.common.threading.UIThread;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.offer.Direction;
import bisq.offer.amount.OfferAmountFormatter;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.RangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferbookPolicy;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.offer.price.spec.PriceSpecFormatter;
import bisq.presentation.formatters.DateFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import bisq.presentation.formatters.PriceFormatter;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationScore;
import bisq.user.reputation.ReputationService;
import com.google.common.base.Joiner;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Getter
@ToString
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class MuSigOfferListItem {
    @EqualsAndHashCode.Include
    private final MuSigOffer offer;
    private final MarketPriceService marketPriceService;
    private final UserProfileService userProfileService;

    private final String quoteCurrencyCode, baseAmountAsString, quoteAmountAsString, paymentMethodsAsString,
            maker, takeOfferButtonText, baseAmountWithSymbol, quoteAmountWithSymbol, offerIntentText, offerId,
            offerDateString, deposit, paymentMethodCurrencyCode;
    private final boolean isMyOffer, hasAnyMatchingAccount, hasFixPrice, isBaseAmountBtc, hasAmountRange;
    private final Market market;
    private final Direction displayDirection;
    private final List<PaymentMethod<?>> paymentMethods;
    private final UserProfile makerUserProfile;
    private final ReputationScore reputationScore;
    private final long offerDate, totalScore;
    private final Map<PaymentMethod<?>, Boolean> accountAvailableByPaymentMethod;
    private final Pin marketPriceByCurrencyMapPin;
    private final Pair<String, String> minAndMaxBaseAmountPair;

    private final Optional<String> noAccountReason;
    private double priceSpecAsPercent = 0;
    private String formattedPercentagePrice = Res.get("data.na"),
            priceWithCodeString = Res.get("data.na"),
            priceTooltip = Res.get("data.na"),
            offerPriceWithSpec = Res.get("data.na");
    private long priceAsLong = 0;
    // The offerbook does not show the offer to other users
    private final BooleanProperty ownOfferPriceOutsideBound = new SimpleBooleanProperty();

    /**
     * Empty while the maker's profile is unknown: the offer and the profile are separate network data, so the offer can
     * arrive first. Such an offer cannot show its maker, reputation or take button.
     */
    public static Optional<MuSigOfferListItem> create(MuSigOffer offer,
                                                      MarketPriceService marketPriceService,
                                                      UserProfileService userProfileService,
                                                      IdentityService identityService,
                                                      ReputationService reputationService,
                                                      AccountService accountService) {
        Optional<UserProfile> makerUserProfile = userProfileService.findUserProfile(offer.getMakersUserProfileId());
        if (makerUserProfile.isEmpty()) {
            log.debug("The offer {} is not listed yet: the profile of its maker is not known", offer.getShortId());
            return Optional.empty();
        }
        return Optional.of(new MuSigOfferListItem(offer, makerUserProfile.get(), marketPriceService,
                userProfileService, identityService, reputationService, accountService));
    }

    /**
     * The security deposit of the offer as a percentage of the trade amount, for example "25%". An offer whose two
     * deposits differ shows both, buyer first; an offer without a collateral option shows N/A.
     */
    static String formatDeposit(Collection<OfferOption> offerOptions) {
        return OfferOptionUtil.findCollateralOption(offerOptions)
                .map(collateral -> {
                    String buyer = PercentageFormatter.formatToPercentWithSymbol(collateral.getBuyerSecurityDeposit(), 0);
                    String seller = PercentageFormatter.formatToPercentWithSymbol(collateral.getSellerSecurityDeposit(), 0);
                    return buyer.equals(seller) ? buyer : buyer + " / " + seller;
                })
                .orElseGet(() -> Res.get("data.na"));
    }

    private MuSigOfferListItem(MuSigOffer offer,
                               UserProfile makerUserProfile,
                               MarketPriceService marketPriceService,
                               UserProfileService userProfileService,
                               IdentityService identityService,
                               ReputationService reputationService,
                               AccountService accountService) {
        this.offer = offer;
        this.makerUserProfile = makerUserProfile;
        this.marketPriceService = marketPriceService;
        this.userProfileService = userProfileService;

        // By the key ID, as MuSigOfferbookPolicy.isListed and the take do: the addresses of an identity's network ID
        // change when the user adds a transport, while its offers keep the earlier ones. Active identities only, as
        // before: the row actions of an own offer (remove) need an active identity.
        isMyOffer = identityService.findActiveIdentityById(offer.getMakerNetworkId().getId()).isPresent();
        quoteCurrencyCode = offer.getMarket().getQuoteCurrencyCode();
        PriceSpec priceSpec = offer.getPriceSpec();
        hasFixPrice = priceSpec instanceof FixPriceSpec;

        AmountSpec amountSpec = offer.getAmountSpec();
        hasAmountRange = amountSpec instanceof RangeAmountSpec;
        market = offer.getMarket();
        isBaseAmountBtc = market.isBaseCurrencyBitcoin();
        baseAmountAsString = OfferAmountFormatter.formatBaseAmount(marketPriceService, offer, false, false);
        baseAmountWithSymbol = String.format("%s %s", baseAmountAsString, market.getBaseCurrencyCode());
        quoteAmountAsString = OfferAmountFormatter.formatQuoteAmount(marketPriceService, amountSpec, priceSpec, market, hasAmountRange, false);
        quoteAmountWithSymbol = String.format("%s %s", quoteAmountAsString, market.getQuoteCurrencyCode());
        minAndMaxBaseAmountPair = new Pair<>(
                OfferAmountFormatter.formatBaseSideMinAmount(marketPriceService, offer, false),
                OfferAmountFormatter.formatBaseSideMaxAmount(marketPriceService, offer, false));

        displayDirection = offer.getDisplayDirection();
        takeOfferButtonText = displayDirection.isBuy()
                ? Res.get("muSig.offer.listing.table.cell.offer.intent.sell", market.getBaseCurrencyName())
                : Res.get("muSig.offer.listing.table.cell.offer.intent.buy", market.getBaseCurrencyName());
        offerIntentText = displayDirection.isBuy()
                ? Res.get("muSig.offer.mine.table.cell.offerType.buying")
                : Res.get("muSig.offer.mine.table.cell.offerType.selling");
        offerId = offer.getShortId().toUpperCase(Locale.ROOT);
        offerDate = offer.getDate();
        offerDateString = DateFormatter.formatDateTime(offerDate);
        deposit = formatDeposit(offer.getOfferOptions());

        List<PaymentMethodSpec<?>> takerSidePaymentMethodSpecs = MuSigOffer.takerSidePaymentMethodSpecs(offer);
        paymentMethodsAsString = Joiner.on("\n")
                .join(takerSidePaymentMethodSpecs.stream()
                        .map(PaymentMethodSpec::getPaymentMethod)
                        .map(PaymentMethod::getDisplayString)
                        .collect(Collectors.toList()));
        paymentMethods = sortPaymentMethods(takerSidePaymentMethodSpecs);
        paymentMethodCurrencyCode = market.isBaseCurrencyBitcoin() ? market.getQuoteCurrencyCode() : market.getBaseCurrencyCode();

        accountAvailableByPaymentMethod = paymentMethods.stream().collect(Collectors.toMap(paymentMethod -> paymentMethod,
                paymentMethod -> !accountService.getAccounts(paymentMethod).isEmpty()));

        hasAnyMatchingAccount = paymentMethods.stream()
                .anyMatch(paymentMethod -> accountService.getAccounts(paymentMethod).stream()
                        .filter(account -> !(account instanceof UserDefinedFiatAccount))
                        .anyMatch(account ->
                                account.getAccountPayload().getSelectedCurrencyCodes().contains(paymentMethodCurrencyCode))
                );

        noAccountReason = hasAnyMatchingAccount
                ? Optional.empty()
                : Optional.of(Res.get("muSig.offer.listing.table.cell.takeOffer.cannotTakeOfferReason.noAccountForOfferPaymentMethods",
                        paymentMethodCurrencyCode));

        reputationScore = reputationService.getReputationScore(makerUserProfile);
        totalScore = reputationScore.getTotalScore();
        maker = makerUserProfile.getUserName();

        marketPriceByCurrencyMapPin = marketPriceService.getMarketPriceByCurrencyMap().addObserver(() ->
                UIThread.run(() -> {
                    updatePriceSpecAsPercent();
                    updateOwnOfferPriceOutsideBound();
                }));
        updatePriceSpecAsPercent();
        updateOwnOfferPriceOutsideBound();
    }

    public void dispose() {
        marketPriceByCurrencyMapPin.unbind();
    }

    // The text which a screen reader reads for the price cell while the marker shows: price, percentage, bound text
    public String getPriceOutsideBoundAccessibleText() {
        return Res.get("muSig.offer.listing.priceOutsideBounds.accessibleText",
                getPriceWithCodeString(), getFormattedPercentagePrice(), MuSigOfferUtil.getPriceOutsideBoundTooltip());
    }

    public boolean isMakerIgnored() {
        return userProfileService.isChatUserIgnored(offer.getMakersUserProfileId());
    }

    public boolean isCanTakeOffer() {
        return hasAnyMatchingAccount && !isMakerIgnored();
    }

    public Optional<String> getCannotTakeOfferReason() {
        if (isMakerIgnored()) {
            return Optional.of(Res.get("offer.takeOffer.makerIgnored.tooltip"));
        }
        return noAccountReason;
    }

    private void updatePriceSpecAsPercent() {
        PriceUtil.findPercentFromMarketPrice(marketPriceService, offer)
                .ifPresent(priceSpecAsPercent -> {
                    this.priceSpecAsPercent = priceSpecAsPercent;
                    formattedPercentagePrice = PercentageFormatter.formatToPercentWithSignAndSymbol(priceSpecAsPercent);
                    PriceSpec priceSpec = offer.getPriceSpec();
                    priceTooltip = PriceSpecFormatter.getFormattedPriceSpecWithoutPrice(priceSpec);
                    offerPriceWithSpec = priceTooltip.replace("\n", ": ");
                    Optional<PriceQuote> priceQuote = PriceUtil.findQuote(marketPriceService, priceSpec, offer.getMarket());
                    priceWithCodeString = priceQuote.map(PriceFormatter::formatWithCode).orElse("");
                    priceAsLong = priceQuote.map(PriceQuote::getValue).orElse(0L);
                });
    }

    private void updateOwnOfferPriceOutsideBound() {
        ownOfferPriceOutsideBound.set(isMyOffer && MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
    }

    private static List<PaymentMethod<?>> sortPaymentMethods(List<PaymentMethodSpec<?>> paymentMethodSpecs) {
        return paymentMethodSpecs.stream()
                .<PaymentMethod<?>>map(PaymentMethodSpec::getPaymentMethod)
                .sorted(Comparator.comparing((PaymentMethod<?> method) -> method.isCustomPaymentMethod())
                        .thenComparing(PaymentMethod::getDisplayString))
                .toList();
    }
}
