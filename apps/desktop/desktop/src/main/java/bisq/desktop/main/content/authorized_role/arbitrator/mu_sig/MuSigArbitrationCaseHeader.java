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

import bisq.common.data.Triple;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.authorized_role.DisputeCaseConfirmation;
import bisq.desktop.main.content.authorized_role.DisputeCaseHeaderRow;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.close.MuSigArbitrationCaseCloseController;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.details.MuSigArbitrationCaseDetailsController;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitratorService;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;

public class MuSigArbitrationCaseHeader {
    private final Controller controller;

    public MuSigArbitrationCaseHeader(ServiceProvider serviceProvider,
                                      Runnable onCloseHandler,
                                      Runnable onToggleChatWindowHandler) {
        controller = new Controller(serviceProvider, onCloseHandler, onToggleChatWindowHandler);
    }

    public DisputeCaseHeaderRow getRoot() {
        return controller.view.getRoot();
    }

    // For the selectors of the UI harness
    View view() {
        return controller.view;
    }

    public void setArbitrationCaseListItem(MuSigArbitrationCaseListItem item) {
        controller.setArbitrationCaseListItem(item);
    }

    public void setChatWindowDetached(boolean isDetached) {
        controller.setChatWindowDetached(isDetached);
    }

    @Slf4j
    private static class Controller implements bisq.desktop.common.view.Controller {
        @Getter
        private final View view;
        private final Model model;
        private final MuSigArbitratorService muSigArbitratorService;
        private final Runnable onCloseHandler;
        private final Runnable onToggleChatWindowHandler;
        private Subscription arbitrationCaseListItemPin;
        private Pin arbitrationCaseStatePin;
        private Pin arbitratorHasLeftChatPin;

        private Controller(ServiceProvider serviceProvider,
                           Runnable onCloseHandler,
                           Runnable onToggleChatWindowHandler) {
            this.onCloseHandler = onCloseHandler;
            this.onToggleChatWindowHandler = onToggleChatWindowHandler;
            muSigArbitratorService = serviceProvider.getSupportService().getMuSigArbitratorService();

            model = new Model();
            view = new View(model, this);
        }

        private void setArbitrationCaseListItem(MuSigArbitrationCaseListItem item) {
            model.getArbitrationCaseListItem().set(item);
        }

        private void setChatWindowDetached(boolean isDetached) {
            model.getIsChatWindowDetached().set(isDetached);
        }

        @Override
        public void onActivate() {
            arbitrationCaseListItemPin = EasyBind.subscribe(model.getArbitrationCaseListItem(), item -> {
                if (arbitrationCaseStatePin != null) {
                    arbitrationCaseStatePin.unbind();
                    arbitrationCaseStatePin = null;
                }
                if (arbitratorHasLeftChatPin != null) {
                    arbitratorHasLeftChatPin.unbind();
                    arbitratorHasLeftChatPin = null;
                }

                if (item == null) {
                    model.getIsClosedCase().set(false);
                    model.getShowLeaveItem().set(false);
                    return;
                }

                arbitrationCaseStatePin = item.getMuSigArbitrationCase().arbitrationCaseStateObservable().addObserver(state -> {
                    model.getIsClosedCase().set(state == ArbitrationCaseState.CLOSED);
                    model.getShowLeaveItem().set(state == ArbitrationCaseState.CLOSED && !item.getMuSigArbitrationCase().hasArbitratorLeftChat());
                });
                arbitratorHasLeftChatPin = item.getMuSigArbitrationCase().arbitratorHasLeftChatObservable().addObserver(
                        arbitratorHasLeftChat -> {
                            model.getShowLeaveItem().set(model.getIsClosedCase().get() && !arbitratorHasLeftChat);
                        });
            });
        }

        @Override
        public void onDeactivate() {
            arbitrationCaseListItemPin.unsubscribe();
            if (arbitrationCaseStatePin != null) {
                arbitrationCaseStatePin.unbind();
                arbitrationCaseStatePin = null;
            }
            if (arbitratorHasLeftChatPin != null) {
                arbitratorHasLeftChatPin.unbind();
                arbitratorHasLeftChatPin = null;
            }
        }

        // Opens the close form; its close button asks for the confirmation (DisputeCaseCloseConfirmation)
        void onCloseCase() {
            doClose();
        }

        void onLeaveChannel() {
            MuSigArbitrationCaseListItem listItem = model.getArbitrationCaseListItem().get();
            if (listItem == null) {
                return;
            }
            new DisputeCaseConfirmation("authorizedRole.disputeActor.leave.confirmation.headline",
                    listItem.getCaseId(),
                    Res.get("authorizedRole.arbitrator.leave.confirmation"),
                    Res.get("authorizedRole.disputeActor.leave"),
                    () -> doLeave(listItem))
                    .useRedAction()
                    .show();
        }

        void onRemoveCase() {
            MuSigArbitrationCaseListItem listItem = model.getArbitrationCaseListItem().get();
            if (listItem == null) {
                return;
            }
            new DisputeCaseConfirmation("authorizedRole.arbitrator.remove.confirmation.headline",
                    listItem.getCaseId(),
                    Res.get("authorizedRole.arbitrator.remove.confirmation"),
                    Res.get("authorizedRole.disputeActor.remove"),
                    () -> doRemoveCase(listItem))
                    .useRedAction()
                    .show();
        }

        void onToggleChatWindow() {
            onToggleChatWindowHandler.run();
        }

        void onShowDetails() {
            MuSigArbitrationCaseListItem item = model.getArbitrationCaseListItem().get();
            if (item != null) {
                Navigation.navigateTo(NavigationTarget.MU_SIG_ARBITRATION_CASE_DETAILS,
                        new MuSigArbitrationCaseDetailsController.InitData(item));
            }
        }

        // The confirmation is not modal, so the selection and the case can change while it shows
        private void doRemoveCase(MuSigArbitrationCaseListItem listItem) {
            runForClosedCase(listItem,
                    () -> muSigArbitratorService.removeArbitrationCase(listItem.getMuSigArbitrationCase()),
                    "authorizedRole.disputeActor.remove.refused");
        }

        private void doLeave(MuSigArbitrationCaseListItem listItem) {
            runForClosedCase(listItem,
                    () -> muSigArbitratorService.leaveChat(listItem.getMuSigArbitrationCase()),
                    "authorizedRole.disputeActor.leave.refused");
        }

        private void runForClosedCase(MuSigArbitrationCaseListItem listItem, Runnable action, String refusedKey) {
            MuSigArbitrationCase muSigArbitrationCase = listItem.getMuSigArbitrationCase();
            if (muSigArbitratorService.getArbitrationCases().stream().noneMatch(item -> item == muSigArbitrationCase)) {
                tellRefused("authorizedRole.disputeActor.removed", listItem);
            } else if (muSigArbitrationCase.getArbitrationCaseState() != ArbitrationCaseState.CLOSED) {
                tellRefused(refusedKey, listItem);
            } else {
                action.run();
            }
        }

        private static void tellRefused(String key, MuSigArbitrationCaseListItem listItem) {
            new Popup().warning(Res.get(key, listItem.getShortTradeId())).show();
        }

        private void doClose() {
            MuSigArbitrationCaseListItem listItem = model.getArbitrationCaseListItem().get();
            if (listItem != null) {
                Navigation.navigateTo(NavigationTarget.MU_SIG_ARBITRATION_CASE_CLOSE,
                        new MuSigArbitrationCaseCloseController.InitData(listItem, onCloseHandler));
            }
        }
    }

    @Slf4j
    @Getter
    private static class Model implements bisq.desktop.common.view.Model {
        private final ObjectProperty<MuSigArbitrationCaseListItem> arbitrationCaseListItem = new SimpleObjectProperty<>();
        private final BooleanProperty isClosedCase = new SimpleBooleanProperty();
        private final BooleanProperty showLeaveItem = new SimpleBooleanProperty();
        private final BooleanProperty isChatWindowDetached = new SimpleBooleanProperty();
    }

    @Slf4j
    static class View extends bisq.desktop.common.view.View<DisputeCaseHeaderRow, Model, Controller> {
        private final static double HEIGHT = 61;

        private final Triple<Label, Text, VBox> tradeId;
        private final UserProfileDisplay makerProfileDisplay, takerProfileDisplay;
        private final Label directionalTitle;
        private final Button closeButton, detailsButton;
        private final DisputeCaseMenu menu;
        private Subscription arbitrationCaseListItemPin, isClosedCasePin, showLeaveItemPin,
                isChatWindowDetachedPin;

        private View(Model model, Controller controller) {
            super(new DisputeCaseHeaderRow(), model, controller);

            root.setMinHeight(HEIGHT);
            root.setMaxHeight(HEIGHT);
            root.setAlignment(Pos.CENTER_LEFT);
            root.getStyleClass().addAll("chat-container-header", "dispute-case-header");

            tradeId = getElements(Res.get("bisqEasy.tradeState.header.tradeId"));

            Triple<Label, UserProfileDisplay, VBox> maker = getUserProfileElements(Res.get("authorizedRole.disputeActor.table.maker"));
            makerProfileDisplay = maker.getSecond();

            Triple<Label, UserProfileDisplay, VBox> taker = getUserProfileElements(Res.get("authorizedRole.disputeActor.table.taker"));
            takerProfileDisplay = taker.getSecond();

            directionalTitle = new Label();
            directionalTitle.setAlignment(Pos.CENTER);
            directionalTitle.setMinWidth(Region.USE_PREF_SIZE);

            closeButton = root.getMainButton();
            detailsButton = root.getDetailsButton();
            menu = root.getMenu();

            HBox.setMargin(directionalTitle, new Insets(10, 0, 0, 0));
            root.addFirst(maker.getThird(), directionalTitle, taker.getThird(), tradeId.getThird());
        }

        @Override
        protected void onViewAttached() {
            arbitrationCaseListItemPin = EasyBind.subscribe(model.getArbitrationCaseListItem(), item -> {
                root.setCaseActionsDisabled(item == null);
                if (item != null) {
                    makerProfileDisplay.setVisible(true);
                    makerProfileDisplay.setManaged(true);
                    takerProfileDisplay.setVisible(true);
                    takerProfileDisplay.setManaged(true);
                    makerProfileDisplay.getStyleClass().remove("mediator-header-requester");
                    takerProfileDisplay.getStyleClass().remove("mediator-header-requester");
                    makerProfileDisplay.setUserProfile(item.getMaker().getUserProfile());
                    makerProfileDisplay.setReputationScore(item.getMaker().getReputationScore());
                    boolean isMakerRequester = item.isMakerRequester();
                    if (isMakerRequester) {
                        makerProfileDisplay.getStyleClass().add("mediator-header-requester");
                    }
                    makerProfileDisplay.getTooltip().setText(Res.get("authorizedRole.arbitrator.hasRequested",
                            makerProfileDisplay.getTooltipText(),
                            isMakerRequester ? Res.get("confirmation.yes") : Res.get("confirmation.no")
                    ));
                    makerProfileDisplay.setAccessibleText(Res.get("authorizedRole.disputeActor.table.maker") + ": " +
                            makerProfileDisplay.getTooltip().getText());

                    directionalTitle.setText(item.getDirectionalTitle());

                    takerProfileDisplay.setUserProfile(item.getTaker().getUserProfile());
                    takerProfileDisplay.setReputationScore(item.getTaker().getReputationScore());
                    if (!isMakerRequester) {
                        takerProfileDisplay.getStyleClass().add("mediator-header-requester");
                    }
                    takerProfileDisplay.getTooltip().setText(Res.get("authorizedRole.arbitrator.hasRequested",
                            takerProfileDisplay.getTooltipText(),
                            !isMakerRequester ? Res.get("confirmation.yes") : Res.get("confirmation.no")
                    ));
                    takerProfileDisplay.setAccessibleText(Res.get("authorizedRole.disputeActor.table.taker") + ": " +
                            takerProfileDisplay.getTooltip().getText());

                    tradeId.getSecond().setText(item.getShortTradeId());
                    menu.setShortTradeId(item.getShortTradeId());
                } else {
                    makerProfileDisplay.setVisible(false);
                    makerProfileDisplay.setManaged(false);
                    takerProfileDisplay.setVisible(false);
                    takerProfileDisplay.setManaged(false);
                    directionalTitle.setText(null);
                    tradeId.getSecond().setText(null);
                    menu.setShortTradeId(null);
                }
            });

            isClosedCasePin = EasyBind.subscribe(model.getIsClosedCase(),
                    isClosedCase -> {
                        menu.getRemoveItem().setVisible(isClosedCase);
                        closeButton.setVisible(!isClosedCase);
                        closeButton.setManaged(!isClosedCase);
                    });
            showLeaveItemPin = EasyBind.subscribe(model.getShowLeaveItem(), menu.getLeaveItem()::setVisible);
            isChatWindowDetachedPin = EasyBind.subscribe(model.getIsChatWindowDetached(), menu::setChatWindowDetached);
            closeButton.setOnAction(e -> controller.onCloseCase());
            menu.getToggleChatWindowItem().setOnAction(e -> controller.onToggleChatWindow());
            menu.getLeaveItem().setOnAction(e -> controller.onLeaveChannel());
            menu.getRemoveItem().setOnAction(e -> controller.onRemoveCase());
            menu.getDetailsItem().setOnAction(e -> controller.onShowDetails());
            detailsButton.setOnAction(e -> controller.onShowDetails());
        }

        @Override
        protected void onViewDetached() {
            arbitrationCaseListItemPin.unsubscribe();
            isClosedCasePin.unsubscribe();
            showLeaveItemPin.unsubscribe();
            isChatWindowDetachedPin.unsubscribe();
            closeButton.setOnAction(null);
            menu.getToggleChatWindowItem().setOnAction(null);
            menu.getLeaveItem().setOnAction(null);
            menu.getRemoveItem().setOnAction(null);
            menu.getDetailsItem().setOnAction(null);
            detailsButton.setOnAction(null);

            makerProfileDisplay.dispose();
            takerProfileDisplay.dispose();
        }

        private Triple<Label, UserProfileDisplay, VBox> getUserProfileElements(@Nullable String description) {
            Label descriptionLabel = description == null ? new Label() : new Label(description.toUpperCase());
            descriptionLabel.getStyleClass().add("bisq-easy-open-trades-header-description");
            UserProfileDisplay userProfileDisplay = new UserProfileDisplay(25);
            // The profile icon and the reputation stars
            userProfileDisplay.setMinWidth(96);
            userProfileDisplay.setPrefWidth(200);
            userProfileDisplay.showTooltipOnName();
            return new Triple<>(descriptionLabel, userProfileDisplay, getDescriptionAndValueBox(descriptionLabel, userProfileDisplay));
        }

        // The value has its full width, the description gives way
        private Triple<Label, Text, VBox> getElements(String description) {
            Label descriptionLabel = new Label(description.toUpperCase());
            descriptionLabel.setMinWidth(0);
            descriptionLabel.setTooltip(new BisqTooltip(description));
            descriptionLabel.getStyleClass().add("bisq-easy-open-trades-header-description");
            Text valueLabel = new Text();
            valueLabel.getStyleClass().add("bisq-easy-open-trades-header-value");
            // The value has a larger font than the names of the traders, and is on their line
            VBox.setMargin(valueLabel, new Insets(-4, 0, 0, 0));
            return new Triple<>(descriptionLabel, valueLabel, getDescriptionAndValueBox(descriptionLabel, valueLabel));
        }

        private static VBox getDescriptionAndValueBox(Label descriptionLabel, Node value) {
            VBox vBox = new VBox(2, descriptionLabel, value);
            vBox.setAlignment(Pos.TOP_LEFT);
            vBox.setPadding(new Insets(7, 0, 0, 0));
            return vBox;
        }

        Button closeButton() {
            return closeButton;
        }

        Button detailsButton() {
            return detailsButton;
        }

        DisputeCaseMenu menu() {
            return menu;
        }
    }
}
