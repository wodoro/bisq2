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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.review;

import bisq.account.accounts.Account;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpecFormatter;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.common.market.Market;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.KeyHandlerUtil;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.common.view.Controller;
import bisq.desktop.main.content.mu_sig.MuSigSecurityDepositDisplay;
import bisq.desktop.main.content.mu_sig.MuSigTradeFeeDisplay;
import bisq.desktop.main.content.mu_sig.offer.draft.MuSigAmountStepFormatter;
import bisq.desktop.main.content.mu_sig.offer.draft.MuSigTriggerPriceFormatter;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferPolicyTexts;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.mu_sig.offer.draft.components.MuSigReviewDataDisplay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.Direction;
import bisq.offer.amount.OfferAmountUtil;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.RangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigTriggerPriceException;
import bisq.offer.mu_sig.TriggerPrice;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.DraftSnapshot;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import bisq.presentation.formatters.PriceFormatter;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigNewTradesNotAllowedException;
import bisq.trade.mu_sig.NoUsableBurningmanSnapshotException;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import com.google.common.base.Joiner;
import javafx.scene.input.KeyEvent;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

@Slf4j
public class MuSigCreateOfferReviewController implements Controller {
    private final MuSigCreateOfferReviewModel model;
    @Getter
    private final MuSigCreateOfferReviewView view;
    private final Consumer<Boolean> mainButtonsVisibleHandler;
    private final Consumer<NavigationTarget> closeAndNavigateToHandler;
    private final MuSigReviewDataDisplay muSigReviewDataDisplay;
    private final MuSigService muSigService;
    private final CreateOfferUseCase createOfferUseCase;

    public MuSigCreateOfferReviewController(ServiceProvider serviceProvider,
                                            CreateOfferUseCase createOfferUseCase,
                                            Consumer<Boolean> mainButtonsVisibleHandler,
                                            Consumer<NavigationTarget> closeAndNavigateToHandler) {
        this.createOfferUseCase = createOfferUseCase;

        this.mainButtonsVisibleHandler = mainButtonsVisibleHandler;
        this.closeAndNavigateToHandler = closeAndNavigateToHandler;
        muSigService = serviceProvider.getMuSigService();

        muSigReviewDataDisplay = new MuSigReviewDataDisplay();

        model = new MuSigCreateOfferReviewModel();
        view = new MuSigCreateOfferReviewView(model, this, muSigReviewDataDisplay.getRoot());
    }

    public void initialize() {
        // The wizard calls this on every visit of the review. If a check below throws, the offer and the account check
        // of an earlier visit must not stay behind for publishOffer.
        model.setOffer(null);
        model.setAccountsShareableWithPeer(false);
        model.setTriggerPrice(Optional.empty());

        // One synchronized capture: the offer parts and the displayed values come from the same
        // snapshot, so a concurrent market-price update cannot make them diverge.
        CreateOfferUseCase.Handoff handoff = createOfferUseCase.getHandoff()
                .orElseThrow(() -> new IllegalStateException("The draft is not ready for review"));
        DraftSnapshot snapshot = handoff.snapshot();
        Direction displayDirection = snapshot.displayDirection();

        Map<PaymentMethod<?>, Account<?, ?>> accountByPaymentMethod = snapshot.accountByPaymentMethod();
        List<PaymentMethod<?>> paymentMethods = handoff.paymentMethods();
        model.setPaymentMethods(paymentMethods);
        model.setPaymentMethodDescription(
                paymentMethods.size() == 1
                        ? Res.get("muSig.offer.create.review.paymentMethod.description")
                        : Res.get("muSig.offer.create.review.paymentMethods.description")
        );
        verifyPaymentMethods(paymentMethods);

        List<String> accountNames = accountByPaymentMethod.values().stream()
                .sorted(Comparator.comparing(o -> o.getPaymentMethod().getPaymentRailName()))
                .map(Account::getAccountName)
                .toList();
        model.setPaymentMethodDetails(Joiner.on(", ").join(accountNames));


        model.setPaymentMethodsDisplayString(PaymentMethodSpecFormatter.fromPaymentMethods(paymentMethods));

        applyData(handoff);
        model.setAmountStepViolation(snapshot.findAmountStepViolation());
        createOfferUseCase.getTriggerPrice().ifPresent(triggerPrice ->
                applyTriggerPrice(triggerPrice, handoff.direction()));

        MuSigOffer offer = muSigService.createAndGetMuSigOffer(handoff.offerId(),
                handoff.direction(),
                handoff.market(),
                handoff.amountSpec(),
                handoff.priceSpec(),
                handoff.paymentMethods(),
                handoff.offerOptions());
        model.setOffer(offer);
        // The rule of the offer domain, which refuses the publish of such an offer too; checked here to explain it
        // before the call
        model.setAccountsShareableWithPeer(muSigService.canShareAccountsWithPeer(offer));

        // The maker's trade fee from the rule the DepositTx pays, as in the take review. The mining fee
        // note keys on the Bitcoin-side offer direction, because the display direction is
        // altcoin-denominated in Altcoin-Bitcoin markets.
        model.setFee(formatMakersTradeFee(offer));
        model.setFeeDetails(handoff.direction().isSell()
                ? Res.get("muSig.offer.create.review.makerPaysMinerFee")
                : Res.get("muSig.offer.create.review.sellerPaysMinerFeeLong"));
    }

    private String formatMakersTradeFee(MuSigOffer offer) {
        boolean isBaseCurrencyBitcoin = offer.getMarket().isBaseCurrencyBitcoin();
        if (model.isRangeAmount()) {
            Monetary min = isBaseCurrencyBitcoin ? model.getMinBaseSideAmount() : model.getMinQuoteSideAmount();
            Monetary max = isBaseCurrencyBitcoin ? model.getMaxBaseSideAmount() : model.getMaxQuoteSideAmount();
            return MuSigTradeFeeDisplay.formatFeeRange(offer, min.getValue(), max.getValue(), true);
        }
        Monetary fixed = isBaseCurrencyBitcoin ? model.getFixBaseSideAmount() : model.getFixQuoteSideAmount();
        return MuSigTradeFeeDisplay.formatFee(offer, fixed.getValue(), true);
    }

    public void publishOffer() {
        // The Create offer button and the Enter key both call this. Once a publish runs or succeeded, another call
        // would add and broadcast the offer a second time.
        if (model.isPublishInFlight() || model.getShowCreateOfferSuccess().get()) {
            return;
        }
        // initialize() did not complete, so nothing was checked that could be published
        if (model.getOffer() == null) {
            log.warn("The offer is not published: the review of the draft did not complete");
            onPublishRefused(Res.get("muSig.offer.create.publishError.warning"));
            return;
        }
        // The trade service rejects every take of such an offer, so it is not published (BT-31)
        if (!model.isAccountsShareableWithPeer()) {
            onPublishRefused(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
            return;
        }
        if (model.getAmountStepViolation().isPresent()) {
            onPublishRefused(MuSigAmountStepFormatter.formatViolationWarningAtReview(model.getAmountStepViolation().get()));
            return;
        }
        MuSigOffer muSigOffer = model.getOffer();
        model.setPublishInFlight(true);
        CompletableFuture<BroadcastResult> publish;
        try {
            publish = model.getTriggerPrice().isPresent()
                    ? muSigService.publishOffer(muSigOffer, model.getTriggerPrice().get())
                    : muSigService.publishOffer(muSigOffer);
        } catch (UserProfileBannedException e) {
            // We do not inform banned users about being banned
            model.setPublishInFlight(false);
            return;
        } catch (RateLimitExceededException e) {
            onPublishRefused(Res.get("muSig.offer.create.rateLimitsExceeded.publish.warning"));
            return;
        } catch (MuSigOfferPolicyException e) {
            onPublishRefused(MuSigOfferPolicyTexts.get(e.getRejection()));
            return;
        } catch (NoUsableBurningmanSnapshotException e) {
            onPublishRefused(Res.get("muSig.offer.create.noBurningmanSnapshot.warning"));
            return;
        } catch (MuSigNewTradesNotAllowedException e) {
            onPublishRefused(Res.get("muSig.offer.create.newTradesNotAllowed.warning"));
            return;
        } catch (TradeRestrictedException e) {
            onPublishRefused(TradeExceptionHandler.localizedMessage(e));
            return;
        } catch (MuSigOfferAccountNotShareableException e) {
            // The offer domain refuses it as well; the check above explains it before the call in the usual case
            onPublishRefused(Res.get("muSig.offer.create.accountSecretNotShareable.warning"));
            return;
        } catch (MuSigTriggerPriceException e) {
            // The market price can have met it since the price step
            onPublishRefused(MuSigTriggerPriceFormatter.formatRefusalWarningAtReview(e.getRefusal(),
                    TriggerPrice.isMetBelow(muSigOffer.getDirection(), muSigOffer.getMarket())));
            return;
        } catch (RuntimeException e) {
            // Thrown before the offer was added: MuSigOfferService.publishAndAddOffer reports a failure after the add
            // through the future. For example MuSig was switched off after the review opened.
            log.error("Publishing the offer failed before it was added to My offers", e);
            onPublishRefused(Res.get("muSig.offer.create.publishError.warning"));
            return;
        }
        publish.whenComplete((result, throwable) -> UIThread.run(() -> onPublishCompleted(muSigOffer, result, throwable)));
    }

    // Nothing was added to My offers, so the user can publish again once the cause is gone
    private void onPublishRefused(String warning) {
        model.setPublishInFlight(false);
        new Popup().warning(warning).show();
    }

    private void onPublishCompleted(MuSigOffer muSigOffer, @Nullable BroadcastResult result, @Nullable Throwable throwable) {
        model.setPublishInFlight(false);
        if (throwable != null) {
            log.error("Offer publishing failed", throwable);
            // MuSigOfferService.publishAndAddOffer added the offer to My offers before the broadcast failed, and the
            // periodic republish retries it. A second publish would add it again, so the review is left.
            // The cause is in the log only: its message is not written for users
            new Popup().warning(Res.get("muSig.offer.create.publishFailed.warning"))
                    .onClose(() -> closeAndNavigateToHandler.accept(NavigationTarget.MU_SIG_MY_OFFERS))
                    .show();
            return;
        }
        model.getShowCreateOfferSuccess().set(true);
        mainButtonsVisibleHandler.accept(false);
        muSigService.getSelectedMuSigOffer().set(muSigOffer);
        if (result != null) {
            result.forEach(future -> future.whenComplete((res, t) -> {
                if (t == null) {
                    log.info("Offer published. result={}", res);
                } else {
                    log.error("Offer publishing failed", t);
                }
            }));
        }
    }

    private void applyTriggerPrice(PriceQuote triggerPrice, Direction offerDirection) {
        model.setTriggerPrice(Optional.of(triggerPrice));
        String codes = triggerPrice.getMarket().getMarketCodes();
        model.setTriggerPriceWithCode(Res.get("muSig.offer.wizard.review.price", PriceFormatter.format(triggerPrice), codes));
        model.setTriggerPriceDetails(MuSigTriggerPriceFormatter.formatCondition(
                TriggerPrice.isMetBelow(offerDirection, triggerPrice.getMarket())));
    }

    // direction is from user perspective not offer direction
    private void applyData(CreateOfferUseCase.Handoff handoff) {
        DraftSnapshot snapshot = handoff.snapshot();
        Direction displayDirection = snapshot.displayDirection();
        AmountSpec amountSpec = snapshot.amountSpec();
        PriceSpec priceSpec = snapshot.priceSpec();
        Market market = snapshot.market();

        model.setCrypto(market.isCrypto());

        model.setPriceSpec(priceSpec);

        Optional<PriceQuote> priceQuote = snapshot.resolvedPriceQuote();
        String formattedPrice = priceQuote
                .map(PriceFormatter::format)
                .orElse("");
        String codes = priceQuote.map(e -> e.getMarket().getMarketCodes()).orElse("");
        model.setPriceWithCode(Res.get("muSig.offer.wizard.review.price", formattedPrice, codes));
        model.setPrice(formattedPrice);
        model.setPriceCode(codes);

        applyPriceDetails(snapshot);

        double securityDeposit = OfferOptionUtil.findSymmetricSecurityDepositPercent(handoff.offerOptions()).orElseThrow();
        model.setSecurityDepositAsPercent(securityDeposit);
        String securityDepositAsPercent = PercentageFormatter.formatToPercentWithSymbol(securityDeposit, 0);
        model.setFormattedSecurityDepositAsPercent(securityDepositAsPercent);

        model.setRangeAmount(amountSpec instanceof RangeAmountSpec);
        String currentToSendMinAmount = null, currentToReceiveMinAmount = null,
                currentToReceiveMaxOrFixedAmount, currentToSendMaxOrFixedAmount,
                toSendAmountDescription, toSendCode, toReceiveAmountDescription, toReceiveCode;
        PriceQuote resolvedQuote = priceQuote.orElseThrow();
        if (model.isRangeAmount()) {
            Monetary minBaseSideAmount = OfferAmountUtil.findBaseSideMinAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setMinBaseSideAmount(minBaseSideAmount);
            Monetary maxBaseSideAmount = OfferAmountUtil.findBaseSideMaxAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setMaxBaseSideAmount(maxBaseSideAmount);

            Monetary minQuoteSideAmount = OfferAmountUtil.findQuoteSideMinAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setMinQuoteSideAmount(minQuoteSideAmount);
            Monetary maxQuoteSideAmount = OfferAmountUtil.findQuoteSideMaxAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setMaxQuoteSideAmount(maxQuoteSideAmount);

            String formattedMinQuoteAmount = AmountFormatter.formatQuoteAmount(minQuoteSideAmount);
            String formattedMinBaseAmount = AmountFormatter.formatBaseAmount(minBaseSideAmount);
            String formattedMaxQuoteAmount = AmountFormatter.formatQuoteAmount(maxQuoteSideAmount);
            String formattedMaxBaseAmount = AmountFormatter.formatBaseAmount(maxBaseSideAmount);
            if (displayDirection.isSell()) {
                currentToSendMinAmount = formattedMinBaseAmount;
                currentToSendMaxOrFixedAmount = formattedMaxBaseAmount;
                currentToReceiveMinAmount = formattedMinQuoteAmount;
                currentToReceiveMaxOrFixedAmount = formattedMaxQuoteAmount;

                toSendCode = maxBaseSideAmount.getCode();
                toReceiveCode = maxQuoteSideAmount.getCode();
            } else {
                currentToSendMinAmount = formattedMinQuoteAmount;
                currentToSendMaxOrFixedAmount = formattedMaxQuoteAmount;
                currentToReceiveMinAmount = formattedMinBaseAmount;
                currentToReceiveMaxOrFixedAmount = formattedMaxBaseAmount;

                toSendCode = maxQuoteSideAmount.getCode();
                toReceiveCode = maxBaseSideAmount.getCode();
            }

            model.setSecurityDepositAsBtc(calculateSecurityDeposit(market, minBaseSideAmount, minQuoteSideAmount) + " - " +
                    calculateSecurityDeposit(market, maxBaseSideAmount, maxQuoteSideAmount));
        } else {
            Monetary fixBaseSideAmount = OfferAmountUtil.findBaseSideFixedAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setFixBaseSideAmount(fixBaseSideAmount);
            String formattedBaseAmount = AmountFormatter.formatBaseAmount(fixBaseSideAmount);

            Monetary fixQuoteSideAmount = OfferAmountUtil.findQuoteSideFixedAmount(resolvedQuote, amountSpec, market).orElseThrow();
            model.setFixQuoteSideAmount(fixQuoteSideAmount);
            String formattedQuoteAmount = AmountFormatter.formatQuoteAmount(fixQuoteSideAmount);

            if (displayDirection.isSell()) {
                currentToSendMaxOrFixedAmount = formattedBaseAmount;
                toSendCode = fixBaseSideAmount.getCode();
                currentToReceiveMaxOrFixedAmount = formattedQuoteAmount;
                toReceiveCode = fixQuoteSideAmount.getCode();
            } else {
                currentToSendMaxOrFixedAmount = formattedQuoteAmount;
                toSendCode = fixQuoteSideAmount.getCode();
                currentToReceiveMaxOrFixedAmount = formattedBaseAmount;
                toReceiveCode = fixBaseSideAmount.getCode();
            }

            model.setSecurityDepositAsBtc(calculateSecurityDeposit(market, fixBaseSideAmount, fixQuoteSideAmount));
        }

        model.setHeadline(Res.get("muSig.offer.create.review.headline.maker"));
        model.setDetailsHeadline(Res.get("muSig.offer.create.review.detailsHeadline.maker").toUpperCase());

        model.setPriceDescription(Res.get("muSig.offer.create.review.priceDescription.maker"));
        if (displayDirection.isSell()) {
            toSendAmountDescription = Res.get("muSig.offer.wizard.review.toSend");
        } else {
            toSendAmountDescription = Res.get("muSig.offer.wizard.review.toPay");
        }
        toReceiveAmountDescription = Res.get("muSig.offer.wizard.review.toReceive");

        String directionString = String.format("%s %s",
                Res.get(displayDirection.isSell() ? "offer.sell" : "offer.buy").toUpperCase(),
                market.getBaseCurrencyDisplayName());

        applyHeaderPaymentMethod();

        muSigReviewDataDisplay.setToSendMinAmount(currentToSendMinAmount);
        muSigReviewDataDisplay.setToReceiveMinAmount(currentToReceiveMinAmount);
        muSigReviewDataDisplay.setRangeAmount(model.isRangeAmount());
        muSigReviewDataDisplay.setDirection(directionString);
        muSigReviewDataDisplay.setToSendAmountDescription(toSendAmountDescription.toUpperCase());
        muSigReviewDataDisplay.setToSendMaxOrFixedAmount(currentToSendMaxOrFixedAmount);
        muSigReviewDataDisplay.setToSendCode(toSendCode);
        muSigReviewDataDisplay.setToReceiveAmountDescription(toReceiveAmountDescription.toUpperCase());
        muSigReviewDataDisplay.setToReceiveMaxOrFixedAmount(currentToReceiveMaxOrFixedAmount);
        muSigReviewDataDisplay.setToReceiveCode(toReceiveCode);
        muSigReviewDataDisplay.setPaymentMethodDescription(model.getPaymentMethodDescription().toUpperCase());
        muSigReviewDataDisplay.setPriceDescription(model.getPriceDescription().toUpperCase());
        muSigReviewDataDisplay.setPrice(model.getPrice());
        muSigReviewDataDisplay.setPriceCode(model.getPriceCode());
    }

    public void reset() {
        model.reset();
    }

    MuSigCreateOfferReviewModel getModel() {
        return model;
    }

    @Override
    public void onActivate() {
        model.getShowCreateOfferSuccess().set(false);
    }

    @Override
    public void onDeactivate() {
    }

    void onShowOfferbook() {
        closeAndNavigateToHandler.accept(NavigationTarget.MU_SIG_OFFERBOOK);
    }

    void onKeyPressedWhileShowingOverlay(KeyEvent keyEvent) {
        KeyHandlerUtil.handleEnterKeyEvent(keyEvent, this::onShowOfferbook);
        KeyHandlerUtil.handleEscapeKeyEvent(keyEvent, () -> {
        });
    }

    private void applyHeaderPaymentMethod() {
        List<PaymentMethod<?>> paymentMethods = model.getPaymentMethods();
        String bitcoinPaymentMethodsString = PaymentMethodSpecFormatter.fromPaymentMethods(paymentMethods);
        model.setHeaderPaymentMethod(bitcoinPaymentMethodsString);
        muSigReviewDataDisplay.setPaymentMethod(bitcoinPaymentMethodsString);
    }

    private void applyPriceDetails(DraftSnapshot snapshot) {
        PriceSpec priceSpec = snapshot.priceSpec();
        Optional<PriceQuote> marketPriceQuote = snapshot.marketPriceQuote();
        marketPriceQuote.ifPresent(quote -> model.setMarketPrice(quote.getValue()));
        String marketPriceAsString = marketPriceQuote.map(PriceFormatter::formatWithCode).orElseGet(() -> Res.get("data.na"));
        // The domain keeps the percentage as the authoritative floating value or the fixed
        // price's display deviation; both are what the review should show.
        Optional<Double> percentFromMarketPrice = Optional.of(snapshot.pricePercentage());
        double percent = snapshot.pricePercentage();
        if ((priceSpec instanceof FloatPriceSpec || priceSpec instanceof MarketPriceSpec) && percent == 0) {
            model.setPriceDetails(Res.get("muSig.offer.wizard.review.priceDetails"));
        } else {
            String aboveOrBelow = percent > 0 ? Res.get("offer.price.above") : Res.get("offer.price.below");
            String percentAsString = percentFromMarketPrice.map(Math::abs).map(PercentageFormatter::formatToPercentWithSymbol)
                    .orElseGet(() -> Res.get("data.na"));
            if (priceSpec instanceof FloatPriceSpec) {
                model.setPriceDetails(Res.get("muSig.offer.wizard.review.priceDetails.float",
                        percentAsString, aboveOrBelow, marketPriceAsString));
            } else {
                if (percent == 0) {
                    model.setPriceDetails(Res.get("muSig.offer.wizard.review.priceDetails.fix.atMarket",
                            marketPriceAsString));
                } else {
                    model.setPriceDetails(Res.get("muSig.offer.wizard.review.priceDetails.fix",
                            percentAsString, aboveOrBelow, marketPriceAsString));
                }
            }
        }
    }

    private void verifyPaymentMethods(List<PaymentMethod<?>> paymentMethods) {
        if (paymentMethods == null || paymentMethods.isEmpty()) {
            throw new IllegalArgumentException("No payment methods provided");
        }

        boolean allFiat = paymentMethods.stream().allMatch(FiatPaymentMethod.class::isInstance);
        boolean allCrypto = paymentMethods.stream().allMatch(CryptoPaymentMethod.class::isInstance);
        if (!(allFiat || allCrypto)) {
            throw new IllegalArgumentException("All payment methods must be either fiat or crypto (no mixing).");
        }
    }

    private String calculateSecurityDeposit(Market market, Monetary baseSideMonetary, Monetary quoteSideMonetary) {
        double securityDepositAsPercent = model.getSecurityDepositAsPercent();
        Monetary securityDeposit = OfferAmountUtil.calculateSecurityDepositAsBTC(market,
                baseSideMonetary,
                quoteSideMonetary,
                securityDepositAsPercent);
        return MuSigSecurityDepositDisplay.formatAmount(securityDeposit);
    }
}
