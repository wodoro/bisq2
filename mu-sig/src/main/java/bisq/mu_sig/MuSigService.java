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

package bisq.mu_sig;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertDataUtils;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.common.application.LifecycleService;
import bisq.common.market.Market;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.threading.ExecutorFactory;
import bisq.common.util.CompletableFutureUtils;
import bisq.common.util.ExceptionUtil;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.notifications.NotificationService;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.mu_sig.TriggerPrice;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.PriceSpec;
import bisq.persistence.PersistenceService;
import bisq.presentation.formatters.PriceFormatter;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.support.arbitration.mu_sig.NoMuSigArbitratorAvailableException;
import bisq.support.dispute.mu_sig.MuSigDisputeAgentRequirement;
import bisq.support.mediation.mu_sig.NoMuSigMediatorAvailableException;
import bisq.trade.TradeRestrictedException;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.NoUsableBurningmanSnapshotException;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.grpc.MuSigDaemonInfoProvider;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileIgnoredException;
import bisq.user.profile.UserProfileService;
import com.google.common.annotations.VisibleForTesting;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import static bisq.common.util.CompletableFutureUtils.logOnFailure;
import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public class MuSigService extends LifecycleService {
    private final PersistenceService persistenceService;
    private final SecurityService securityService;
    private final NetworkService networkService;
    private final IdentityService identityService;
    private final BondedRolesService bondedRolesService;
    private final AccountService accountService;
    private final OfferService offerService;
    private final ContractService contractService;
    private final UserService userService;
    private final ChatService chatService;
    private final LeavePrivateChatManager leavePrivateChatManager;
    private final SettingsService settingsService;
    private final SupportService supportService;
    private final NotificationService notificationService;
    private final TradeService tradeService;
    private final UserIdentityService userIdentityService;
    private final AlertService alertService;
    private final MuSigOfferService muSigOfferService;
    private final BannedUserService bannedUserService;
    // Written under its own monitor, so that two calls for one trade send one report
    private final Set<String> bannedAccountDataReportedTradeIds = ConcurrentHashMap.newKeySet();

    // MuSig runs on this node: it is available, or it winds down while open trades finish. The UI shows MuSig while
    // this is true, so that open trades can be completed.
    @Getter
    private final Observable<Boolean> muSigActivated = new Observable<>(false);
    @Getter
    private final Observable<MuSigOffer> selectedMuSigOffer = new Observable<>();
    private final MuSigTradeService muSigTradeService;
    private final MuSigTraderMediationService muSigTraderMediationService;
    private final MuSigTraderArbitrationService muSigTraderArbitrationService;
    private final MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private final UserProfileService userProfileService;
    private Pin muSigActivatedPin, tradeByIdPin, daemonInfoPin, triggerPriceMetPin;
    private final ExecutorService activationGateExecutor = ExecutorFactory.newSingleThreadExecutor("MuSigActivationGate");
    private final MuSigActivationGate activationGate;
    private volatile boolean activatedInDevMode;
    // The last availability that was logged; read and written only by the gate, under its lock.
    private boolean availabilityLogged;
    private Optional<MuSigActivation.Blocker> loggedBlocker = Optional.empty();

    public MuSigService(PersistenceService persistenceService,
                        SecurityService securityService,
                        NetworkService networkService,
                        IdentityService identityService,
                        BondedRolesService bondedRolesService,
                        AccountService accountService,
                        OfferService offerService,
                        ContractService contractService,
                        UserService userService,
                        ChatService chatService,
                        SettingsService settingsService,
                        SupportService supportService,
                        NotificationService notificationService,
                        TradeService tradeService) {
        this.persistenceService = persistenceService;
        this.securityService = securityService;
        this.networkService = networkService;
        this.identityService = identityService;
        this.bondedRolesService = bondedRolesService;
        this.accountService = accountService;
        this.offerService = offerService;
        muSigOfferService = offerService.getMuSigOfferService();
        this.contractService = contractService;
        this.userService = userService;
        this.chatService = chatService;
        leavePrivateChatManager = chatService.getLeavePrivateChatManager();
        this.settingsService = settingsService;
        this.supportService = supportService;
        this.notificationService = notificationService;
        this.tradeService = tradeService;
        userProfileService = userService.getUserProfileService();
        userIdentityService = userService.getUserIdentityService();
        alertService = bondedRolesService.getAlertService();
        bannedUserService = userService.getBannedUserService();
        muSigTradeService = tradeService.getMuSigTradeService();
        muSigTraderMediationService = muSigTradeService.getMuSigTraderMediationService();
        muSigTraderArbitrationService = muSigTradeService.getMuSigTraderArbitrationService();
        muSigOpenTradeChannelService = chatService.getMuSigOpenTradeChannelService();
        activationGate = new MuSigActivationGate(new ActivationGatePort(), activationGateExecutor);
    }


    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    public CompletableFuture<Boolean> initialize() {
        log.info("initialize");
        // First, as the observer of the activation setting below can start the offer service on the gate executor at
        // once; a deactivation at its first evaluation of the trigger prices is notified too
        triggerPriceMetPin = muSigOfferService.getTriggerPriceService()
                .addTriggerPriceMetListener(this::notifyTriggerPriceMet);
        muSigActivatedPin = settingsService.getMuSigActivated().addObserver(activated -> {
            activatedInDevMode = Boolean.TRUE.equals(activated);
            activationGate.requestEvaluation();
        });
        // While MuSig winds down, closing the last open trade stops it.
        tradeByIdPin = muSigTradeService.getTradeById().addObserver(activationGate.evaluationOnTradeRemoval());
        // The daemon's network, protocol versions and readiness are activation criteria (bisq-musig ADR-0009 D5). They
        // are asked for independent of the MuSig trade service, which starts only after the gate allows MuSig, and only
        // where MuSig can become available, so that a release without an activation date does no daemon work.
        MuSigDaemonInfoProvider daemonInfoProvider = muSigTradeService.getMuSigDaemonInfoProvider();
        daemonInfoPin = daemonInfoProvider.addChangeListener(activationGate::requestEvaluation);
        if (MuSigActivation.daemonInfoNeeded()) {
            daemonInfoProvider.start();
        }
        return CompletableFuture.completedFuture(true);
    }


    public CompletableFuture<Boolean> shutdown() {
        log.info("shutdown");
        if (triggerPriceMetPin != null) {
            triggerPriceMetPin.unbind();
            triggerPriceMetPin = null;
        }
        muSigTradeService.getMuSigDaemonInfoProvider().stop();
        if (daemonInfoPin != null) {
            daemonInfoPin.unbind();
            daemonInfoPin = null;
        }
        if (tradeByIdPin != null) {
            tradeByIdPin.unbind();
            tradeByIdPin = null;
        }
        if (muSigActivatedPin != null) {
            activationGate.shutdown();
            muSigActivatedPin.unbind();
            muSigActivatedPin = null;
        }
        ExecutorFactory.shutdownAndAwaitTermination(activationGateExecutor);
        return CompletableFuture.completedFuture(true);
    }


    /* --------------------------------------------------------------------- */
    // LifecycleService
    /* --------------------------------------------------------------------- */

    @Override
    protected CompletableFuture<Boolean> doActivate() {
        return CompletableFutureUtils.allOf(logOnFailure(offerService.initializeMuSigOfferService()),
                        logOnFailure(tradeService.initializeMuSigTradeService()
                                .thenApply(initialized -> {
                                    if (initialized) {
                                        leaveChannelsOfClosedTrades();
                                    }
                                    return initialized;
                                }))
                )
                .thenApply(list -> list.stream().allMatch(result -> result));
    }

    @Override
    public CompletableFuture<Boolean> doDeactivate() {
        return CompletableFutureUtils.allOf(logOnFailure(offerService.shutdownMuSigOfferService()),
                        logOnFailure(tradeService.shutdownMuSigTradeService())
                )
                .thenApply(list -> list.stream().allMatch(result -> result));
    }


    /* --------------------------------------------------------------------- */
    // Offer API
    /* --------------------------------------------------------------------- */

    public MuSigOffer createAndGetMuSigOffer(String id,
                                             Direction direction,
                                             Market market,
                                             AmountSpec amountSpec,
                                             PriceSpec priceSpec,
                                             List<PaymentMethod<?>> paymentMethods,
                                             List<? extends OfferOption> offerOptions) {
        checkArgument(isActivated());
        NetworkId makerNetworkId = userIdentityService.getSelectedUserIdentity().getUserProfile().getNetworkId();
        return new MuSigOffer(id,
                makerNetworkId,
                direction,
                market,
                amountSpec,
                priceSpec,
                paymentMethods,
                offerOptions,
                MuSigProtocol.VERSION);
    }

    /**
     * Runs the create-side checks before the offer is added to My offers, so that a refused offer leaves My offers
     * unchanged and nothing is published.
     *
     * @throws TradeRestrictedException            while a halt of trading or a minimum version which this version
     *                                             does not reach restricts the node (trade-restrictions.md rule 1d)
     * @throws MuSigOfferPolicyException          if the release phase does not allow the offer
     * @throws IllegalArgumentException            if a payment method does not support the currency of its side of
     *                                             the market (rule 1 of offer/payment-methods.md)
     * @throws NoUsableBurningmanSnapshotException if no taker could take it for lack of burningman data
     * @throws bisq.offer.mu_sig.MuSigOfferAccountNotShareableException if an account of the offer cannot go to the
     *                                             trade peer (AccountUtils.canShareWithPeer)
     */
    public CompletableFuture<BroadcastResult> publishOffer(MuSigOffer muSigOffer) throws UserProfileBannedException, RateLimitExceededException {
        verifyOfferCanBePublished(muSigOffer);
        return muSigOfferService.publishAndAddOffer(muSigOffer, muSigTradeService::isNewTradesAllowed);
    }

    /**
     * As {@link #publishOffer(MuSigOffer)}, with a trigger price which is stored in My offers together with the offer.
     * It is not published.
     *
     * @throws bisq.offer.mu_sig.MuSigTriggerPriceException if the trigger price cannot be set, for example because a
     *                                             fresh market price meets it already (rule 11 of
     *                                             offer/mu-sig/trigger-price.md)
     */
    public CompletableFuture<BroadcastResult> publishOffer(MuSigOffer muSigOffer, PriceQuote triggerPrice)
            throws UserProfileBannedException, RateLimitExceededException {
        verifyOfferCanBePublished(muSigOffer);
        return muSigOfferService.publishAndAddOffer(muSigOffer, triggerPrice, muSigTradeService::isNewTradesAllowed);
    }

    // The create review calls the publish on the JavaFX thread. These checks read only local data; the publish with a
    // trigger price also waits for a running evaluation of the trigger prices, which does no blocking IO.
    private void verifyOfferCanBePublished(MuSigOffer muSigOffer)
            throws UserProfileBannedException, RateLimitExceededException {
        checkArgument(isActivated());
        validateUserProfile(muSigOffer.getMakersUserProfileId());
        muSigTradeService.verifyOfferCanBePublished(muSigOffer);
    }

    public CompletableFuture<BroadcastResult> removeOffer(MuSigOffer muSigOffer) throws UserProfileBannedException, RateLimitExceededException {
        checkArgument(isActivated());
        validateUserProfile(muSigOffer.getMakersUserProfileId());
        return muSigOfferService.removeOffer(muSigOffer);
    }

    /**
     * Activates a deactivated own offer with the gates of {@link #publishOffer(MuSigOffer)}, all before the store flag
     * flips, so that a refused activation changes nothing and publishes nothing. An offer none of whose payment
     * methods resolves to an account is refused too: the maker would refuse every take of it (makerCreatesProtocol).
     * An offer with an account for one of several methods is allowed, as the maker refuses only the takes of the
     * other methods. The activation itself and its rollback on a failed publish are those of
     * MuSigOfferService.activateOffer, which also checks newTradesAllowed again after the publish.
     * <p>
     * The argument names the offer by its id only: the gates and the publish use the offer in My offers, so that the
     * network gets the offer which the maker checks the takes against (validateOffer).
     * <p>
     * The refusals below are thrown at once. A failure of the offer message or of the publish, and a removal of the
     * offer before the flag flips, complete the returned future exceptionally instead.
     *
     * @throws IllegalArgumentException            if MuSig is not activated or the offer is not in My offers
     * @throws UserProfileBannedException          if the maker's profile is banned
     * @throws RateLimitExceededException          if the maker's profile exceeds the rate limit
     * @throws bisq.trade.mu_sig.MuSigNewTradesNotAllowedException if MuSig winds down or is not available
     * @throws TradeRestrictedException            while a halt of trading or a minimum version which this version
     *                                             does not reach restricts the node (trade-restrictions.md rule 1d)
     * @throws MuSigOfferPolicyException           if the release phase does not allow the offer
     * @throws NoUsableBurningmanSnapshotException if no usable burningman snapshot exists
     * @throws MuSigOfferAccountMissingException   if no payment method of the offer resolves to an account
     * @throws MuSigOfferAccountNotShareableException if an account of the offer cannot go to the trade peer
     *                                             (AccountUtils.canShareWithPeer); reported before a met trigger price
     * @throws bisq.offer.mu_sig.MuSigTriggerPriceMetException if a fresh market price meets the trigger price of the
     *                                             offer (rule 17 of offer/mu-sig/trigger-price.md)
     */
    public CompletableFuture<BroadcastResult> activateOffer(MuSigOffer muSigOffer)
            throws UserProfileBannedException, RateLimitExceededException {
        checkArgument(isActivated());
        MuSigOffer myOffer = findMyOfferOrThrow(muSigOffer);
        validateUserProfile(myOffer.getMakersUserProfileId());
        muSigTradeService.verifyOfferCanBePublished(myOffer);
        if (!hasAccountForAnOfferedPaymentMethod(myOffer)) {
            throw new MuSigOfferAccountMissingException(myOffer.getId());
        }
        // Checked here before the trigger price, which the offer service checks first (rule 17): the account reason
        // does not go away, so the maker is not told to wait for the price. The offer service checks it again.
        if (!muSigOfferService.canShareAccountsWithPeer(myOffer)) {
            throw new MuSigOfferAccountNotShareableException(myOffer.getId());
        }
        return muSigOfferService.activateOffer(myOffer, muSigTradeService::isNewTradesAllowed);
    }

    /**
     * Deactivates an own offer. It reduces exposure, so it needs only an activated MuSig: it works while new trades are
     * closed and when the rate limit is exceeded. A failed removal from the network is logged by MuSigOfferService and
     * does not fail the returned future: the offer is deactivated, the maker refuses its takes, and the entry expires
     * with its TTL, as a deactivated offer is not republished. This holds also for a removal which throws before it
     * returns a future. As for the activation, the argument names the offer by its id only.
     *
     * @throws IllegalArgumentException if MuSig is not activated or the offer is not in My offers
     */
    public CompletableFuture<Void> deactivateOffer(MuSigOffer muSigOffer) {
        checkArgument(isActivated());
        MuSigOffer myOffer = findMyOfferOrThrow(muSigOffer);
        try {
            return muSigOfferService.deactivateOffer(myOffer).handle((result, throwable) -> null);
        } catch (RuntimeException e) {
            // MuSigOfferService.deactivateOffer turns a throw of the removal into a failed future, which it logs. So a
            // throw here comes from the flip, and only a throw before the flag flipped is the caller's error
            if (!muSigOfferService.getMyMuSigOffersService().isDeactivated(myOffer)) {
                throw e;
            }
            log.warn("Deactivating my MuSig offer threw after its flag flipped, so its removal from the network was not "
                    + "sent. The maker refuses its takes. offerId={}, error={}",
                    myOffer.getId(), ExceptionUtil.getRootCauseMessage(e));
            return CompletableFuture.completedFuture(null);
        }
    }

    public void republishMyOffers() {
        checkArgument(isActivated());
        if (muSigTradeService.isNewTradesAllowed()) {
            muSigOfferService.republishMyOffers();
        }
    }

    /**
     * The own offers, the activated and the deactivated ones. The offerbook holds only the published ones. Observers
     * run under the lock of the own offers, so an observer hands off to its own thread and never blocks.
     */
    public ReadOnlyObservableSet<MuSigOffer> getObservableMyOffers() {
        return muSigOfferService.getMyMuSigOffersService().getObservableOffers();
    }

    /**
     * The ids of the deactivated own offers; an id without an own offer is no row. Observers run under the lock of
     * the own offers, so an observer hands off to its own thread and never blocks.
     */
    public ReadOnlyObservableSet<String> getObservableDeactivatedOfferIds() {
        return muSigOfferService.getMyMuSigOffersService().getObservableDeactivatedOfferIds();
    }

    public boolean isDeactivated(MuSigOffer muSigOffer) {
        return muSigOfferService.getMyMuSigOffersService().isDeactivated(muSigOffer);
    }

    public Optional<PriceQuote> findTriggerPrice(String offerId) {
        return muSigOfferService.getTriggerPriceService().findTriggerPrice(offerId);
    }

    /**
     * Whether a fresh market price meets the trigger price of the offer (rule 17 of offer/mu-sig/trigger-price.md):
     * an activation is refused while this is true.
     */
    public boolean isTriggerPriceMet(MuSigOffer muSigOffer) {
        return muSigOfferService.getTriggerPriceService().isTriggerPriceMet(muSigOffer);
    }

    /**
     * Whether the market has a price which decides a trigger price (rule 21 of offer/mu-sig/trigger-price.md). Without
     * one, takes of an offer with a trigger price are refused (rule 15).
     */
    public boolean hasFreshMarketPrice(Market market) {
        return TriggerPrice.findFreshMarketPriceQuote(bondedRolesService.getMarketPriceService().findMarketPrice(market))
                .isPresent();
    }

    public boolean canShareAccountsWithPeer(MuSigOffer muSigOffer) {
        return muSigOfferService.canShareAccountsWithPeer(muSigOffer);
    }

    public boolean isNewTradesAllowed() {
        return muSigTradeService.isNewTradesAllowed();
    }

    /**
     * The refusal which a halt of trading or a minimum version which this version does not reach gives a trade action
     * and an offer publication now (trade-restrictions.md rules 1b and 1d), if any.
     */
    public Optional<TradeRestrictedException> findTradeRestriction() {
        return muSigTradeService.findTradeRestriction();
    }


    /* --------------------------------------------------------------------- */
    // Trade API
    /* --------------------------------------------------------------------- */

    public boolean wasOfferAlreadyTaken(MuSigOffer muSigOffer, NetworkId takerNetworkId) {
        return muSigTradeService.wasOfferAlreadyTaken(muSigOffer, takerNetworkId);
    }

    // The market price is passed in by the caller: it must be the same snapshot the take-offer
    // amounts were validated against, so the contract stores a price consistent with its own
    // amounts. Fetching a fresh price here could store a divergent one (see the take-offer
    // specification, "Handoff to the trade protocol").
    public MuSigProtocol takerCreatesProtocol(UserIdentity takerIdentity,
                                              MuSigOffer muSigOffer,
                                              Monetary takersBaseSideAmount,
                                              Monetary takersQuoteSideAmount,
                                              PaymentMethodSpec<?> takersPaymentMethodSpec,
                                              Account<?, ?> takersAccount,
                                              long marketPrice)
            throws UserProfileBannedException, NoMuSigMediatorAvailableException,
            NoMuSigArbitratorAvailableException, RateLimitExceededException, UserProfileIgnoredException {

        checkArgument(isActivated());
        String makersUserProfileId = muSigOffer.getMakersUserProfileId();
        validateUserProfile(makersUserProfileId);
        validateUserProfile(takerIdentity.getId());
        if (userProfileService.isChatUserIgnored(makersUserProfileId)) {
            throw new UserProfileIgnoredException(makersUserProfileId);
        }

        Optional<UserProfile> mediator = muSigTraderMediationService.selectMediator(makersUserProfileId,
                takerIdentity.getId(),
                muSigOffer.getId());
        boolean devShortcutsAllowed = devShortcutsAllowed();
        MuSigDisputeAgentRequirement.requireMediator(mediator, devShortcutsAllowed);

        Optional<UserProfile> arbitrator = muSigTraderArbitrationService.selectArbitrator(makersUserProfileId,
                takerIdentity.getId(),
                muSigOffer.getId(),
                mediator.map(UserProfile::getId));
        MuSigDisputeAgentRequirement.requireArbitrator(arbitrator, devShortcutsAllowed);

        log.info("Selected mediator for trade {}: {}", muSigOffer.getShortId(), mediator.map(UserProfile::getUserName).orElse("N/A"));
        log.info("Market price for trade {}: {}", muSigOffer.getShortId(), marketPrice);
        return takerCreatesProtocol(takerIdentity,
                muSigOffer,
                takersBaseSideAmount,
                takersQuoteSideAmount,
                takersPaymentMethodSpec,
                takersAccount.getAccountPayload(),
                mediator,
                arbitrator,
                marketPrice);
    }

    private MuSigProtocol takerCreatesProtocol(UserIdentity takerIdentity,
                                               MuSigOffer muSigOffer,
                                               Monetary takersBaseSideAmount,
                                               Monetary takersQuoteSideAmount,
                                               PaymentMethodSpec<?> takersPaymentMethodSpec,
                                               AccountPayload<?> takersAccountPayload,
                                               Optional<UserProfile> mediator,
                                               Optional<UserProfile> arbitrator,
                                               long marketPrice) {
        return muSigTradeService.takerCreatesProtocol(takerIdentity.getIdentity(),
                muSigOffer,
                takersBaseSideAmount,
                takersQuoteSideAmount,
                takersPaymentMethodSpec,
                takersAccountPayload,
                mediator,
                arbitrator,
                muSigOffer.getPriceSpec(),
                marketPrice);
    }

    public void createMuSigOpenTradeChannel(MuSigTrade muSigTrade, UserIdentity takerIdentity) {
        checkArgument(isActivated());
        String tradeId = muSigTrade.getId();
        Optional<MuSigOpenTradeChannel> channel = muSigOpenTradeChannelService.findChannelByTradeId(tradeId);
        if (channel.isEmpty()) {
            Optional<UserProfile> makersUserProfile = userProfileService.findUserProfile(muSigTrade.getOffer().getMakersUserProfileId());
            checkArgument(makersUserProfile.isPresent(), "Makers user profile is not present");
            muSigOpenTradeChannelService.traderFindOrCreatesChannel(tradeId,
                    takerIdentity,
                    makersUserProfile.get(),
                    muSigTrade.getContract().getMediator(),
                    muSigTrade.getContract().getArbitrator());
        } else {
            log.warn("When taking an offer it is expected that no MuSigOpenTradeChannel for that trade ID exist yet. " +
                    "In case of failed take offer attempts though it might be that there is a channel present.");
        }
    }

    public void takeOffer(MuSigTrade muSigTrade) {
        checkArgument(isActivated());
        // Starts the trade protocol
        muSigTradeService.takeOffer(muSigTrade);
    }

    public void closeTrade(MuSigTrade muSigTrade, MuSigOpenTradeChannel channel) {
        checkArgument(isActivated());
        // A trade which an earlier close moved to the history left its channel then
        if (muSigTradeService.closeTrade(muSigTrade, channel.getMyUserIdentity().getUserProfile(), channel.getPeer())) {
            leavePrivateChatManager.leaveChannel(channel);
        }
    }

    /**
     * Completes a close which stopped after the trade moved to the history (closed-trades.md rule 6a): the node
     * stopped before the rate-limited write of the channel store, or the leave failed. No screen offers the close of
     * a trade which is not open, so nothing else leaves that channel. The own identity of the channel must be the
     * user profile of the closed trade, which tells the channel of the trader from a channel of a dispute agent with
     * the same trade ID; the dispute agent type does not, as the trader's channel takes the type of a mediation or an
     * arbitration. The channel of an open trade is kept, also when a store written between the two steps of a close
     * holds the trade twice.
     */
    @VisibleForTesting
    void leaveChannelsOfClosedTrades() {
        int numLeft = 0;
        for (MuSigOpenTradeChannel channel : List.copyOf(muSigOpenTradeChannelService.getChannels())) {
            String tradeId = channel.getTradeId();
            try {
                if (muSigTradeService.findOpenTrade(tradeId).isEmpty() && isChannelOfMyClosedTrade(channel)) {
                    leavePrivateChatManager.leaveChannel(channel);
                    numLeft++;
                }
            } catch (Exception e) {
                // One failed leave stops neither the others nor the activation. Not the channel itself: its
                // toString prints the chat messages, which can carry payment account data
                log.warn("Leaving the channel of a closed trade failed. tradeId={}, error={}",
                        StringUtils.sanitizeForLog(tradeId), e.getClass().getSimpleName());
            }
        }
        log.info("Left {} channels of closed trades", numLeft);
    }

    private boolean isChannelOfMyClosedTrade(MuSigOpenTradeChannel channel) {
        String myUserProfileId = channel.getMyUserIdentity().getUserProfile().getId();
        return muSigTradeService.getClosedTrades().stream()
                .anyMatch(closedTrade -> closedTrade.getTradeId().equals(channel.getTradeId()) &&
                        closedTrade.getMyUserProfile().getId().equals(myUserProfileId));
    }

    /* --------------------------------------------------------------------- */
    // Markets API
    /* --------------------------------------------------------------------- */

    // TODO: sort and store custom markets


    /* --------------------------------------------------------------------- */
    // Activation
    /* --------------------------------------------------------------------- */

    /**
     * A trade step which needs the open wallet waits for it; the open wallet lets the open trades go on at once.
     */
    public void onWalletOpened() {
        muSigTradeService.resumeTrades("wallet opened");
    }

    /**
     * Until the wallet reports its sync, the setups do not resume, their steps call no daemon RPC, the maker rejects
     * take offer requests (OFFER_NOT_AVAILABLE) and no take starts; the end of the sync resumes the trades
     * (step-failures.md rule 16).
     */
    public void onWalletSyncedChanged(boolean synced, boolean walletOpen) {
        muSigTradeService.onWalletSyncedChanged(synced, walletOpen);
    }

    /**
     * The spendable balance of the wallet, for the maker's funds check of a take offer request.
     */
    public void onSpendableBalanceChanged(Optional<Long> spendableSats) {
        muSigTradeService.onSpendableBalanceChanged(spendableSats);
    }

    public long getMinimumRedirectReserveOfANewTake() {
        return muSigTradeService.getMinimumRedirectReserveOfANewTake();
    }

    /**
     * Runs on the thread of the GetInfo poll when musigd reports a new ready instance, before the trades resume. The
     * application resets the wallet sync report with it, as musigd forgets its open wallet at a restart.
     */
    public void setNewDaemonInstanceHandler(Runnable handler) {
        muSigTradeService.setNewDaemonInstanceHandler(handler);
    }

    /**
     * Trades without dispute agents and test network addresses are allowed only in dev mode with a daemon on a test
     * network (ADR-0008 D5).
     */
    public boolean devShortcutsAllowed() {
        return muSigTradeService.devShortcutsAllowed();
    }

    private void withdrawMyOffersFromNetwork() {
        muSigOfferService.withdrawMyOffersFromNetwork()
                .whenComplete((results, throwable) -> {
                    // MuSigOfferService logs each failed removal as a warning with its offer id
                    if (throwable != null) {
                        log.debug("Removing own MuSig offers from the network failed", throwable);
                    }
                });
    }

    private boolean isMuSigAvailable(boolean activatedInDevMode) {
        // TODO Store the user's consent per phase with its risk notice (ADR-0008 D5). Until then the release branch
        //  of the gate has no consent and stays closed.
        MuSigActivation.Inputs inputs = MuSigActivation.currentInputs(
                muSigTradeService.getMuSigDaemonInfoProvider().findDaemonInfo(),
                MuSigProtocol.VERSION,
                activatedInDevMode,
                Optional.empty());
        Optional<MuSigActivation.Blocker> blocker = MuSigActivation.findBlocker(inputs);
        // The gate evaluates on every closed trade, so only a change is logged.
        if (!availabilityLogged || !blocker.equals(loggedBlocker)) {
            availabilityLogged = true;
            loggedBlocker = blocker;
            blocker.ifPresentOrElse(reason -> log.info("MuSig is not available: {}", reason),
                    () -> log.info("MuSig is available"));
        }
        return blocker.isEmpty();
    }

    private final class ActivationGatePort implements MuSigActivationGate.Port {
        @Override
        public State getState() {
            return MuSigService.this.getState();
        }

        @Override
        public boolean isMuSigAvailable() {
            return MuSigService.this.isMuSigAvailable(activatedInDevMode);
        }

        @Override
        public int getNumOpenTrades() {
            return muSigTradeService.getTrades().size();
        }

        @Override
        public void setNewTradesAllowed(boolean newTradesAllowed) {
            muSigTradeService.setNewTradesAllowed(newTradesAllowed);
        }

        @Override
        public void setMuSigRuns(boolean muSigRuns) {
            muSigActivated.set(muSigRuns);
        }

        @Override
        public void withdrawMyOffersFromNetwork() {
            MuSigService.this.withdrawMyOffersFromNetwork();
        }

        @Override
        public void restoreMyOffersToNetwork() {
            muSigOfferService.restoreMyOffersToNetwork();
        }

        @Override
        public CompletableFuture<Boolean> activate() {
            return MuSigService.this.activate();
        }

        @Override
        public CompletableFuture<Boolean> deactivate() {
            return MuSigService.this.deactivate();
        }
    }


    /* --------------------------------------------------------------------- */
    // Misc
    /* --------------------------------------------------------------------- */

    public Set<MuSigOffer> getOffers() {
        return muSigOfferService.getMuSigOfferbookService().getOffers();
    }

    public ReadOnlyObservableSet<MuSigOffer> getObservableOffers() {
        return muSigOfferService.getMuSigOfferbookService().getObservableOffers();
    }

    // Rule 20 of trigger-price.md. The notification stays on this device: it names the trigger price, a local setting
    // of the maker (rule 7), and the mobile relay is a third party.
    private void notifyTriggerPriceMet(MuSigOffer muSigOffer) {
        String triggerPrice = findTriggerPrice(muSigOffer.getId())
                .map(PriceFormatter::formatWithCode)
                .orElse(Res.get("data.na"));
        notificationService.dispatchNotification(new MuSigOfferNotification(
                        "MuSigOfferTriggerPriceMet." + muSigOffer.getId() + "." + System.currentTimeMillis(),
                        Res.get("muSig.offer.mine.triggerPriceMet.notification.title"),
                        Res.get("muSig.offer.mine.triggerPriceMet.notification.message", muSigOffer.getShortId(),
                                triggerPrice)),
                false);
    }

    private MuSigOffer findMyOfferOrThrow(MuSigOffer muSigOffer) {
        return muSigOfferService.findMyOffer(muSigOffer.getId())
                .orElseThrow(() -> new IllegalArgumentException("The offer is not one of my offers. offerId="
                        + muSigOffer.getId()));
    }

    /**
     * Whether a payment method of the offer resolves to an account, with the lookup which MuSigTradeService.findMyAccount
     * uses at take time. Without one the maker refuses every take of the offer and its activation is refused
     * ({@link MuSigOfferAccountMissingException}).
     */
    public boolean hasAccountForAnOfferedPaymentMethod(MuSigOffer muSigOffer) {
        return OfferOptionUtil.findAccountOptions(muSigOffer.getOfferOptions()).stream()
                .anyMatch(accountOption -> OfferOptionUtil.findAccountFromSaltedAccountId(
                        accountService.getAccounts(accountOption.getPaymentMethod()),
                        accountOption.getSaltedAccountId(),
                        muSigOffer.getId()).isPresent());
    }

    public void validateUserProfile(String userProfileId) throws UserProfileBannedException, RateLimitExceededException {
        if (bannedUserService.isUserProfileBanned(userProfileId)) {
            throw new UserProfileBannedException(userProfileId);
        }

        if (bannedUserService.isRateLimitExceeding(userProfileId)) {
            throw new RateLimitExceededException(userProfileId);
        }
    }

    /**
     * Whether a BANNED_ACCOUNT_DATA alert of the security manager matches the displayed account data. The alerts are
     * read at call time, as the trade service does when it refuses the payment.
     */
    public boolean isAccountDataBanned(AccountPayload<?> accountPayload) {
        return AuthorizedAlertDataUtils.isAccountDataBanned(alertService.getAuthorizedAlertDataSet().stream(),
                accountPayload.getAccountDataDisplayString());
    }

    /**
     * Reports the peer's banned account data to the moderators, once per trade in this run of the app. The report
     * carries the displayed account data, which the buyer would pay to, and not the stored payload, which can hold
     * private data such as a Monero private view key. A report counts as made once it was handed to at least one known
     * moderator; the send itself is asynchronous and its failure is not seen here. A report which throws or finds no
     * moderator is logged and tried again at the next call, so it never fails the step which shows the ban. The trade
     * ID is claimed before the send, so concurrent calls send one report and no lock is held during the send.
     */
    public void reportBannedAccountData(MuSigTrade trade, UserProfile peer) {
        Optional<AccountPayload<?>> peersAccountPayload = trade.getPeer().getAccountPayload();
        if (peersAccountPayload.isEmpty() || !bannedAccountDataReportedTradeIds.add(trade.getId())) {
            return;
        }
        try {
            String message = "Account data of " + peer.getUserName() + " is banned. Trade " + trade.getShortId()
                    + ". Account data: " + peersAccountPayload.get().getAccountDataDisplayString();
            int numModerators = supportService.getModerationRequestService().reportUserProfile(peer, message);
            if (numModerators == 0) {
                bannedAccountDataReportedTradeIds.remove(trade.getId());
                log.info("The banned account data of trade {} is not reported yet: no moderator is known",
                        trade.getShortId());
            }
        } catch (RuntimeException e) {
            bannedAccountDataReportedTradeIds.remove(trade.getId());
            log.warn("The report of the banned account data of trade {} failed: {}", trade.getShortId(),
                    e.getClass().getSimpleName());
        }
    }
}
