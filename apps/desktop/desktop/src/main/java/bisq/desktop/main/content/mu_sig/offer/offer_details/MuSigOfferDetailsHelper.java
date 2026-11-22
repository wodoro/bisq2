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

package bisq.desktop.main.content.mu_sig.offer.offer_details;

import bisq.account.payment_method.PaymentMethodSpecFormatter;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.asset.Asset;
import bisq.common.market.Market;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.desktop.main.content.mu_sig.MuSigTradeFeeDisplay;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.Amount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixAtMarketPriceDetails;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixPriceDetails;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FloatPriceDetails;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FormattedFixedOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FormattedRangeOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.MarketPriceDetails;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.OfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.PriceDetails;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.SecurityDepositInfo;
import bisq.i18n.Res;
import bisq.offer.amount.OfferAmountUtil;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.FixedAmountSpec;
import bisq.offer.amount.spec.RangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import bisq.presentation.formatters.PriceFormatter;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static bisq.presentation.formatters.AmountFormatter.formatAmount;
import static bisq.presentation.formatters.AmountFormatter.formatAmountWithCode;
import static com.google.common.base.Preconditions.checkArgument;


@Slf4j
class MuSigOfferDetailsHelper {

    //
    // SecurityDeposit
    //

    static Optional<SecurityDepositInfo> createSecurityDepositInfo(MuSigOffer offer, Optional<OfferAmounts> offerAmounts) {
        // The view shows one percent for both traders, so an offer without a collateral option or with
        // different deposits has no deposit info. The take policy refuses such an offer.
        Optional<CollateralOption> collateralOption = OfferOptionUtil.findCollateralOption(offer.getOfferOptions())
                .filter(option -> Double.compare(option.getBuyerSecurityDeposit(), option.getSellerSecurityDeposit()) == 0);
        if (collateralOption.isEmpty()) {
            return Optional.empty();
        }
        double securityDepositAsPercent = collateralOption.get().getBuyerSecurityDeposit();
        String formattedPercent = PercentageFormatter.formatToPercentWithSymbol(securityDepositAsPercent, 0);
        // A listed offer comes from a peer and no policy has checked it. Its fraction or its market can
        // be one that the deposit rule refuses (not a whole number of basis points, no Bitcoin leg); such
        // an offer cannot be taken, so it has no deposit amount to show.
        Optional<Amount> securityDepositAsBTC = offerAmounts
                .flatMap(amounts -> findSecurityDepositAsBTC(offer.getMarket(), amounts, securityDepositAsPercent));
        return Optional.of(new SecurityDepositInfo(securityDepositAsPercent, securityDepositAsBTC, formattedPercent));
    }

    static Optional<Amount> findSecurityDepositAsBTC(Market market,
                                                     OfferAmounts offerAmounts,
                                                     double securityDepositAsPercent) {
        return switch (offerAmounts) {
            case RangeOfferAmounts rangeAmounts -> {
                Optional<Monetary> minSecurityDeposit = OfferAmountUtil.findSecurityDepositAsBTC(market,
                        rangeAmounts.baseSide().minAmount(),
                        rangeAmounts.quoteSide().minAmount(),
                        securityDepositAsPercent);
                Optional<Monetary> maxSecurityDeposit = OfferAmountUtil.findSecurityDepositAsBTC(market,
                        rangeAmounts.baseSide().maxAmount(),
                        rangeAmounts.quoteSide().maxAmount(),
                        securityDepositAsPercent);
                yield minSecurityDeposit.isPresent() && maxSecurityDeposit.isPresent()
                        ? Optional.of(new RangeAmount(minSecurityDeposit.get(), maxSecurityDeposit.get()))
                        : Optional.empty();
            }
            case FixedOfferAmounts fixedAmounts -> OfferAmountUtil.findSecurityDepositAsBTC(market,
                            fixedAmounts.baseSide().amount(),
                            fixedAmounts.quoteSide().amount(),
                            securityDepositAsPercent)
                    .map(FixedAmount::new);
            default -> throw new IllegalStateException("Unexpected amounts type: " + offerAmounts);
        };
    }

    //
    // Trade fee
    //

    // The viewer made an own offer and pays the maker fee; any other offer the viewer would take and pay the taker
    // fee. The text names the role next to the value.
    static String formatTradeFeeLine(MuSigOffer offer, Optional<OfferAmounts> offerAmounts, boolean isMyOffer) {
        return formatTradeFeeLine(offer, offerAmounts, isMyOffer, MuSigTradeFee.SCHEDULE);
    }

    @VisibleForTesting
    static String formatTradeFeeLine(MuSigOffer offer, Optional<OfferAmounts> offerAmounts, boolean isMyOffer,
                                     MuSigTradeFee.Schedule schedule) {
        String tradeFee = formatTradeFee(offer, offerAmounts, isMyOffer, schedule);
        return Res.get(isMyOffer ? "muSig.offer.details.tradeFee.maker" : "muSig.offer.details.tradeFee.taker",
                tradeFee);
    }

    // The trade fee of the viewer's role, from the rule the DepositTx pays. N/A for a market without a
    // Bitcoin leg or for amounts the fee rule refuses.
    static String formatTradeFee(MuSigOffer offer, Optional<OfferAmounts> offerAmounts, boolean isMaker,
                                 MuSigTradeFee.Schedule schedule) {
        return offerAmounts
                .flatMap(amounts -> findBtcSideAmount(offer.getMarket(), amounts))
                .map(amount -> switch (amount) {
                    case FixedAmount a ->
                            MuSigTradeFeeDisplay.formatFee(offer, a.amount().getValue(), isMaker, schedule);
                    case RangeAmount a -> MuSigTradeFeeDisplay.formatFeeRange(offer,
                            a.minAmount().getValue(), a.maxAmount().getValue(), isMaker, schedule);
                    default -> throw new IllegalStateException("Unexpected amount type: " + amount);
                })
                .orElseGet(() -> Res.get("data.na"));
    }

    static Optional<Amount> findBtcSideAmount(Market market, OfferAmounts offerAmounts) {
        Amount btcSide = market.isBaseCurrencyBitcoin() ? offerAmounts.baseSide() : offerAmounts.quoteSide();
        String code = switch (btcSide) {
            case FixedAmount a -> a.amount().getCode();
            case RangeAmount a -> a.maxAmount().getCode();
            default -> throw new IllegalStateException("Unexpected amount type: " + btcSide);
        };
        return Asset.isBtc(code) ? Optional.of(btcSide) : Optional.empty();
    }

    // From bisq.offer.amount.OfferAmountFormatter#formatDepositAmountAsBTC(Monetary)
    static String formatDepositAmountAsBTC(Monetary monetary, boolean withCode) {
        checkArgument(Asset.isBtc(monetary.getCode()));
        return withCode ?
                formatAmountWithCode(Coin.asBtcFromValue(monetary.getValue()), false) :
                formatAmount(Coin.asBtcFromValue(monetary.getValue()), false);
    }

    //
    // Price details
    //

    static Optional<PriceDetails> getPriceDetails(MarketPriceService marketPriceService,
                                                  PriceSpec priceSpec,
                                                  Market market) {

        Optional<Double> percentFromMarketPrice = PriceUtil.findPercentFromMarketPrice(marketPriceService, priceSpec, market);

        // Check if market price is available
        double percent;
        if (percentFromMarketPrice.isEmpty()) {
            log.warn("No market price available");
            return Optional.empty();
        } else {
            percent = percentFromMarketPrice.get();
        }

        // Prepare percent information for display
        String aboveOrBelow = percent > 0 ? Res.get("offer.price.above") : Res.get("offer.price.below");
        String percentAsString = percentFromMarketPrice.map(Math::abs).map(PercentageFormatter::formatToPercentWithSymbol)
                .orElseGet(() -> Res.get("data.na"));

        // Get market price information
        String codes = market.getMarketCodes();
        Optional<PriceQuote> marketPriceQuote = marketPriceService.findMarketPrice(market).map(MarketPrice::getPriceQuote);
        String marketPriceAsString = marketPriceQuote.map(PriceFormatter::format).orElseGet(() -> Res.get("data.na"));

        // Handle market price or float price at market rate
        if ((priceSpec instanceof FloatPriceSpec || priceSpec instanceof MarketPriceSpec) && percent == 0) {
            return Optional.of(new MarketPriceDetails());
        }

        // Handle float price (not at market rate)
        if (priceSpec instanceof FloatPriceSpec) {
            return Optional.of(new FloatPriceDetails(marketPriceAsString, codes, percentAsString, aboveOrBelow));
        }

        // Handle fixed price spec
        if (priceSpec instanceof FixPriceSpec) {
            return percent == 0 ?
                    Optional.of(new FixAtMarketPriceDetails(marketPriceAsString, codes)) :
                    Optional.of(new FixPriceDetails(marketPriceAsString, codes, percentAsString, aboveOrBelow));
        }

        throw new IllegalStateException("Unexpected priceSpec type: " + priceSpec);
    }

    //
    // Offer Amounts
    //

    static Optional<OfferAmounts> getOfferAmounts(MarketPriceService marketPriceService, MuSigOffer offer) {
        return getOfferAmounts(marketPriceService, offer.getMarket(), offer.getAmountSpec(), offer.getPriceSpec());
    }

    static Optional<OfferAmounts> getOfferAmounts(MarketPriceService marketPriceService,
                                                  Market market,
                                                  AmountSpec amountSpec,
                                                  PriceSpec priceSpec) {
        return
                switch (amountSpec) {
                    case RangeAmountSpec a ->
                            getRangeOfferAmounts(marketPriceService, a, priceSpec, market).map(OfferAmounts.class::cast);
                    case FixedAmountSpec a ->
                            getFixedOfferAmounts(marketPriceService, a, priceSpec, market).map(OfferAmounts.class::cast);
                    default -> {
                        log.warn("Unexpected amountSpec type: {}", amountSpec);
                        yield Optional.empty();
                    }
                };
    }

    static Optional<RangeOfferAmounts> getRangeOfferAmounts(MarketPriceService marketPriceService,
                                                            RangeAmountSpec amountSpec,
                                                            PriceSpec priceSpec,
                                                            Market market) {
        Optional<Monetary> minBaseSideAmount = OfferAmountUtil.findBaseSideMinAmount(marketPriceService, amountSpec, priceSpec, market);
        Optional<Monetary> maxBaseSideAmount = OfferAmountUtil.findBaseSideMaxAmount(marketPriceService, amountSpec, priceSpec, market);
        Optional<Monetary> minQuoteSideAmount = OfferAmountUtil.findQuoteSideMinAmount(marketPriceService, amountSpec, priceSpec, market);
        Optional<Monetary> maxQuoteSideAmount = OfferAmountUtil.findQuoteSideMaxAmount(marketPriceService, amountSpec, priceSpec, market);

        // Return empty if any required amount is missing
        if (minBaseSideAmount.isEmpty() || maxBaseSideAmount.isEmpty() ||
                minQuoteSideAmount.isEmpty() || maxQuoteSideAmount.isEmpty()) {
            log.warn("Unable to calculate one or more range amounts for market: {}", market);
            return Optional.empty();
        }

        return Optional.of(new RangeOfferAmounts(
                new RangeAmount(minBaseSideAmount.get(), maxBaseSideAmount.get()),
                new RangeAmount(minQuoteSideAmount.get(), maxQuoteSideAmount.get())));
    }

    static Optional<FixedOfferAmounts> getFixedOfferAmounts(MarketPriceService marketPriceService,
                                                            FixedAmountSpec amountSpec,
                                                            PriceSpec priceSpec,
                                                            Market market) {
        Optional<Monetary> fixBaseSideAmount = OfferAmountUtil.findBaseSideFixedAmount(marketPriceService, amountSpec, priceSpec, market);
        Optional<Monetary> fixQuoteSideAmount = OfferAmountUtil.findQuoteSideFixedAmount(marketPriceService, amountSpec, priceSpec, market);

        // Return empty if any required amount is missing
        if (fixBaseSideAmount.isEmpty() || fixQuoteSideAmount.isEmpty()) {
            log.warn("Unable to calculate one or more fixed amounts for market: {}", market);
            return Optional.empty();
        }

        return Optional.of(new FixedOfferAmounts(
                new FixedAmount(fixBaseSideAmount.get()),
                new FixedAmount(fixQuoteSideAmount.get())));
    }

    static FormattedRangeOfferAmounts formatRangeOfferAmounts(RangeOfferAmounts rangeOfferAmounts) {
        return new FormattedRangeOfferAmounts(
                AmountFormatter.formatBaseAmount(rangeOfferAmounts.baseSide().minAmount()),
                AmountFormatter.formatBaseAmount(rangeOfferAmounts.baseSide().maxAmount()),
                AmountFormatter.formatQuoteAmount(rangeOfferAmounts.quoteSide().minAmount()),
                AmountFormatter.formatQuoteAmount(rangeOfferAmounts.quoteSide().maxAmount())
        );
    }

    static FormattedFixedOfferAmounts formatFixedOfferAmounts(FixedOfferAmounts fixedOfferAmounts) {
        return new FormattedFixedOfferAmounts(
                AmountFormatter.formatBaseAmount(fixedOfferAmounts.baseSide().amount()),
                AmountFormatter.formatQuoteAmount(fixedOfferAmounts.quoteSide().amount())
        );
    }

    /** The payment methods of the side the taker chooses from: the non-Bitcoin side, which the market decides. */
    static String formatTakerSidePaymentMethods(MuSigOffer offer) {
        return PaymentMethodSpecFormatter.fromPaymentMethodSpecs(MuSigOffer.takerSidePaymentMethodSpecs(offer));
    }

    // A BTC/fiat market keeps its fiat texts; on other markets the taker side is not fiat
    static String getTakerSidePaymentMethodDescription(MuSigOffer offer) {
        boolean isSingle = MuSigOffer.takerSidePaymentMethodSpecs(offer).size() == 1;
        if (offer.getMarket().isBtcFiatMarket()) {
            return isSingle
                    ? Res.get("muSig.offer.details.quoteSidePaymentMethodDescription")
                    : Res.get("muSig.offer.details.quoteSidePaymentMethodDescriptions");
        }
        return isSingle
                ? Res.get("muSig.offer.details.takerSidePaymentMethodDescription")
                : Res.get("muSig.offer.details.takerSidePaymentMethodDescriptions");
    }
}
