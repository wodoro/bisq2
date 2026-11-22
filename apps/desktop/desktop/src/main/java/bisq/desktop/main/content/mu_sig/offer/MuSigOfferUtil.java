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

import bisq.account.payment_method.PaymentMethod;
import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.main.content.mu_sig.MuSigViewUtils;
import bisq.i18n.Res;
import bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits;
import bisq.presentation.formatters.PercentageFormatter;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.util.Callback;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

@Slf4j
public class MuSigOfferUtil {
    // A lookup hook of the desktop UI harness (MuSigOfferbookAutomationBinder); it has no CSS rule
    public static final String PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS = "mu-sig-offer-price-outside-bound-marker";

    public static String getPriceOutsideBoundTooltip() {
        return getPriceBoundText("muSig.offer.listing.priceOutsideBounds");
    }

    /**
     * The text of the key with the price bound: {0} is the largest distance below and {1} the largest distance above
     * the market price, for example 10% and 50%. All texts which name the bound use it, so that they name it alike.
     */
    public static String getPriceBoundText(String key) {
        return Res.get(key,
                PercentageFormatter.formatToPercentWithSymbol(-PriceLimits.MIN_PERCENTAGE_FROM_MARKET_PRICE, 0),
                PercentageFormatter.formatToPercentWithSymbol(PriceLimits.MAX_PERCENTAGE_FROM_MARKET_PRICE, 0));
    }

    // One tooltip for the whole price cell: a tooltip of the marker would compete with the tooltip of the cell, which
    // JavaFX shows for the parent node as well
    static String getPriceCellTooltip(String priceTooltip, boolean ownOfferPriceOutsideBound) {
        return ownOfferPriceOutsideBound
                ? getPriceOutsideBoundTooltip() + "\n\n" + priceTooltip
                : priceTooltip;
    }

    public static Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>,
            TableCell<MuSigOfferListItem, MuSigOfferListItem>> getUserProfileCellFactory() {
        return column -> new TableCell<>() {
            private UserProfileDisplay userProfileDisplay;

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                if (item != null && !empty) {
                    userProfileDisplay = new UserProfileDisplay(item.getMakerUserProfile(), true, true);
                    userProfileDisplay.setReputationScore(item.getReputationScore());
                    if (item.isMakerIgnored()) {
                        userProfileDisplay.setOpacity(0.4);
                        Tooltip.install(userProfileDisplay, new BisqTooltip(Res.get("offer.takeOffer.makerIgnored.tooltip")));
                    }
                    setGraphic(userProfileDisplay);
                } else {
                    if (userProfileDisplay != null) {
                        userProfileDisplay.dispose();
                        userProfileDisplay = null;
                    }
                    setGraphic(null);
                }
            }
        };
    }

    public static Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>,
            TableCell<MuSigOfferListItem, MuSigOfferListItem>> getPaymentCellFactory() {
        return column -> new TableCell<>() {
            private final HBox hbox = new HBox(5);
            private final BisqTooltip tooltip = new BisqTooltip();

            {
                hbox.setAlignment(Pos.CENTER_LEFT);
            }

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                if (item != null && !empty) {
                    hbox.getChildren().clear();
                    for (PaymentMethod<?> paymentMethod : item.getPaymentMethods()) {
                        Node icon = ImageUtil.getImageViewById(MuSigViewUtils.getPaymentMethodImageId(paymentMethod));
                        Optional<Double> opacity = Optional.ofNullable(item.getAccountAvailableByPaymentMethod().get(paymentMethod))
                                .map(isAccountAvailable -> isAccountAvailable ? 1 : 0.2);
                        if (opacity.isPresent()) {
                            icon.setOpacity(opacity.get());
                        } else {
                            log.error("Unexpected state: accountAvailableByPaymentMethod={}", item.getAccountAvailableByPaymentMethod());
                        }
                        hbox.getChildren().add(icon);
                    }
                    tooltip.setText(item.getPaymentMethodsAsString());
                    Tooltip.install(hbox, tooltip);
                    setGraphic(hbox);
                } else {
                    Tooltip.uninstall(hbox, tooltip);
                    hbox.getChildren().clear();
                    setGraphic(null);
                }
            }
        };
    }

    public static Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>,
            TableCell<MuSigOfferListItem, MuSigOfferListItem>> getPriceCellFactory() {
        return column -> new TableCell<>() {
            private final HBox hbox = new HBox(7);
            private final BisqTooltip tooltip = new BisqTooltip();
            private final Label priceIconLabel = new Label();
            // Only on the user's own offers: the offerbook does not show other users' offers outside the bound.
            // It takes the place of the price type icon, so a marked row is about as wide as the other rows.
            private final Label priceOutsideBoundMarker = new Label();

            {
                hbox.setAlignment(Pos.CENTER_LEFT);
                // The icon is 28 pixels; at about the text height it leaves room for the percentage
                ImageView warningIcon = ImageUtil.getImageViewById("warning-yellow");
                warningIcon.setFitWidth(16);
                warningIcon.setFitHeight(16);
                warningIcon.setPreserveRatio(true);
                priceOutsideBoundMarker.setGraphic(warningIcon);
                priceOutsideBoundMarker.setAccessibleText(getPriceOutsideBoundTooltip());
                priceOutsideBoundMarker.getStyleClass().add(PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS);
                priceOutsideBoundMarker.setMinWidth(Label.USE_PREF_SIZE);
            }

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                priceOutsideBoundMarker.visibleProperty().unbind();
                priceOutsideBoundMarker.managedProperty().unbind();
                priceIconLabel.visibleProperty().unbind();
                priceIconLabel.managedProperty().unbind();
                tooltip.textProperty().unbind();
                accessibleTextProperty().unbind();
                if (item != null && !empty) {
                    hbox.getChildren().clear();

                    BooleanProperty outsideBound = item.getOwnOfferPriceOutsideBound();
                    // The list item updates the price texts before the marker on a market price update. The texts
                    // follow the marker, so that a row never shows the marker next to a percentage inside the bound.
                    Label price = new Label();
                    price.textProperty().bind(Bindings.createStringBinding(item::getPriceWithCodeString, outsideBound));
                    price.setMinWidth(Label.USE_PREF_SIZE);
                    setupPriceIconLabel(item.isHasFixPrice());
                    Label pricePercentage = new Label();
                    pricePercentage.textProperty().bind(Bindings.createStringBinding(item::getFormattedPercentagePrice, outsideBound));
                    pricePercentage.setMinWidth(Label.USE_PREF_SIZE);
                    priceOutsideBoundMarker.visibleProperty().bind(outsideBound);
                    priceOutsideBoundMarker.managedProperty().bind(outsideBound);
                    priceIconLabel.visibleProperty().bind(outsideBound.not());
                    priceIconLabel.managedProperty().bind(outsideBound.not());
                    hbox.getChildren().addAll(price, priceIconLabel, priceOutsideBoundMarker, pricePercentage);

                    tooltip.textProperty().bind(Bindings.createStringBinding(
                            () -> getPriceCellTooltip(item.getPriceTooltip(), outsideBound.get()), outsideBound));
                    Tooltip.install(hbox, tooltip);
                    // A screen reader reads the text of a table cell, not of the labels in its graphic. Without it the
                    // cell falls back to its graphic, as before.
                    accessibleTextProperty().bind(Bindings.createStringBinding(
                            () -> outsideBound.get() ? item.getPriceOutsideBoundAccessibleText() : null, outsideBound));
                    setGraphic(hbox);
                } else {
                    Tooltip.uninstall(hbox, tooltip);
                    setAccessibleText(null);
                    hbox.getChildren().clear();
                    setGraphic(null);
                }
            }

            private void setupPriceIconLabel(boolean hasFixPrice) {
                String priceIconId = hasFixPrice ? "lock-icon-grey" : "chart-icon-grey";
                priceIconLabel.setGraphic(ImageUtil.getImageViewById(priceIconId));
                if (hasFixPrice) {
                    HBox.setMargin(priceIconLabel, new Insets(0));
                } else {
                    HBox.setMargin(priceIconLabel, new Insets(-2, 0, 2, 0));
                }
            }
        };
    }

    public static Callback<TableColumn<MuSigOfferListItem, MuSigOfferListItem>,
            TableCell<MuSigOfferListItem, MuSigOfferListItem>> getBaseAmountCellFactory(boolean showSymbol) {
        return column -> new TableCell<>() {
            private final Label label = new Label();

            @Override
            protected void updateItem(MuSigOfferListItem item, boolean empty) {
                super.updateItem(item, empty);

                if (item != null && !empty) {
                    label.setText(showSymbol ? item.getBaseAmountWithSymbol() : item.getBaseAmountAsString());
                    setGraphic(label);
                } else {
                    setGraphic(null);
                }
            }
        };
    }
}
