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

package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig;

import bisq.desktop.CssConfig;
import bisq.desktop.common.Layout;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.common.view.View;
import bisq.desktop.components.controls.Switch;
import bisq.desktop.main.content.authorized_role.DetachedChatPlaceholder;
import bisq.desktop.main.content.authorized_role.DetachedWindowBounds;
import bisq.desktop.main.content.authorized_role.DisputeCaseHeaderRow;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.Modality;
import javafx.stage.Stage;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

@Slf4j
public class MuSigArbitratorView extends View<ScrollPane, MuSigArbitratorModel, MuSigArbitratorController> {
    private final VBox centerVBox, chatVBox, chatMessagesComponent, chatUnavailablePlaceholder;
    private final DisputeCaseHeaderRow arbitrationCaseHeader;
    private final DetachedChatPlaceholder detachedChatPlaceholder;
    private final MuSigArbitrationTableView muSigArbitrationTableView;
    private final Label chatUnavailableTitle, chatUnavailableDescription;
    private Subscription noOpenCasesPin, chatWindowPin, chatAvailablePin, chatUnavailableTitlePin, chatUnavailableDescriptionPin,
            needsLayoutPin, chatNeedsLayoutPin;
    private Stage detachedChatWindow;

    public MuSigArbitratorView(MuSigArbitratorModel model,
                               MuSigArbitratorController controller,
                               DisputeCaseHeaderRow arbitrationCaseHeader,
                               VBox chatMessagesComponent) {

        super(new ScrollPane(), model, controller);

        muSigArbitrationTableView = new MuSigArbitrationTableView(model, controller);

        this.arbitrationCaseHeader = arbitrationCaseHeader;
        this.chatMessagesComponent = chatMessagesComponent;
        this.chatMessagesComponent.setMinHeight(200);
        this.chatMessagesComponent.setPadding(new Insets(0, -30, -15, -30));
        chatUnavailableTitle = new Label();
        chatUnavailableDescription = new Label();
        chatUnavailableTitle.getStyleClass().add("large-text");
        chatUnavailableTitle.setTextAlignment(TextAlignment.CENTER);
        chatUnavailableDescription.getStyleClass().add("normal-text");
        chatUnavailableDescription.setTextAlignment(TextAlignment.CENTER);
        chatUnavailablePlaceholder = new VBox(10, chatUnavailableTitle, chatUnavailableDescription);
        chatUnavailablePlaceholder.setAlignment(Pos.CENTER);
        chatUnavailablePlaceholder.getStyleClass().add("chat-container-placeholder-text");
        chatUnavailablePlaceholder.setStyle("-fx-padding: 0;");

        StackPane chatContentSlot = new StackPane();
        chatContentSlot.setAlignment(Pos.CENTER);
        chatContentSlot.setMinHeight(200);
        chatContentSlot.setMaxWidth(Double.MAX_VALUE);
        chatContentSlot.setMaxHeight(Double.MAX_VALUE);
        VBox.setVgrow(chatContentSlot, Priority.ALWAYS);
        VBox.setMargin(chatContentSlot, new Insets(0, 30, 15, 30));
        chatContentSlot.getChildren().addAll(chatMessagesComponent, chatUnavailablePlaceholder);
        chatUnavailablePlaceholder.setVisible(false);
        chatUnavailablePlaceholder.setManaged(false);

        chatVBox = new VBox(arbitrationCaseHeader, Layout.hLine(), chatContentSlot);
        chatVBox.setAlignment(Pos.CENTER);
        chatVBox.getStyleClass().add("bisq-easy-container");

        detachedChatPlaceholder = new DetachedChatPlaceholder(controller::onCloseChatWindow, this::showDetachedChatWindow);

        VBox.setVgrow(chatVBox, Priority.ALWAYS);
        VBox.setMargin(muSigArbitrationTableView, new Insets(0, 0, 10, 0));
        centerVBox = new VBox(muSigArbitrationTableView, chatVBox);
        centerVBox.setAlignment(Pos.TOP_CENTER);
        centerVBox.setFillWidth(true);
        centerVBox.setPadding(new Insets(25, 0, 0, 0));

        VBox.setVgrow(centerVBox, Priority.ALWAYS);
        root.setContent(centerVBox);

        root.setFitToWidth(true);
        root.setFitToHeight(true);
    }

    @Override
    protected void onViewAttached() {
        muSigArbitrationTableView.initialize();
        noOpenCasesPin = EasyBind.subscribe(model.getNoOpenCases(), noOpenCases -> {
            chatVBox.setVisible(!noOpenCases);
            chatVBox.setManaged(!noOpenCases);
        });
        chatAvailablePin = EasyBind.subscribe(model.getChatAvailable(), chatAvailable -> {
            chatMessagesComponent.setVisible(chatAvailable);
            chatMessagesComponent.setManaged(chatAvailable);
            chatUnavailablePlaceholder.setVisible(!chatAvailable);
            chatUnavailablePlaceholder.setManaged(!chatAvailable);
        });
        chatUnavailableTitlePin = EasyBind.subscribe(model.getChatUnavailableTitle(), chatUnavailableTitle::setText);
        chatUnavailableDescriptionPin = EasyBind.subscribe(model.getChatUnavailableDescription(), chatUnavailableDescription::setText);
        chatWindowPin = EasyBind.subscribe(model.getChatWindow(), this::chatWindowChanged);
        // The min width which a layout computes cannot be observed, so it is read after each layout. The chat is not
        // a child of the page while it is detached.
        needsLayoutPin = EasyBind.subscribe(centerVBox.needsLayoutProperty(), needsLayout -> {
            if (!needsLayout) {
                UIThread.runOnNextRenderFrame(this::applyMinWidth);
            }
        });
        chatNeedsLayoutPin = EasyBind.subscribe(chatVBox.needsLayoutProperty(), needsLayout -> {
            if (!needsLayout) {
                UIThread.runOnNextRenderFrame(this::applyDetachedMinWidth);
            }
        });
    }

    @Override
    protected void onViewDetached() {
        muSigArbitrationTableView.dispose();
        noOpenCasesPin.unsubscribe();
        chatAvailablePin.unsubscribe();
        chatUnavailableTitlePin.unsubscribe();
        chatUnavailableDescriptionPin.unsubscribe();
        chatWindowPin.unsubscribe();
        needsLayoutPin.unsubscribe();
        needsLayoutPin = null;
        chatNeedsLayoutPin.unsubscribe();
        releaseChatWindow();
    }

    // For the selectors of the UI harness
    Node searchField() {
        return muSigArbitrationTableView.getSearchBox().getSearchField();
    }

    // For the selectors of the UI harness
    Switch showClosedCasesSwitch() {
        return muSigArbitrationTableView.getShowClosedCasesSwitch();
    }

    // The header of a case needs more width than a small window has. The tab view passes the width on to the page, whose
    // scroll bar stays at the bottom of the window; the one of this view is below the chat.
    private void applyMinWidth() {
        if (needsLayoutPin != null) {
            root.setMinWidth(centerVBox.minWidth(-1));
        }
    }

    private void applyDetachedMinWidth() {
        if (detachedChatWindow != null && arbitrationCaseHeader.getScene() == detachedChatWindow.getScene()) {
            DetachedWindowBounds.applyMinWidth(detachedChatWindow, arbitrationCaseHeader);
        }
    }

    private void showDetachedChatWindow() {
        if (detachedChatWindow != null) {
            detachedChatWindow.setIconified(false);
            detachedChatWindow.toFront();
            detachedChatWindow.requestFocus();
        }
    }

    private void releaseChatWindow() {
        if (detachedChatWindow != null) {
            detachedChatWindow.titleProperty().unbind();
            detachedChatWindow.setOnCloseRequest(null);
            detachedChatWindow.setScene(null);
            detachedChatWindow = null;
        }
    }

    private void chatWindowChanged(Stage chatWindow) {
        boolean isRestored = detachedChatWindow != null;
        releaseChatWindow();

        if (chatWindow == null) {
            centerVBox.getChildren().remove(detachedChatPlaceholder);
            if (!centerVBox.getChildren().contains(chatVBox)) {
                centerVBox.getChildren().add(chatVBox);
            }
            if (isRestored) {
                arbitrationCaseHeader.getMenu().requestFocus();
            }
        } else {
            detachedChatWindow = chatWindow;
            chatWindow.titleProperty().bind(model.getChatWindowTitle());
            ImageUtil.addAppIcons(chatWindow);
            chatWindow.initModality(Modality.NONE);

            // We open the window at the header position (need to be done before we remove the chatVBox)
            // TODO we could persist the position and size of the window and use it for next time opening...
            DetachedWindowBounds.apply(chatWindow, arbitrationCaseHeader);

            chatWindow.setOnCloseRequest(event -> {
                event.consume();
                chatWindow.titleProperty().unbind();
                controller.onCloseChatWindow();
                chatWindow.hide();
            });

            // With its scene from the start, the window never shows without the background of the chat. It stays
            // transparent until it has the chat, to avoid flicker.
            AnchorPane windowRoot = new AnchorPane();
            windowRoot.getStyleClass().add("bisq-popup");
            Scene scene = new Scene(windowRoot);
            CssConfig.addAllCss(scene);
            chatWindow.setScene(scene);
            chatWindow.setOpacity(0);
            chatWindow.show();

            centerVBox.getChildren().remove(chatVBox);
            centerVBox.getChildren().add(detachedChatPlaceholder);
            UIThread.runOnNextRenderFrame(() -> {
                // The chat can be restored, and the screen left, before this frame
                if (detachedChatWindow != chatWindow || model.getChatWindow().get() != chatWindow) {
                    return;
                }

                ScrollPane scrollPane = new ScrollPane(chatVBox);
                scrollPane.setFitToHeight(true);
                scrollPane.setFitToWidth(true);
                Layout.pinToAnchorPane(scrollPane, 0, 0, 0, 0);
                windowRoot.getChildren().add(scrollPane);
                // The skin of the scroll pane adds the header to the scene
                scrollPane.applyCss();
                arbitrationCaseHeader.getMenu().requestFocus();
                UIThread.runOnNextRenderFrame(() -> chatWindow.setOpacity(1));
            });
        }
    }
}
