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

package bisq.desktop.main.content.mu_sig.trade.trade_limits;

import bisq.desktop.common.Styles;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.TabView;
import bisq.desktop.components.containers.Spacer;
import bisq.desktop.components.controls.BisqIconButton;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.overlay.OverlayModel;
import bisq.i18n.Res;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class TradeLimitsView extends TabView<TradeLimitsModel, TradeLimitsController> {
    // When the overlay window is shown, the scene focuses the first focusable node, on the overview the Next button
    // below the fold, and the scroll pane scrolls it into view after TabView reset the scroll position of the new page.
    // The same happens after a tab change, as the focused node left with the previous page. The scene moved the focus,
    // not the user, so the page goes back to its top, and the focus goes to the page itself: left on the Next button
    // below the fold, Space would activate a button the user cannot see, and Tab starts from the top of the page.
    // A page must not replace a focused node while the user works on it: the scene would move the focus, and the page
    // would go back to its top.
    private final ChangeListener<Node> focusOwnerListener = (observable, oldOwner, newOwner) -> {
        boolean movedByTheScene = oldOwner == null || oldOwner.getScene() == null;
        if (movedByTheScene && isOnPage(newOwner)) {
            UIThread.runOnNextRenderFrame(() -> {
                Node page = scrollPane.getContent();
                if (page != null && page.getScene() != null) {
                    page.requestFocus();
                }
                scrollPane.setVvalue(0);
            });
        }
    };
    private Scene scene;
    private Button closeButton;

    public TradeLimitsView(TradeLimitsModel model, TradeLimitsController controller) {
        super(model, controller);

        root.setPadding(new Insets(40, 68, 40, 68));
        root.getStyleClass().add("popup-bg");

        topBox.setPadding(new Insets(0, 0, 0, 0));
        lineAndMarker.setPadding(new Insets(0, 0, 0, 0));

        Styles styles = new Styles("bisq-text-grey-9", "bisq-text-white", "bisq-text-green", "bisq-text-grey-9");
        addTab(Res.get("muSig.trade.limits.overview"),
                NavigationTarget.MU_SIG_TRADE_LIMITS_OVERVIEW,
                styles);
        addTab(Res.get("muSig.trade.limits.algorithm"),
                NavigationTarget.MU_SIG_TRADE_LIMITS_ALGORITHM,
                styles);
        addTab(Res.get("muSig.trade.limits.simulation"),
                NavigationTarget.MU_SIG_TRADE_LIMITS_SIMULATION,
                styles);
    }

    @Override
    protected void onViewAttached() {
        line.prefWidthProperty().unbind();
        double paddings = root.getPadding().getLeft() + root.getPadding().getRight();
        line.prefWidthProperty().bind(root.widthProperty().subtract(paddings));

        closeButton.setOnAction(e -> controller.onClose());

        root.setPrefWidth(OverlayModel.WIDTH + 60);
        root.setPrefHeight(OverlayModel.HEIGHT + 140);

        scene = root.getScene();
        scene.focusOwnerProperty().addListener(focusOwnerListener);
    }

    @Override
    protected void onViewDetached() {
        line.prefWidthProperty().unbind();
        closeButton.setOnAction(null);

        if (scene != null) {
            scene.focusOwnerProperty().removeListener(focusOwnerListener);
            scene = null;
        }
    }

    private boolean isOnPage(Node node) {
        Node page = scrollPane.getContent();
        for (Node current = node; current != null && page != null; current = current.getParent()) {
            if (current == page) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void setupTopBox() {
        headline = new Label();
        headline.getStyleClass().add("bisq-text-17");

        closeButton = BisqIconButton.createIconButton("close");

        headline.setText(Res.get("muSig.trade.limits"));

        HBox.setMargin(headline, new Insets(0, 0, 0, -2));
        HBox hBox = new HBox(headline, Spacer.fillHBox(), closeButton);

        tabs.setFillHeight(true);
        tabs.setSpacing(46);
        tabs.setMinHeight(35);

        topBox = new VBox();
        VBox.setMargin(hBox, new Insets(0, 0, 17, 0));
        topBox.getChildren().addAll(hBox, tabs);
    }

    @Override
    protected void setupLineAndMarker() {
        super.setupLineAndMarker();

        line.getStyleClass().remove("bisq-dark-bg");
        line.getStyleClass().add("bisq-mid-grey");
    }
}
