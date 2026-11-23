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

import bisq.common.monetary.PriceQuote;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import lombok.Getter;

import java.util.Optional;

/**
 * The state of one own offer in My offers which the shared offer list item does not hold. The controller derives it
 * from the own offers store on the UI thread; the cells only bind to it.
 */
@Getter
final class MuSigMyOfferRowState {
    private final BooleanProperty activated = new SimpleBooleanProperty();
    // "Go to offer" leads to the offerbook to take an activated offer, so it is hidden when the account rule refused
    // its publish, when no payment method has an account (every take fails) or while new trades are not allowed
    private final BooleanProperty goToOfferShown = new SimpleBooleanProperty();
    // An activation or a deactivation of the offer runs; the switch waits for its result
    private final BooleanProperty pending = new SimpleBooleanProperty();
    private final BooleanProperty switchDisabled = new SimpleBooleanProperty();
    private final StringProperty switchTooltip = new SimpleStringProperty("");
    // The switch tooltip and the reasons of the marker, which keyboard and screen reader users cannot hover
    private final StringProperty switchAccessibleText = new SimpleStringProperty("");
    private final ObjectProperty<Optional<PriceQuote>> triggerPriceQuote = new SimpleObjectProperty<>(Optional.empty());
    // The formatted trigger price, or the placeholder of a missing value without one
    private final StringProperty triggerPrice = new SimpleStringProperty("");
    // A fresh market price meets the trigger price (rule 17 of trigger-price.md): the activation is refused
    private final BooleanProperty triggerPriceMet = new SimpleBooleanProperty();
    // The offer has a trigger price but its market has no fresh price, so takes are refused (rule 15)
    private final BooleanProperty noFreshMarketPrice = new SimpleBooleanProperty();
    // An account of the offer cannot go to the peer, so the offer is not published (AccountUtils.canShareWithPeer)
    private final BooleanProperty accountNotShareable = new SimpleBooleanProperty();
    // No payment method of the offer resolves to an account: the maker refuses every take and the activation is
    // refused (MuSigOfferAccountMissingException)
    private final BooleanProperty accountMissing = new SimpleBooleanProperty();
    // The account check threw, so the offer is not published either; accountNotShareable is then set too
    private final BooleanProperty accountCheckFailed = new SimpleBooleanProperty();
    // One reason per paragraph why the offer is not taken or cannot be activated; empty shows no marker
    private final StringProperty markerTooltip = new SimpleStringProperty("");
}
