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

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.TableCell;
import javafx.scene.control.TextInputControl;
import javafx.stage.WindowEvent;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

public final class MuSigOfferbookAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigOfferbookView> {
    static final String TAKE_OFFER_ID = "take-offer";
    static final String MARKET_TYPES_SCOPE = "mu-sig-offerbook-market-types";
    // Ids per market code in lower case, for example market-eur, add-favourite-eur, favourite-eur, remove-favourite-eur
    static final String MARKET_PREFIX = "market-";
    static final String ADD_FAVOURITE_PREFIX = "add-favourite-";
    static final String FAVOURITE_PREFIX = "favourite-";
    static final String REMOVE_FAVOURITE_PREFIX = "remove-favourite-";
    static final String HARNESS_STAR_STYLE = "-fx-opacity: 1;";
    private static final String TAGGER_KEY = MuSigOfferbookAutomationBinder.class.getName();

    @Override
    public Class<MuSigOfferbookView> viewType() {
        return MuSigOfferbookView.class;
    }

    @Override
    public void bind(MuSigOfferbookView view) {
        scope(view.getRoot(), "mu-sig-offerbook");
        id(view.createOfferAction(), "create-offer");
        // The search box has no accessor for its text field
        if (view.marketSearchBox().lookup(".text-field") instanceof TextInputControl marketSearch) {
            id(marketSearch, "market-search");
        }
        id(view.marketTypeMenu(), "market-type");
        // The menu items show in the popup window of the menu, outside of the view's scope
        id(view.fiatMarketsAction(), "fiat");
        id(view.otherMarketsAction(), "other");
        ContextMenu marketTypes = view.marketTypeMenu().getContextMenu();
        if (!marketTypes.getProperties().containsKey(TAGGER_KEY)) {
            EventHandler<WindowEvent> scoper = event -> scope(marketTypes.getScene().getRoot(), MARKET_TYPES_SCOPE);
            marketTypes.getProperties().put(TAGGER_KEY, scoper);
            marketTypes.addEventHandler(WindowEvent.WINDOW_SHOWN, scoper);
        }

        // The tables create and reuse their cells after the view attached. After each layout pulse the selectors move
        // to the cells which show the item.
        tagAfterEveryLayout(view.offerTable(), MuSigOfferbookAutomationBinder::tagFirstTakeOfferButton);
        tagAfterEveryLayout(view.marketList(), table -> tagMarketCells(table, MARKET_PREFIX, ADD_FAVOURITE_PREFIX));
        tagAfterEveryLayout(view.favouritesList(), table -> tagMarketCells(table, FAVOURITE_PREFIX, REMOVE_FAVOURITE_PREFIX));
    }

    // A table updates its cells in the layout pass of the pulse, also when the table itself does not change its layout
    // state (a filtered market list), so the selectors follow the scene's layout pulses
    static void tagAfterEveryLayout(Node node, Consumer<Parent> tagger) {
        if (!(node instanceof Parent table) || table.getProperties().containsKey(TAGGER_KEY)) {
            return;
        }
        Runnable tagging = () -> tagger.accept(table);
        ChangeListener<Scene> sceneListener = (observable, oldScene, newScene) -> {
            if (oldScene != null) {
                oldScene.removePostLayoutPulseListener(tagging);
            }
            if (newScene != null) {
                newScene.addPostLayoutPulseListener(tagging);
            }
        };
        table.getProperties().put(TAGGER_KEY, sceneListener);
        table.sceneProperty().addListener(sceneListener);
        sceneListener.changed(table.sceneProperty(), null, table.getScene());
        tagging.run();
    }

    static void tagFirstTakeOfferButton(Parent table) {
        boolean tagged = false;
        for (Node button : table.lookupAll("." + MuSigOfferbookView.TAKE_OFFER_BUTTON_STYLE_CLASS)) {
            button.getProperties().remove(DesktopAutomationMetadata.ID_KEY);
            if (!tagged && button.isVisible() && button.getParent() != null) {
                DesktopAutomationMetadata.setId(button, TAKE_OFFER_ID);
                tagged = true;
            }
        }
    }

    // The market cell is the one with the favourite star. A cell which turns empty drops its star, so every cell loses
    // its selector first. A table can keep a spare cell with a shown item, so a market is tagged once.
    // The style sheet shows a star only while the mouse is over its row. The harness cannot hover, and it does not
    // click a transparent node, so in harness runs every star shows.
    static void tagMarketCells(Parent table, String cellPrefix, String starPrefix) {
        Set<String> tagged = new HashSet<>();
        for (Node node : table.lookupAll(".table-cell")) {
            node.getProperties().remove(DesktopAutomationMetadata.ID_KEY);
            Node star = node.lookup("." + MuSigOfferbookView.FAVOURITE_LABEL_STYLE_CLASS);
            if (star == null) {
                continue;
            }
            star.getProperties().remove(DesktopAutomationMetadata.ID_KEY);
            star.setStyle(HARNESS_STAR_STYLE);
            if (node instanceof TableCell<?, ?> cell && !cell.isEmpty() && cell.isVisible() && cell.getParent() != null
                    && cell.getItem() instanceof MuSigMarketItem item) {
                String code = item.getRelevantMarketCode().toLowerCase(Locale.ROOT);
                if (tagged.add(code)) {
                    DesktopAutomationMetadata.setId(cell, cellPrefix + code);
                    DesktopAutomationMetadata.setId(star, starPrefix + code);
                }
            }
        }
    }
}
