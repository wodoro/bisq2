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

package bisq.trade.mu_sig.handler;

import bisq.offer.mu_sig.MuSigOffer;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import lombok.extern.slf4j.Slf4j;

/**
 * Removes the maker's taken offer if the user chose to close an offer when it is taken. Best effort: a failed removal
 * is logged and the trade goes on.
 */
@Slf4j
public final class MuSigMakersOfferRemoval {
    private MuSigMakersOfferRemoval() {
    }

    public static void removeIfCloseWhenTaken(ServiceProvider serviceProvider, MuSigTrade trade) {
        if (!serviceProvider.getSettingsService().getCloseMyOfferWhenTaken().get()) {
            return;
        }
        MuSigOffer offer = trade.getContract().getOffer();
        serviceProvider.getOfferService().getMuSigOfferService().removeOffer(offer)
                .whenComplete((deleteChatMessageResult, throwable) -> {
                    if (throwable == null) {
                        log.info("Offer with ID {} removed", offer.getId());
                    } else {
                        log.error("We got an error when removing offer with ID {}", offer.getId(), throwable);
                    }
                });
    }
}
