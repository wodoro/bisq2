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

package bisq.desktop.main.content.mu_sig.offer.my_offers;

import bisq.account.AccountService;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.common.util.StringUtils;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferPolicyTexts;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.MuSigCreateOfferController;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.MuSigCreateOfferMarketCheck;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.mu_sig.MuSigOfferAccountMissingException;
import bisq.mu_sig.MuSigService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigTriggerPriceMetException;
import bisq.presentation.formatters.PriceFormatter;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigNewTradesNotAllowedException;
import bisq.trade.mu_sig.NoUsableBurningmanSnapshotException;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationService;
import com.google.common.annotations.VisibleForTesting;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

@Slf4j
public class MuSigMyOffersController implements Controller {
    private static final long FRESHNESS_CHECK_INTERVAL_MS = TimeUnit.SECONDS.toMillis(30);

    @Getter
    private final MuSigMyOffersView view;
    private final MuSigMyOffersModel model;
    private final MuSigService muSigService;
    private final UserIdentityService userIdentityService;
    private final MarketPriceService marketPriceService;
    private final UserProfileService userProfileService;
    private final IdentityService identityService;
    private final ReputationService reputationService;
    private final AccountService accountService;
    private final SettingsService settingsService;
    private final long freshnessCheckIntervalMs;
    private Pin myOffersPin, deactivatedOfferIdsPin, marketPricesPin;
    @Nullable
    private UIScheduler freshnessScheduler;
    // A queued resync or refresh which runs after onDeactivate changes nothing
    private boolean active;
    // A check which keeps failing for an offer is a warning once while My offers is shown, as it runs on every
    // refresh; the failed account check is kept in the row state
    private final Set<String> offerIdsOfFailedTriggerPriceCheck = new HashSet<>();

    public MuSigMyOffersController(ServiceProvider serviceProvider) {
        this(serviceProvider, FRESHNESS_CHECK_INTERVAL_MS);
    }

    @VisibleForTesting
    MuSigMyOffersController(ServiceProvider serviceProvider, long freshnessCheckIntervalMs) {
        this.freshnessCheckIntervalMs = freshnessCheckIntervalMs;
        muSigService = serviceProvider.getMuSigService();
        userIdentityService = serviceProvider.getUserService().getUserIdentityService();
        marketPriceService = serviceProvider.getBondedRolesService().getMarketPriceService();
        userProfileService = serviceProvider.getUserService().getUserProfileService();
        identityService = serviceProvider.getIdentityService();
        reputationService = serviceProvider.getUserService().getReputationService();
        accountService = serviceProvider.getAccountService();
        settingsService = serviceProvider.getSettingsService();

        model = new MuSigMyOffersModel();
        view = new MuSigMyOffersView(model, this);
    }

    // My offers lists the own offers of the store, also the deactivated ones, which the offerbook no longer holds.
    // A change of either set is a resync on the UI thread: a removal changes both sets, in no fixed order. The
    // observers run inside the write of the store, also on the UI thread when the switch of this screen made the
    // change, under the locks of the store and of the trigger price. So the resync always waits for the next render
    // frame, outside those locks; UIThread.run would run it at once on the UI thread.
    @Override
    public void onActivate() {
        active = true;
        model.setMyUserProfileIds(userIdentityService.getMyUserProfileIds());
        model.setShouldShowMyProfileColumn(model.getMyUserProfileIds().size() > 1);
        model.setMuSigMarket(settingsService.getSelectedMuSigMarket().get());

        myOffersPin = muSigService.getObservableMyOffers().addObserver(this::requestResync);
        deactivatedOfferIdsPin = muSigService.getObservableDeactivatedOfferIds().addObserver(this::requestResync);
        // A price update can meet a trigger price; a price also turns stale without an update, and an account can be
        // added or removed, so the row states are refreshed periodically too
        marketPricesPin = marketPriceService.getMarketPriceByCurrencyMap()
                .addObserver(() -> UIThread.run(this::updateRowStates));
        freshnessScheduler = UIScheduler.run(this::refreshRowStates).periodically(freshnessCheckIntervalMs);
        // The view attaches after this and sorts and exports the items, so they are listed at once
        resync();
    }

    @Override
    public void onDeactivate() {
        active = false;
        myOffersPin.unbind();
        deactivatedOfferIdsPin.unbind();
        marketPricesPin.unbind();
        if (freshnessScheduler != null) {
            freshnessScheduler.stop();
            freshnessScheduler = null;
        }

        model.getMuSigMyOffersListItems().forEach(MuSigOfferListItem::dispose);
        model.getMuSigMyOffersListItems().clear();
        model.getMuSigMyOffersIds().clear();
        model.getRowStateByOfferId().clear();
        offerIdsOfFailedTriggerPriceCheck.clear();
    }

    @VisibleForTesting
    MuSigMyOffersModel getModel() {
        return model;
    }

    void onCreateOffer() {
        Market market = model.getMuSigMarket() != null
                ? model.getMuSigMarket()
                : MarketRepository.getDefaultBtcFiatMarket();
        Optional<String> warning = MuSigCreateOfferMarketCheck.findWarning(market, marketPriceService::hasMarketPrice);
        if (warning.isPresent()) {
            new Popup().warning(warning.get()).show();
            return;
        }
        Navigation.navigateTo(NavigationTarget.MU_SIG_CREATE_OFFER,
                new MuSigCreateOfferController.InitData(market));
    }

    void onRemoveOffer(MuSigOffer muSigOffer) {
        new Popup().warning(Res.get("muSig.offer.listing.removeOffer.confirmation"))
                .actionButtonText(Res.get("confirmation.yes"))
                .onAction(() -> doRemoveOffer(muSigOffer))
                .closeButtonText(Res.get("confirmation.no"))
                .show();
    }

    /**
     * The switch asks for the state; it shows the state of the store again once the call is done. A refusal leaves
     * the offer as it was and tells the maker why.
     */
    void onSetActive(MuSigOffer muSigOffer, boolean activate) {
        Optional<MuSigMyOfferRowState> rowState = model.findRowState(muSigOffer.getId());
        if (rowState.isEmpty() || model.getPendingOfferIds().contains(muSigOffer.getId())
                || rowState.get().getActivated().get() == activate) {
            return;
        }
        model.getPendingOfferIds().add(muSigOffer.getId());
        updateRowState(muSigOffer, rowState.get());
        CompletableFuture<?> result;
        try {
            result = activate ? muSigService.activateOffer(muSigOffer) : muSigService.deactivateOffer(muSigOffer);
        } catch (Exception e) {
            onSetActiveDone(muSigOffer, activate, e);
            return;
        }
        result.whenComplete((ignored, throwable) -> UIThread.run(() -> onSetActiveDone(muSigOffer, activate, throwable)));
    }

    void onGoToOffer(MuSigOffer muSigOffer) {
        muSigService.getSelectedMuSigOffer().set(muSigOffer);
        Navigation.navigateTo(NavigationTarget.MU_SIG_OFFERBOOK);
    }

    void applySearchPredicate(String searchText) {
        String string = searchText == null ? "" : searchText.toLowerCase();
        model.setSearchStringPredicate(item ->
                StringUtils.isEmpty(string)
                        || item.getMarket().getMarketDisplayName().toLowerCase().contains(string)
                        || item.getMakerUserProfile().getUserName().toLowerCase().contains(string)
                        || item.getOfferId().toLowerCase().contains(string)
                        || item.getOfferDateString().toLowerCase().contains(string)
                        || item.getBaseAmountAsString().contains(string)
                        || item.getQuoteAmountAsString().contains(string)
                        || item.getPriceWithCodeString().contains(string)
                        || item.getPaymentMethodsAsString().toLowerCase().contains(string));
        applyPredicates();
    }

    private void applyPredicates() {
        model.getFilteredMuSigMyOffersListItems().setPredicate(null);
        model.getFilteredMuSigMyOffersListItems().setPredicate(model.getMuSigMyOffersListItemsPredicate());
    }

    private void doRemoveOffer(MuSigOffer muSigOffer) {
        try {
            muSigService.removeOffer(muSigOffer);
        } catch (UserProfileBannedException e) {
            UIThread.run(() -> {
                // We do not inform banned users about being banned
            });
        } catch (RateLimitExceededException e) {
            UIThread.run(() -> {
                new Popup().warning(Res.get("muSig.offer.listing.rateLimitsExceeded.removeOffer.warning")).show();
            });
        }
    }

    private void onSetActiveDone(MuSigOffer muSigOffer, boolean activate, @Nullable Throwable throwable) {
        model.getPendingOfferIds().remove(muSigOffer.getId());
        model.findRowState(muSigOffer.getId()).ifPresent(rowState -> updateRowState(muSigOffer, rowState));
        if (throwable == null) {
            return;
        }
        Throwable cause = unwrap(throwable);
        if (activate) {
            findActivationRefusal(cause, muSigService.findTriggerPrice(muSigOffer.getId()))
                    .ifPresent(text -> new Popup().warning(text).show());
        } else {
            log.warn("Deactivating my offer failed. offerId={}", muSigOffer.getId(), cause);
            new Popup().warning(Res.get("muSig.offer.mine.deactivate.failed.warning")).show();
        }
    }

    /**
     * The text for a refused or failed activation, thrown at once or through the future of the activation. Empty for
     * a banned profile, as a banned user is not told about the ban.
     */
    static Optional<String> findActivationRefusal(Throwable cause, Optional<PriceQuote> triggerPrice) {
        if (cause instanceof UserProfileBannedException) {
            return Optional.empty();
        } else if (cause instanceof RateLimitExceededException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.rateLimitsExceeded.warning"));
        } else if (cause instanceof MuSigNewTradesNotAllowedException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.newTradesNotAllowed.warning"));
        } else if (cause instanceof TradeRestrictedException restrictedException) {
            return Optional.of(TradeExceptionHandler.localizedMessage(restrictedException));
        } else if (cause instanceof MuSigOfferPolicyException policyException) {
            return Optional.of(MuSigOfferPolicyTexts.get(policyException.getRejection()));
        } else if (cause instanceof NoUsableBurningmanSnapshotException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.noBurningmanSnapshot.warning"));
        } else if (cause instanceof MuSigOfferAccountMissingException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.noAccount.warning"));
        } else if (cause instanceof MuSigOfferAccountNotShareableException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.accountNotShareable.warning"));
        } else if (cause instanceof MuSigTriggerPriceMetException) {
            return Optional.of(Res.get("muSig.offer.mine.activate.triggerPriceMet.warning",
                    triggerPrice.map(PriceFormatter::formatWithCode).orElse(Res.get("data.na"))));
        }
        // The cause is in the log only: its message is not written for users
        log.warn("Activating my offer failed", cause);
        return Optional.of(Res.get("muSig.offer.mine.activate.failed.warning"));
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable cause = throwable;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private void requestResync() {
        UIThread.runOnNextRenderFrame(this::resync);
    }

    private void resync() {
        if (!active) {
            return;
        }
        Map<String, MuSigOffer> offerById = new HashMap<>();
        muSigService.getObservableMyOffers().forEach(offer -> offerById.put(offer.getId(), offer));

        List<MuSigOfferListItem> removed = model.getMuSigMyOffersListItems().stream()
                .filter(item -> !offerById.containsKey(item.getOffer().getId()))
                .toList();
        removed.forEach(item -> {
            item.dispose();
            model.getMuSigMyOffersIds().remove(item.getOffer().getId());
            model.getRowStateByOfferId().remove(item.getOffer().getId());
        });
        model.getMuSigMyOffersListItems().removeAll(removed);

        offerById.values().forEach(offer -> {
            String offerId = offer.getId();
            if (model.getMuSigMyOffersIds().contains(offerId)) {
                return;
            }
            // The own profile is known, so an item is only missing in a broken state
            MuSigOfferListItem.create(offer,
                            marketPriceService,
                            userProfileService,
                            identityService,
                            reputationService,
                            accountService)
                    .ifPresentOrElse(item -> {
                                // The state exists before the row, so that its cells find it
                                MuSigMyOfferRowState rowState = new MuSigMyOfferRowState();
                                updateAccountReasons(offer, rowState);
                                model.getRowStateByOfferId().put(offerId, rowState);
                                model.getMuSigMyOffersIds().add(offerId);
                                model.getMuSigMyOffersListItems().add(item);
                            },
                            () -> log.warn("My offer {} is not listed: the profile of its maker, "
                                    + "one of my profiles, is not known", offer.getShortId()));
        });

        // The accounts of the rows which were listed before are checked by the periodic refresh: a change of the
        // store, for example a deactivation of several offers, does not change them
        updateRowStates();
        updateFilteredMuSigMyOffersListItems();
    }

    private void refreshRowStates() {
        if (!active) {
            return;
        }
        updateAccountReasons();
        updateRowStates();
    }

    // The account reasons depend on the offer and the accounts only, so neither a price update nor a change of the
    // store derives them again for a listed row; an account can be added or removed, so the periodic refresh does
    private void updateAccountReasons() {
        model.getMuSigMyOffersListItems().forEach(item -> model.findRowState(item.getOffer().getId())
                .ifPresent(rowState -> updateAccountReasons(item.getOffer(), rowState)));
    }

    private void updateRowStates() {
        if (!active) {
            return;
        }
        // The same for every row, and finding one builds an exception, so it is read once per update
        Optional<String> restriction = findRestrictionText();
        model.getMuSigMyOffersListItems().forEach(item -> model.findRowState(item.getOffer().getId())
                .ifPresent(rowState -> updateRowState(item.getOffer(), rowState, restriction)));
    }

    // Read on every update: a restriction can begin or end while My offers is shown. A halt or a required version
    // keeps the published offers, but the node ignores every take request and refuses an activation
    // (trade-restrictions.md rules 1a and 1d)
    private Optional<String> findRestrictionText() {
        return muSigService.findTradeRestriction().map(TradeExceptionHandler::localizedMessage);
    }

    private void updateRowState(MuSigOffer muSigOffer, MuSigMyOfferRowState rowState) {
        updateRowState(muSigOffer, rowState, findRestrictionText());
    }

    private void updateRowState(MuSigOffer muSigOffer, MuSigMyOfferRowState rowState, Optional<String> restriction) {
        boolean activated = !muSigService.isDeactivated(muSigOffer);
        rowState.getActivated().set(activated);
        boolean pending = model.getPendingOfferIds().contains(muSigOffer.getId());
        rowState.getPending().set(pending);
        // Read on every update: MuSig can wind down or come back while My offers is shown
        boolean newTradesAllowed = muSigService.isNewTradesAllowed();
        boolean activationClosed = !activated && (!newTradesAllowed || restriction.isPresent());
        // While new trades are not allowed, the activated offers are withdrawn from the network and every take is
        // refused (activation.md rule 12); they stay activated and are published again when new trades are allowed
        boolean takesClosed = activated && !newTradesAllowed;
        rowState.getSwitchDisabled().set(pending || activationClosed);
        rowState.getGoToOfferShown().set(activated && newTradesAllowed && !rowState.getAccountNotShareable().get()
                && !rowState.getAccountMissing().get());

        Optional<PriceQuote> triggerPrice = muSigService.findTriggerPrice(muSigOffer.getId());
        rowState.getTriggerPriceQuote().set(triggerPrice);
        rowState.getTriggerPrice().set(triggerPrice.map(PriceFormatter::formatWithCode).orElse(Res.get("data.na")));
        rowState.getTriggerPriceMet().set(triggerPrice.isPresent() && isTriggerPriceMet(muSigOffer));
        rowState.getNoFreshMarketPrice().set(triggerPrice.isPresent()
                && !muSigService.hasFreshMarketPrice(muSigOffer.getMarket()));
        String markerTooltip = String.join("\n\n", findMarkerReasons(rowState, takesClosed, restriction));
        rowState.getMarkerTooltip().set(markerTooltip);

        String switchTooltip;
        if (pending) {
            switchTooltip = Res.get("muSig.offer.mine.table.cell.active.pending.tooltip");
        } else if (!activated && !newTradesAllowed) {
            switchTooltip = Res.get("muSig.offer.mine.table.cell.active.newTradesNotAllowed.tooltip");
        } else if (activated) {
            // The marker names why such an offer is not taken, so the switch does not claim that it can be
            switchTooltip = markerTooltip.isEmpty()
                    ? Res.get("muSig.offer.mine.table.cell.active.activated.tooltip")
                    : Res.get("muSig.offer.mine.table.cell.active.activated.notTaken.tooltip");
        } else {
            // A marker of a deactivated offer names why its activation is refused
            switchTooltip = markerTooltip.isEmpty()
                    ? Res.get("muSig.offer.mine.table.cell.active.deactivated.tooltip")
                    : Res.get("muSig.offer.mine.table.cell.active.deactivated.activationRefused.tooltip");
        }
        rowState.getSwitchTooltip().set(switchTooltip);
        rowState.getSwitchAccessibleText().set(markerTooltip.isEmpty()
                ? switchTooltip
                : switchTooltip + "\n\n" + markerTooltip);
    }

    // The permanent reason first; while the trigger price is met the missing fresh price changes nothing. A missing
    // fresh price refuses the takes of an active offer only: a deactivated offer is not taken, and its activation is
    // allowed (rule 18 of trigger-price.md), so the reasons of a deactivated offer are the refusals of its activation.
    private static List<String> findMarkerReasons(MuSigMyOfferRowState rowState,
                                                  boolean takesClosed,
                                                  Optional<String> restriction) {
        List<String> reasons = new ArrayList<>();
        if (rowState.getAccountCheckFailed().get()) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.accountCheckFailed.tooltip"));
        } else if (rowState.getAccountMissing().get()) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.accountMissing.tooltip"));
        } else if (rowState.getAccountNotShareable().get()) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.accountNotShareable.tooltip"));
        }
        if (takesClosed) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.newTradesNotAllowed.tooltip"));
        }
        restriction.ifPresent(reasons::add);
        if (rowState.getTriggerPriceMet().get()) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.triggerPrice.met.tooltip"));
        } else if (rowState.getNoFreshMarketPrice().get() && rowState.getActivated().get()) {
            reasons.add(Res.get("muSig.offer.mine.table.cell.triggerPrice.noFreshPrice.tooltip"));
        }
        return reasons;
    }

    // A stored trigger price is checked at load (rule 9), so a refusal of rule 4 is not expected; it shows no marker
    private boolean isTriggerPriceMet(MuSigOffer muSigOffer) {
        String offerId = muSigOffer.getId();
        try {
            boolean met = muSigService.isTriggerPriceMet(muSigOffer);
            offerIdsOfFailedTriggerPriceCheck.remove(offerId);
            return met;
        } catch (RuntimeException e) {
            if (offerIdsOfFailedTriggerPriceCheck.add(offerId)) {
                log.warn("The trigger price of my offer could not be checked. offerId={}", offerId, e);
            } else {
                log.debug("The trigger price of my offer could not be checked again. offerId={}, error={}",
                        offerId, e.getMessage());
            }
            return false;
        }
    }

    // Both reasons use the account lookup of the facade, which refuses the activation for them. A failure, for example
    // two accounts with the same salted id, must not stop the update of the other rows. The offer domain applies the
    // same rule and does not publish such an offer either, so it is marked, with a text of its own, as the accounts may
    // be shareable.
    private void updateAccountReasons(MuSigOffer muSigOffer, MuSigMyOfferRowState rowState) {
        try {
            rowState.getAccountMissing().set(!muSigService.hasAccountForAnOfferedPaymentMethod(muSigOffer));
            rowState.getAccountNotShareable().set(!muSigService.canShareAccountsWithPeer(muSigOffer));
            rowState.getAccountCheckFailed().set(false);
        } catch (RuntimeException e) {
            if (rowState.getAccountCheckFailed().get()) {
                log.debug("The accounts of my offer could not be checked again. offerId={}, error={}",
                        muSigOffer.getId(), e.getMessage());
            } else {
                log.warn("The accounts of my offer could not be checked. offerId={}", muSigOffer.getId(), e);
            }
            rowState.getAccountNotShareable().set(true);
            rowState.getAccountCheckFailed().set(true);
        }
    }

    private void updateFilteredMuSigMyOffersListItems() {
        model.getFilteredMuSigMyOffersListItems().setPredicate(null);
        model.getFilteredMuSigMyOffersListItems().setPredicate(model.getMuSigMyOffersListItemsPredicate());
    }
}
