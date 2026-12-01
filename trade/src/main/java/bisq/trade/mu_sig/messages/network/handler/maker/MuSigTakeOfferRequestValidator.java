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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentRail;
import bisq.account.payment_method.fiat.FiatAmountStep;
import bisq.account.protocol_type.TradeProtocolType;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.burningman.mu_sig.MuSigBurningmanSnapshotService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.Role;
import bisq.contract.mu_sig.MuSigContract;
import bisq.contract.TradeId;
import bisq.network.identity.NetworkId;
import bisq.offer.amount.spec.AmountSpecUtil;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferPolicy;
import bisq.offer.mu_sig.MuSigTakerFunding;
import bisq.offer.mu_sig.MuSigTradeAmountLimitsPolicy;
import bisq.offer.mu_sig.MyMuSigOffersService;
import bisq.offer.mu_sig.TriggerPrice;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.settings.SettingsService;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateAgreement;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
import bisq.trade.mu_sig.MuSigRedirectReserve;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Optional;

import static bisq.common.validation.NetworkDataValidation.TWO_HOURS;

/**
 * Validates an incoming take offer request before any trade is created or persisted.
 * Structural and identity rejections carry the same generic wire reason while the log keeps
 * the specific cause, so a crafted request learns nothing from the failure mode; price
 * deviations and dispute-agent mismatches carry their specific reasons, as those are
 * legitimate conditions an honest taker can act on.
 */
@Slf4j
public final class MuSigTakeOfferRequestValidator {
    // Also keeps the USD-limit conversion below the range where PriceQuote's long arithmetic wraps.
    private static final long MAX_BITCOIN_SUPPLY_SATS = 2_100_000_000_000_000L;

    private MuSigTakeOfferRequestValidator() {
    }

    /**
     * The fee schedule, the deposit rule and the receiver rules are frozen per protocol version, so a
     * take request of another version is refused before any trade or musigd call (INV-0007-09).
     */
    public static void validateProtocolVersion(SetupTradeMessage_A message) {
        // The message version is not signed; the contract version is (bisq-musig ADR-0008 D5). Both must be this
        // version.
        String contractVersion = message.getContract().getTradeProtocolVersion();
        if (!MuSigProtocol.VERSION.equals(message.getProtocolVersion()) || !MuSigProtocol.VERSION.equals(contractVersion)) {
            log.warn("Rejecting the MuSig take offer request before trade creation: protocol version {} or contract " +
                            "version {} is not {}",
                    StringUtils.sanitizeForLog(message.getProtocolVersion()),
                    StringUtils.sanitizeForLog(contractVersion),
                    MuSigProtocol.VERSION);
            throw new TradeProtocolException(
                    "The maker has rejected the take offer request because it uses another MuSig protocol version.",
                    TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        }
    }

    /**
     * The maker accepts the taker's snapshot only if it holds the same usable list at that height and
     * the height is one of its two newest usable heights (ADR-0007 D5). A mismatch is an expected race,
     * so it carries its own reason the taker can retry on.
     *
     * @return the maker's copy of the snapshot, which the trade keeps
     */
    public static BurningmanSnapshot validateBurningmanSnapshot(MuSigBurningmanSnapshotService snapshotService,
                                                                MuSigContract contract) {
        int height = contract.getBurningmanSnapshotHeight();
        return snapshotService.findAcceptableSnapshot(height, contract.getBurningmanSnapshotHash())
                .orElseThrow(() -> {
                    log.warn("Rejecting the MuSig take offer request before trade creation: the burningman snapshot "
                            + "at height {} is not one of the maker's accepted snapshots", height);
                    return new TradeProtocolException(
                            "The maker has rejected the take offer request because the burningman data of the traders differ.",
                            TradeProtocolFailure.BURNINGMAN_SNAPSHOT_NOT_ACCEPTED);
                });
    }

    /**
     * The taker's fee rate ranges of message A (fee-rate-agreement.md rules 3 and 4), before any trade exists: both
     * present and well formed, and the fees fit the trade at the bottom of the prepared range. The handler of message
     * A checks the same again before musigd is called.
     *
     * @throws TradeProtocolException with FEE_RATE_NOT_AGREED otherwise
     */
    public static void validateFeeRateRanges(SetupTradeMessage_A message) {
        try {
            Ranges ranges = MuSigFeeRateAgreement.toRanges(message.getDepositTxFeeRateRange(),
                    message.getPreparedTxFeeRateRange());
            MuSigFeeRateAgreement.checkFeesFitSomeRate(MuSigDepositParams.fromContract(message.getContract()), ranges);
        } catch (TradeProtocolException e) {
            log.warn("Rejecting the MuSig take offer request before trade creation: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * take-offer-request-validation.md: the maker's spendable balance must cover what the maker commits to the
     * DepositTx and the least Redirect reserve which the setup can need: the reserve at the lowest prepared tx fee rate
     * of the taker's range, as the agreed rate lies in that range and the reserve grows with the rate, and the receiver
     * bound of the snapshot of the trade. It is a lower bound of what musigd needs (the mining fee of the DepositTx is
     * not counted), so it refuses only a setup which musigd would refuse at GetNonceShares. The refusal is the
     * generic one, as the sync refusal, so that the answer does not tell a taker more about the maker's balance than a
     * setup which does not go on. Without a reported balance it does not refuse.
     *
     * @param myOffer       the maker's own offer, which {@link #validateOffer} returned for the request
     * @param message       a request whose economics and fee rate ranges were validated ({@link #validateEconomics},
     *                      {@link #validateFeeRateRanges})
     * @param spendableSats the spendable balance which the wallet reported last, if any
     */
    public static void validateMakerFunds(MuSigOffer myOffer,
                                          SetupTradeMessage_A message,
                                          BurningmanSnapshot burningmanSnapshot,
                                          Optional<Long> spendableSats) {
        if (spendableSats.isEmpty()) {
            log.debug("The maker does not check its funds for trade {}, as its wallet has not reported a balance",
                    StringUtils.sanitizeForLog(message.getTradeId()));
            return;
        }
        long lowestPreparedTxFeeRate = message.getPreparedTxFeeRateRange().orElseThrow().min();
        long reserve = MuSigRedirectReserve.amount(lowestPreparedTxFeeRate,
                DelayedPayoutTxReceiverService.redirectReceiverBound(burningmanSnapshot.getReceivers()));
        long required = Math.addExact(MuSigTakerFunding.committedSats(myOffer,
                message.getContract().getCheckedBtcSideAmount(), true), reserve);
        if (!MuSigTakerFunding.isAffordable(spendableSats.get(), required)) {
            // No amounts in the log: it can be shared for support and the balance is the user's
            throw reject("The spendable balance of the maker's wallet does not cover its deposit, trade fee and Redirect "
                    + "reserve");
        }
    }

    public static void validateIdentity(ContractService contractService, SetupTradeMessage_A message) {
        MuSigContract contract = message.getContract();
        if (contract == null || contract.getOffer() == null) {
            throw reject("The request carries no contract or no offer");
        }
        NetworkId takerNetworkId = contract.getTaker().getNetworkId();
        if (!message.getSender().equals(takerNetworkId)) {
            throw reject("The authenticated message sender does not match the taker in the contract. senderId="
                    + StringUtils.sanitizeForLog(message.getSender().getId()) + ", contract takerId=" + StringUtils.sanitizeForLog(takerNetworkId.getId()));
        }
        if (!message.getReceiver().equals(contract.getOffer().getMakerNetworkId())) {
            // On a multi-identity node the confidential layer only binds the receiving identity.
            throw reject("The message receiver does not match the offer's maker network id. receiverId="
                    + StringUtils.sanitizeForLog(message.getReceiver().getId()) + ", offer makerId=" + StringUtils.sanitizeForLog(contract.getOffer().getMakerNetworkId().getId()));
        }
        String expectedTradeId = TradeId.create(contract.getOffer().getId(),
                takerNetworkId.getId(),
                contract.getTakeOfferDate());
        if (!message.getTradeId().equals(expectedTradeId)) {
            throw reject("The message trade id does not match the id derived from the contract. messageTradeId="
                    + StringUtils.sanitizeForLog(message.getTradeId()) + ", expected=" + expectedTradeId);
        }
        PublicKey takerPublicKey = takerNetworkId.getPubKey().getPublicKey();
        if (!contractService.arePublicKeysMatching(message.getSenderPublicKey(), takerPublicKey)) {
            throw reject("The message sender public key does not match the taker's public key");
        }
        ContractSignatureData signatureData = message.getContractSignatureData();
        if (signatureData == null || !contractService.arePublicKeysMatching(signatureData, takerPublicKey)) {
            throw reject("The contract signature public key does not match the taker's public key");
        }
        boolean signatureValid;
        try {
            signatureValid = contractService.verifyContractSignature(contract, signatureData);
        } catch (GeneralSecurityException | RuntimeException e) {
            // Any failure mode of a crafted signature must reject, not crash.
            throw reject("The taker's contract signature could not be verified: " + e.getMessage());
        }
        if (!signatureValid) {
            throw reject("The taker's contract signature does not verify");
        }
    }

    public static void validateTakerProfileKnown(UserProfileService userProfileService, SetupTradeMessage_A message) {
        // The handler resolves the profile with orElseThrow after the trade exists.
        if (userProfileService.findUserProfile(message.getSender().getId()).isEmpty()) {
            throw reject("The taker's user profile is not known");
        }
    }

    public static MuSigOffer validateOffer(MyMuSigOffersService myMuSigOffersService, SetupTradeMessage_A message) {
        MuSigOffer embeddedOffer = message.getContract().getOffer();
        // Only the activated set establishes takeability. No fallback to existing trades: that
        // would let a cached copy of a removed offer be replayed.
        Optional<MuSigOffer> myOffer = myMuSigOffersService.claimActivatedOffer(embeddedOffer.getId());
        if (myOffer.isEmpty()) {
            throw reject("The offer is not one of the maker's activated offers. offerId="
                    + StringUtils.sanitizeForLog(embeddedOffer.getId()));
        }
        if (!myOffer.get().equals(embeddedOffer)) {
            throw reject("The embedded offer does not equal the maker's own offer with that id. offerId="
                    + StringUtils.sanitizeForLog(embeddedOffer.getId()));
        }
        if (!myOffer.get().toProto(true).equals(embeddedOffer.toProto(true))) {
            // Offer.equals ignores fields that are still hash-relevant (e.g. the Market currency
            // names); the serialize-for-hash form covers them while ignoring the excluded version fields.
            throw reject("The embedded offer differs from the maker's own offer in a hash-relevant field. offerId="
                    + StringUtils.sanitizeForLog(embeddedOffer.getId()));
        }
        // Offer.equals and the hash form exclude the version; the contract pins it, so compare it with the own offer.
        if (!myOffer.get().getTradeProtocolVersion().equals(message.getContract().getTradeProtocolVersion())) {
            throw reject("The contract's trade protocol version differs from the maker's own offer. offerId="
                    + StringUtils.sanitizeForLog(embeddedOffer.getId()));
        }
        // Contract.verify only checks the date, so pin the taker-authored discriminators.
        MuSigContract contract = message.getContract();
        if (contract.getProtocolType() != TradeProtocolType.MU_SIG) {
            throw reject("The contract's protocol type is not MuSig. protocolType=" + contract.getProtocolType());
        }
        if (contract.getMaker().getRole() != Role.MAKER || contract.getTaker().getRole() != Role.TAKER) {
            throw reject("The contract's party roles are not canonical. makerRole=" + contract.getMaker().getRole()
                    + ", takerRole=" + contract.getTaker().getRole());
        }
        return myOffer.get();
    }

    /**
     * @param now the maker's clock, for the age of the take offer date (mu-sig-pending-setups.md rule 6)
     */
    public static void validateEconomics(MarketPriceService marketPriceService,
                                         SettingsService settingsService,
                                         MuSigTraderMediationService mediationService,
                                         MuSigTraderArbitrationService arbitrationService,
                                         SetupTradeMessage_A message,
                                         Optional<MuSigDaemonInfo> daemonInfo,
                                         long now) {
        validateEconomics(marketPriceService, settingsService, mediationService, arbitrationService, message,
                MuSigReleasePhase.current(), MuSigActivation.devShortcutsAllowed(daemonInfo), now);
    }

    static void validateEconomics(MarketPriceService marketPriceService,
                                  SettingsService settingsService,
                                  MuSigTraderMediationService mediationService,
                                  MuSigTraderArbitrationService arbitrationService,
                                  SetupTradeMessage_A message,
                                  MuSigReleasePhase phase,
                                  boolean devShortcutsAllowed,
                                  long now) {
        MuSigContract contract = message.getContract();
        MuSigOffer offer = contract.getOffer();
        Market market = offer.getMarket();
        Optional<MuSigOfferPolicy.Rejection> policyRejection = MuSigOfferPolicy.findRejection(offer, phase);
        if (policyRejection.isPresent()) {
            throw reject("The offer is not allowed in this release. rejection=" + policyRejection.get());
        }
        // Rule 1 of offer/payment-methods.md. A build without the rule could have published this own offer, and the
        // network keeps it until it expires. The rule text names the side only, no payment data.
        try {
            offer.verifyPaymentMethodsSupportMarket();
        } catch (IllegalArgumentException e) {
            throw reject("A payment method of the offer does not support the currency of its side of the market. "
                    + e.getMessage());
        }
        // The taker-chosen take date drives the trade id and UI time; allow the same clock-skew
        // window as generic network dates, but not an older backdate.
        if (contract.getTakeOfferDate() + TWO_HOURS < offer.getDate()) {
            throw reject("The take offer date predates the offer beyond the clock-skew window. takeOfferDate=" + contract.getTakeOfferDate()
                    + ", offerDate=" + offer.getDate());
        }
        validateSetupNotExpired(contract, now);
        long baseSideAmount = contract.getBaseSideAmount();
        long quoteSideAmount = contract.getQuoteSideAmount();
        if (baseSideAmount <= 0 || quoteSideAmount <= 0) {
            throw reject("Non-positive contract amounts. base=" + baseSideAmount + ", quote=" + quoteSideAmount);
        }
        if (!contract.getPriceSpec().equals(offer.getPriceSpec())) {
            throw reject("The contract price spec does not equal the offer's price spec");
        }
        if (contract.getTaker().getSaltedAccountPayloadHash().map(hash -> hash.length == 0).orElse(true)) {
            // Optional on the wire and only validated when present; its absence would otherwise
            // surface after the maker signs the deposit transaction.
            throw reject("The contract carries no taker account payload commitment");
        }
        if (!offer.getBaseSidePaymentMethodSpecs().contains(contract.getBaseSidePaymentMethodSpec())
                || !offer.getQuoteSidePaymentMethodSpecs().contains(contract.getQuoteSidePaymentMethodSpec())) {
            throw reject("The contract payment method specs are not part of the offer");
        }
        validateAmountStep(contract, market);
        boolean specIsBaseSide = validateAmountSpecMembership(offer, baseSideAmount, quoteSideAmount);
        validatePriceTolerance(marketPriceService, settingsService, offer, specIsBaseSide, baseSideAmount, quoteSideAmount);
        validateUsdLimits(marketPriceService, contract, market, baseSideAmount, quoteSideAmount, phase);
        validateDepositParams(contract);
        validateDisputeAgents(mediationService, arbitrationService, contract, offer, devShortcutsAllowed);
    }

    /**
     * Rule 6 of mu-sig-pending-setups.md: a take offer date which is SETUP_TTL or more before the maker's clock would
     * start a setup which the taker's setup expiry, which counts from that date, ends at once (rule 5), and its report
     * ends the maker's setup. The maker rejects it before any trade exists, with the failure of that end. With the
     * other bounds of the date (two hours before the offer date, here, and two hours after the maker's clock,
     * Contract.verify) the date lies in a window of at most SETUP_TTL plus two hours.
     */
    public static void validateSetupNotExpired(MuSigContract contract, long now) {
        if (MuSigStepFailurePolicy.isSetupExpired(contract.getTakeOfferDate(), now)) {
            log.warn("Rejecting the MuSig take offer request before trade creation: the take offer date is older than "
                    + "the setup time limit. takeOfferDate={}, now={}", contract.getTakeOfferDate(), now);
            throw new TradeProtocolException(
                    "The maker has rejected the take offer request because it is older than the setup time limit.",
                    TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    /**
     * Rule 15 of offer/mu-sig/trigger-price.md. For an offer with a trigger price, only a fresh market price (at most
     * 5 minutes old and positive) which does not meet the trigger price lets the take continue. A missing or older
     * price refuses it, as the evaluator of the trigger price cannot have acted on it. An offer without a trigger price
     * is not affected. The log names the offer id only, as the trigger price is the private strategy of the maker.
     */
    public static void validateTriggerNotMet(MarketPriceService marketPriceService,
                                             MyMuSigOffersService myMuSigOffersService,
                                             MuSigOffer offer) {
        Optional<PriceQuote> triggerPrice = myMuSigOffersService.findTriggerPrice(offer.getId());
        if (triggerPrice.isEmpty()) {
            return;
        }
        String offerId = StringUtils.sanitizeForLog(offer.getId());
        Optional<PriceQuote> marketPriceQuote =
                TriggerPrice.findFreshMarketPriceQuote(marketPriceService.findMarketPrice(offer.getMarket()));
        if (marketPriceQuote.isEmpty()) {
            // Repeats for every take while the price feed is down; it is no fault of the taker or the maker
            throw rejectAtInfo("The offer has a trigger price and no fresh market price. offerId=" + offerId);
        }
        boolean met;
        try {
            met = TriggerPrice.isMet(offer.getDirection(), offer.getMarket(), marketPriceQuote.get(), triggerPrice.get());
        } catch (IllegalArgumentException e) {
            throw reject("The trigger price of the offer cannot be evaluated. offerId=" + offerId);
        }
        if (met) {
            throw reject("The trigger price of the offer is met. offerId=" + offerId);
        }
    }

    // Rule 3 of offer/mu-sig/payment-method-amount-step.md. The log names the offer and the amount only.
    private static void validateAmountStep(MuSigContract contract, Market market) {
        PaymentRail quoteSideRail = contract.getQuoteSidePaymentMethodSpec().getPaymentMethod().getPaymentRail();
        Optional<Fiat> step = FiatAmountStep.find(quoteSideRail);
        if (step.isEmpty()) {
            return;
        }
        long quoteSideAmount = contract.getQuoteSideAmount();
        // Rule 1 of payment-methods.md has refused a rail of another currency; a step of another currency would be
        // a different unit
        if (!step.get().getCode().equals(market.getQuoteCurrencyCode())
                || !FiatAmountStep.isMultiple(quoteSideAmount, step.get().getValue())) {
            throw reject("The quote side amount is not a multiple of the amount step of its payment method. offerId="
                    + StringUtils.sanitizeForLog(contract.getOffer().getId()) + ", quoteSideAmount=" + quoteSideAmount);
        }
    }

    // Returns whether the spec pins the base side, so the tolerance check knows which side is derived.
    private static boolean validateAmountSpecMembership(MuSigOffer offer, long baseSideAmount, long quoteSideAmount) {
        Optional<Monetary> baseMin = AmountSpecUtil.findBaseSideMinOrFixedAmountFromSpec(
                offer.getAmountSpec(), offer.getMarket().getBaseCurrencyCode());
        Optional<Monetary> baseMax = AmountSpecUtil.findBaseSideMaxOrFixedAmountFromSpec(
                offer.getAmountSpec(), offer.getMarket().getBaseCurrencyCode());
        if (baseMin.isPresent() && baseMax.isPresent()) {
            long min = baseMin.get().getValue();
            long max = baseMax.get().getValue();
            if ((baseSideAmount < min || baseSideAmount > max)
                    && !isWithinWholeFiatRoundingOfBaseBoundary(offer.getMarket(), baseSideAmount,
                    quoteSideAmount, min, max)) {
                throw reject("The contract base amount lies outside the offer's amount spec. base="
                        + baseSideAmount + ", spec min=" + min + ", max=" + max);
            }
            return true;
        }
        Optional<Monetary> quoteMin = AmountSpecUtil.findQuoteSideMinOrFixedAmountFromSpec(
                offer.getAmountSpec(), offer.getMarket().getQuoteCurrencyCode());
        Optional<Monetary> quoteMax = AmountSpecUtil.findQuoteSideMaxOrFixedAmountFromSpec(
                offer.getAmountSpec(), offer.getMarket().getQuoteCurrencyCode());
        if (quoteMin.isPresent() && quoteMax.isPresent()) {
            if (quoteSideAmount < quoteMin.get().getValue() || quoteSideAmount > quoteMax.get().getValue()) {
                throw reject("The contract quote amount lies outside the offer's amount spec. quote="
                        + quoteSideAmount + ", spec min=" + quoteMin.get().getValue() + ", max=" + quoteMax.get().getValue());
            }
            return false;
        }
        throw reject("The offer's amount spec pins neither side");
    }

    private static boolean isWithinWholeFiatRoundingOfBaseBoundary(Market market,
                                                                    long baseSideAmount,
                                                                    long quoteSideAmount,
                                                                    long min,
                                                                    long max) {
        if (!market.isBtcFiatMarket()) {
            return false;
        }
        long wholeFiatUnit = Fiat.fromFaceValue(1, market.getQuoteCurrencyCode()).getValue();
        if (quoteSideAmount % wholeFiatUnit != 0) {
            return false;
        }
        long maxQuoteRoundingDelta = wholeFiatUnit / 2 + 1;
        if (quoteSideAmount <= maxQuoteRoundingDelta) {
            return false;
        }
        long boundary = baseSideAmount < min ? min : max;
        BigDecimal distance = BigDecimal.valueOf(baseSideAmount)
                .subtract(BigDecimal.valueOf(boundary))
                .abs();
        BigDecimal maxRoundingDistance = BigDecimal.valueOf(boundary)
                .multiply(BigDecimal.valueOf(maxQuoteRoundingDelta))
                .divide(BigDecimal.valueOf(quoteSideAmount - maxQuoteRoundingDelta), 0, RoundingMode.CEILING)
                .add(BigDecimal.ONE);
        return distance.compareTo(maxRoundingDistance) <= 0;
    }

    // The side not pinned by the amount spec must be consistent with the offer's price spec
    // resolved at the maker's current market price, within the maker's configured tolerance.
    // The bound is symmetric, so the offer direction does not matter here. (Offer.direction is the
    // Bitcoin-side direction on every market; see Direction.displayDirectionToOfferDirection.)
    private static void validatePriceTolerance(MarketPriceService marketPriceService,
                                               SettingsService settingsService,
                                               MuSigOffer offer,
                                               boolean specIsBaseSide,
                                               long baseSideAmount,
                                               long quoteSideAmount) {
        Market market = offer.getMarket();
        PriceSpec priceSpec = offer.getPriceSpec();
        PriceQuote quote;
        if (priceSpec instanceof FixPriceSpec) {
            quote = ((FixPriceSpec) priceSpec).getPriceQuote();
        } else {
            // Read ONE MarketPrice snapshot for both the freshness decision and the quote (the map
            // is replaced concurrently) and reject a stale quote (freshness is delegated to callers).
            Optional<MarketPrice> marketPrice = marketPriceService.findMarketPrice(market);
            if (marketPrice.isEmpty() || !marketPrice.get().isValidDate()) {
                throw reject("No fresh market price is available to validate the contract amounts. market=" + market);
            }
            PriceQuote marketQuote = marketPrice.get().getPriceQuote();
            if (priceSpec instanceof FloatPriceSpec) {
                quote = PriceUtil.fromMarketPriceMarkup(marketQuote, ((FloatPriceSpec) priceSpec).getPercentage());
            } else if (priceSpec instanceof MarketPriceSpec) {
                quote = marketQuote;
            } else {
                throw reject("Unsupported price spec for validation. priceSpec=" + priceSpec);
            }
        }
        if (quote.getValue() <= 0) {
            // A non-positive price would zero the cross-multiplication and fail the tolerance check open.
            throw reject("The resolved price is not positive; cannot validate the contract amounts. value="
                    + quote.getValue());
        }
        double tolerance = settingsService.getMaxTradePriceDeviation().get();
        // Bound the free side in BOTH directions: an unbounded favorable side would let the fiat
        // obligation exceed the rail cap. Compare by cross-multiplication (positive denominators)
        // rather than PriceQuote's monetary conversions, whose longValue wraps on overflow.
        BigDecimal numerator;
        BigDecimal denominator;
        long actual;
        if (specIsBaseSide) {
            // Mirror toQuoteSideMonetary: base.value * price.value / 10^base.precision.
            Monetary base = Monetary.from(baseSideAmount, market.getBaseCurrencyCode());
            numerator = BigDecimal.valueOf(base.getValue())
                    .multiply(BigDecimal.valueOf(quote.getValue()));
            denominator = BigDecimal.TEN.pow(base.getPrecision());
            actual = quoteSideAmount;
        } else {
            // Mirror toBaseSideMonetary: quote.value * 10^(price base precision) / price.value.
            numerator = BigDecimal.valueOf(quoteSideAmount)
                    .multiply(BigDecimal.TEN.pow(quote.getBaseSideMonetary().getPrecision()));
            denominator = BigDecimal.valueOf(quote.getValue());
            actual = baseSideAmount;
        }
        // lower*expected <= actual <= upper*expected  <=>  (cross-multiplying by the positive
        // denominator)  numerator*(1-tol) <= actual*denominator <= numerator*(1+tol).
        BigDecimal actualTimesDenominator = BigDecimal.valueOf(actual).multiply(denominator);
        BigDecimal lowerBound = numerator.multiply(BigDecimal.ONE.subtract(BigDecimal.valueOf(tolerance)));
        BigDecimal upperBound = numerator.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(tolerance)));
        if (actualTimesDenominator.compareTo(lowerBound) < 0 || actualTimesDenominator.compareTo(upperBound) > 0) {
            throw rejectPriceDeviation("The contract amounts deviate from the offer price beyond the tolerance. actual="
                    + actual + ", expected≈" + expectedForLog(numerator, denominator));
        }
    }

    // The decision uses exact cross-multiplication; this rounded quotient is only for the log line.
    private static String expectedForLog(BigDecimal numerator, BigDecimal denominator) {
        return numerator.divide(denominator, MathContext.DECIMAL64).toPlainString();
    }

    private static void validateUsdLimits(MarketPriceService marketPriceService,
                                          MuSigContract contract,
                                          Market market,
                                          long baseSideAmount,
                                          long quoteSideAmount,
                                          MuSigReleasePhase phase) {
        long btcSideValue = market.isBaseCurrencyBitcoin() ? baseSideAmount : quoteSideAmount;
        if (btcSideValue > MAX_BITCOIN_SUPPLY_SATS) {
            throw reject("The Bitcoin-side amount exceeds the total supply. sats=" + btcSideValue);
        }
        Coin btcAmount = Coin.asBtcFromValue(btcSideValue);
        Optional<MarketPrice> btcUsdMarketPrice = marketPriceService.findMarketPrice(MarketRepository.getUSDBitcoinMarket());
        if (btcUsdMarketPrice.isEmpty() || !btcUsdMarketPrice.get().isValidDate()) {
            // A stale BTC/USD price (kept from a failed refresh) would misvalue the trade against
            // the absolute and rail limits, so require a fresh one before enforcing them.
            throw reject("No fresh BTC/USD price is available to validate the absolute trade limits");
        }
        PriceQuote btcUsdQuote = btcUsdMarketPrice.get().getPriceQuote();
        if (btcUsdQuote.getValue() <= 0) {
            // MarketPrice validates only the timestamp. A non-positive rate would value the
            // Bitcoin side at zero and leave the fiat obligation alone to decide the limits.
            throw reject("No positive BTC/USD price is available to validate the absolute trade limits");
        }
        // Exact BigDecimal; the result is a USD Fiat atomic value comparable to the policy limits.
        BigDecimal btcValueUsd = BigDecimal.valueOf(btcAmount.getValue())
                .multiply(BigDecimal.valueOf(btcUsdQuote.getValue()))
                .movePointLeft(btcAmount.getPrecision());
        // The limits bound the fiat obligation. For a USD quote that is the quote amount itself;
        // the Bitcoin-side value only stands in for it otherwise (non-USD fiat needs a fiat/USD
        // conversion - a disclosed follow-up). Judging the minimum on the Bitcoin side rejects a
        // take at exactly the minimum, whose satoshi rounding lands a fraction below it; that
        // remains the case for non-USD fiat until the conversion exists.
        BigDecimal obligationUsd = market.isBaseCurrencyBitcoin() && "USD".equals(market.getQuoteCurrencyCode())
                ? BigDecimal.valueOf(quoteSideAmount)
                : btcValueUsd;
        if (obligationUsd.compareTo(BigDecimal.valueOf(MuSigTradeAmountLimitsPolicy.MIN_USD_TRADE_AMOUNT.getValue())) < 0) {
            throw reject("The trade amount lies below the absolute minimum. usd=" + obligationUsd.toPlainString());
        }
        // The tolerance lets the Bitcoin value sit above the obligation, so cap on the larger of the two.
        BigDecimal cappedUsd = obligationUsd.max(btcValueUsd);
        PaymentMethodSpec<?> nonBtcSideSpec = market.isBaseCurrencyBitcoin()
                ? contract.getQuoteSidePaymentMethodSpec()
                : contract.getBaseSidePaymentMethodSpec();
        Fiat railLimit = MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(
                nonBtcSideSpec.getPaymentMethod().getPaymentRail(), phase);
        if (cappedUsd.compareTo(BigDecimal.valueOf(railLimit.getValue())) > 0) {
            throw reject("The trade amount exceeds the payment rail's limit. usd=" + cappedUsd.toPlainString()
                    + ", limit=" + railLimit.getValue());
        }
    }

    // The setup guard and the SwapTx coverage rule (ADR-0007 D2, ADR-0008 D2), before any trade
    // or key exists.
    private static void validateDepositParams(MuSigContract contract) {
        try {
            MuSigDepositParams.fromContract(contract).checkSwapTxCoverage(MuSigFeeRateProvider.getPreparedTxFeeRate());
        } catch (IllegalArgumentException e) {
            throw reject("The contract amounts cannot start a trade: " + e.getMessage());
        }
    }

    // The dispute agents are contract terms the taker must not choose: the maker re-runs the
    // same deterministic selections and requires agreement.
    private static void validateDisputeAgents(MuSigTraderMediationService mediationService,
                                              MuSigTraderArbitrationService arbitrationService,
                                              MuSigContract contract,
                                              MuSigOffer offer,
                                              boolean devShortcutsAllowed) {
        if (!devShortcutsAllowed && (contract.getMediator().isEmpty() || contract.getArbitrator().isEmpty())) {
            // The taker's own creation path rejects missing dispute agents without the dev shortcuts;
            // the maker enforces the same invariant, else a crafted contract could create a
            // trade whose mediation and arbitration requests have no recipient.
            throw reject("The contract names no mediator or no arbitrator");
        }
        String makersUserProfileId = offer.getMakersUserProfileId();
        String takersUserProfileId = contract.getTaker().getNetworkId().getId();
        Optional<UserProfile> myMediator = mediationService.selectMediator(makersUserProfileId,
                takersUserProfileId,
                offer.getId());
        if (!sameDisputeAgent(myMediator, contract.getMediator())) {
            log.warn("Rejecting the MuSig take offer request before trade creation: mediators do not match. mine={}, contract={}",
                    myMediator.map(p -> StringUtils.sanitizeForLog(p.getNickName())), contract.getMediator().map(p -> StringUtils.sanitizeForLog(p.getNickName())));
            throw new TradeProtocolException("The maker has rejected the take offer request because the mediators do not match.",
                    TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
        }
        Optional<UserProfile> myArbitrator = arbitrationService.selectArbitrator(makersUserProfileId,
                takersUserProfileId,
                offer.getId(),
                myMediator.map(UserProfile::getId));
        if (!sameDisputeAgent(myArbitrator, contract.getArbitrator())) {
            log.warn("Rejecting the MuSig take offer request before trade creation: arbitrators do not match. mine={}, contract={}",
                    myArbitrator.map(p -> StringUtils.sanitizeForLog(p.getNickName())), contract.getArbitrator().map(p -> StringUtils.sanitizeForLog(p.getNickName())));
            throw new TradeProtocolException("The maker has rejected the take offer request because the arbitrators do not match.",
                    TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
        }
    }

    // The maker co-signs the taker's copy of the dispute-agent profile, so compare the whole
    // profile: equals plus the three version fields it omits (the version field even selects which
    // fields serializeForHash clears), else a taker could forge that metadata into the contract.
    private static boolean sameDisputeAgent(Optional<UserProfile> mine, Optional<UserProfile> theirs) {
        return mine.equals(theirs)
                && mine.map(UserProfile::getVersion).equals(theirs.map(UserProfile::getVersion))
                && mine.map(UserProfile::getApplicationVersion).equals(theirs.map(UserProfile::getApplicationVersion))
                && mine.map(UserProfile::getAvatarVersion).equals(theirs.map(UserProfile::getAvatarVersion));
    }

    private static TradeProtocolException rejectPriceDeviation(String logMessage) {
        log.warn("Rejecting the MuSig take offer request before trade creation: {}", logMessage);
        return new TradeProtocolException(
                "The maker has rejected the take offer request because the amounts deviate too much from the current market price.",
                TradeProtocolFailure.PRICE_DEVIATION);
    }


    private static TradeProtocolException reject(String logMessage) {
        log.warn("Rejecting the MuSig take offer request before trade creation: {}", logMessage);
        return offerNotAvailable();
    }

    private static TradeProtocolException rejectAtInfo(String logMessage) {
        log.info("Rejecting the MuSig take offer request before trade creation: {}", logMessage);
        return offerNotAvailable();
    }

    private static TradeProtocolException offerNotAvailable() {
        return new TradeProtocolException(
                "The maker has rejected the take offer request because the offer is not available anymore.",
                TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }
}
