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

package bisq.desktop.main.content.authorized_role.mediator.mu_sig;

import bisq.common.data.Triple;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.authorized_role.DisputeCaseConfirmation;
import bisq.desktop.main.content.authorized_role.DisputeCaseHeaderRow;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.close.MuSigMediationCaseCloseController;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.details.MuSigMediationCaseDetailsController;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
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

public class MuSigMediationCaseHeader {
    private final Controller controller;

    public MuSigMediationCaseHeader(ServiceProvider serviceProvider,
                                    Runnable onCloseHandler,
                                    Runnable onReOpenHandler,
                                    Runnable onToggleChatWindowHandler) {
        controller = new Controller(serviceProvider, onCloseHandler, onReOpenHandler, onToggleChatWindowHandler);
    }

    public DisputeCaseHeaderRow getRoot() {
        return controller.view.getRoot();
    }

    // For the selectors of the UI harness
    View view() {
        return controller.view;
    }

    public void setMediationCaseListItem(MuSigMediationCaseListItem item) {
        controller.setMediationCaseListItem(item);
    }

    public void setChatWindowDetached(boolean isDetached) {
        controller.setChatWindowDetached(isDetached);
    }

    @Slf4j
    private static class Controller implements bisq.desktop.common.view.Controller {
        @Getter
        private final View view;
        private final Model model;
        private final MuSigMediatorService muSigMediatorService;
        private final Runnable onCloseHandler;
        private final Runnable onReOpenHandler;
        private final Runnable onToggleChatWindowHandler;
        private Subscription mediationCaseListItemPin;
        private Pin mediationCaseStatePin;
        private Pin mediatorHasLeftChatPin;

        private Controller(ServiceProvider serviceProvider,
                           Runnable onCloseHandler,
                           Runnable onReOpenHandler,
                           Runnable onToggleChatWindowHandler) {
            this.onCloseHandler = onCloseHandler;
            this.onReOpenHandler = onReOpenHandler;
            this.onToggleChatWindowHandler = onToggleChatWindowHandler;
            muSigMediatorService = serviceProvider.getSupportService().getMuSigMediatorService();

            model = new Model();
            view = new View(model, this);
        }

        private void setMediationCaseListItem(MuSigMediationCaseListItem item) {
            model.getMediationCaseListItem().set(item);
        }

        private void setChatWindowDetached(boolean isDetached) {
            model.getIsChatWindowDetached().set(isDetached);
        }

        @Override
        public void onActivate() {
            mediationCaseListItemPin = EasyBind.subscribe(model.getMediationCaseListItem(), item -> {
                if (mediationCaseStatePin != null) {
                    mediationCaseStatePin.unbind();
                    mediationCaseStatePin = null;
                }
                if (mediatorHasLeftChatPin != null) {
                    mediatorHasLeftChatPin.unbind();
                    mediatorHasLeftChatPin = null;
                }

                if (item == null) {
                    model.getIsClosedCase().set(false);
                    model.getShowLeaveItem().set(false);
                    return;
                }

                mediationCaseStatePin = item.getMuSigMediationCase().mediationCaseStateObservable().addObserver(state -> {
                    model.getIsClosedCase().set(state == MediationCaseState.CLOSED);
                    model.getShowLeaveItem().set(state == MediationCaseState.CLOSED && !item.getMuSigMediationCase().hasMediatorLeftChat());
                });
                mediatorHasLeftChatPin = item.getMuSigMediationCase().mediatorHasLeftChatObservable().addObserver(
                        mediatorHasLeftChat -> {
                            model.getShowLeaveItem().set(model.getIsClosedCase().get() && !mediatorHasLeftChat);
                        });
            });
        }

        @Override
        public void onDeactivate() {
            mediationCaseListItemPin.unsubscribe();
            if (mediationCaseStatePin != null) {
                mediationCaseStatePin.unbind();
                mediationCaseStatePin = null;
            }
            if (mediatorHasLeftChatPin != null) {
                mediatorHasLeftChatPin.unbind();
                mediatorHasLeftChatPin = null;
            }
        }

        void onToggleOpenClose() {
            if (model.getIsClosedCase().get()) {
                onReOpenCase();
            } else {
                // Opens the close form; its close button asks for the confirmation (DisputeCaseCloseConfirmation)
                doClose();
            }
        }

        private void onReOpenCase() {
            MuSigMediationCaseListItem listItem = model.getMediationCaseListItem().get();
            if (listItem == null) {
                return;
            }
            new DisputeCaseConfirmation("authorizedRole.mediator.reOpen.confirmation.headline",
                    listItem.getCaseId(),
                    Res.get("authorizedRole.mediator.reOpen.confirmation"),
                    Res.get("authorizedRole.mediator.reOpen"),
                    () -> doReOpen(listItem))
                    .show();
        }

        void onLeaveChannel() {
            MuSigMediationCaseListItem listItem = model.getMediationCaseListItem().get();
            if (listItem == null) {
                return;
            }
            new DisputeCaseConfirmation("authorizedRole.disputeActor.leave.confirmation.headline",
                    listItem.getCaseId(),
                    Res.get("authorizedRole.mediator.leave.confirmation"),
                    Res.get("authorizedRole.disputeActor.leave"),
                    () -> doLeave(listItem))
                    .useRedAction()
                    .show();
        }

        void onRemoveCase() {
            MuSigMediationCaseListItem listItem = model.getMediationCaseListItem().get();
            if (listItem == null) {
                return;
            }
            new DisputeCaseConfirmation("authorizedRole.mediator.remove.confirmation.headline",
                    listItem.getCaseId(),
                    Res.get("authorizedRole.mediator.remove.confirmation"),
                    Res.get("authorizedRole.disputeActor.remove"),
                    () -> doRemoveCase(listItem))
                    .useRedAction()
                    .show();
        }

        void onToggleChatWindow() {
            onToggleChatWindowHandler.run();
        }

        void onShowDetails() {
            MuSigMediationCaseListItem item = model.getMediationCaseListItem().get();
            if (item != null) {
                Navigation.navigateTo(NavigationTarget.MU_SIG_MEDIATION_CASE_DETAILS,
                        new MuSigMediationCaseDetailsController.InitData(item));
            }
        }

        // The confirmation is not modal, so the selection and the case can change while it shows
        private void doRemoveCase(MuSigMediationCaseListItem listItem) {
            runForClosedCase(listItem,
                    () -> muSigMediatorService.removeMediationCase(listItem.getMuSigMediationCase()),
                    "authorizedRole.disputeActor.remove.refused");
        }

        private void doLeave(MuSigMediationCaseListItem listItem) {
            runForClosedCase(listItem,
                    () -> muSigMediatorService.leaveChat(listItem.getMuSigMediationCase()),
                    "authorizedRole.disputeActor.leave.refused");
        }

        private void runForClosedCase(MuSigMediationCaseListItem listItem, Runnable action, String refusedKey) {
            MuSigMediationCase muSigMediationCase = listItem.getMuSigMediationCase();
            if (muSigMediatorService.getMediationCases().stream().noneMatch(item -> item == muSigMediationCase)) {
                tellRefused("authorizedRole.disputeActor.removed", listItem);
            } else if (muSigMediationCase.getMediationCaseState() != MediationCaseState.CLOSED) {
                tellRefused(refusedKey, listItem);
            } else {
                action.run();
            }
        }

        private static void tellRefused(String key, MuSigMediationCaseListItem listItem) {
            new Popup().warning(Res.get(key, listItem.getShortTradeId())).show();
        }

        private void doClose() {
            MuSigMediationCaseListItem listItem = model.getMediationCaseListItem().get();
            if (listItem != null) {
                Navigation.navigateTo(NavigationTarget.MU_SIG_MEDIATION_CASE_CLOSE,
                        new MuSigMediationCaseCloseController.InitData(listItem, onCloseHandler));
            }
        }

        private void doReOpen(MuSigMediationCaseListItem listItem) {
            runForClosedCase(listItem,
                    () -> {
                        muSigMediatorService.reOpenMediationCase(listItem.getMuSigMediationCase());
                        onReOpenHandler.run();
                    },
                    "authorizedRole.mediator.reOpen.refused");
        }
    }

    @Slf4j
    @Getter
    private static class Model implements bisq.desktop.common.view.Model {
        private final ObjectProperty<MuSigMediationCaseListItem> mediationCaseListItem = new SimpleObjectProperty<>();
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
        private final Button openCloseButton, detailsButton;
        private final DisputeCaseMenu menu;
        private Subscription mediationCaseListItemPin, isClosedCasePin, showLeaveItemPin,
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

            openCloseButton = root.getMainButton();
            detailsButton = root.getDetailsButton();
            menu = root.getMenu();

            HBox.setMargin(directionalTitle, new Insets(10, 0, 0, 0));
            root.addFirst(maker.getThird(), directionalTitle, taker.getThird(), tradeId.getThird());
        }

        @Override
        protected void onViewAttached() {
            mediationCaseListItemPin = EasyBind.subscribe(model.getMediationCaseListItem(), item -> {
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
                    makerProfileDisplay.getTooltip().setText(Res.get("authorizedRole.mediator.hasRequested",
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
                    takerProfileDisplay.getTooltip().setText(Res.get("authorizedRole.mediator.hasRequested",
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
                        openCloseButton.setText(isClosedCase ?
                                Res.get("authorizedRole.mediator.reOpen") :
                                Res.get("authorizedRole.disputeActor.close"));
                    });
            showLeaveItemPin = EasyBind.subscribe(model.getShowLeaveItem(), menu.getLeaveItem()::setVisible);
            isChatWindowDetachedPin = EasyBind.subscribe(model.getIsChatWindowDetached(), menu::setChatWindowDetached);
            openCloseButton.setOnAction(e -> controller.onToggleOpenClose());
            menu.getToggleChatWindowItem().setOnAction(e -> controller.onToggleChatWindow());
            menu.getLeaveItem().setOnAction(e -> controller.onLeaveChannel());
            menu.getRemoveItem().setOnAction(e -> controller.onRemoveCase());
            menu.getDetailsItem().setOnAction(e -> controller.onShowDetails());
            detailsButton.setOnAction(e -> controller.onShowDetails());
        }

        @Override
        protected void onViewDetached() {
            mediationCaseListItemPin.unsubscribe();
            isClosedCasePin.unsubscribe();
            showLeaveItemPin.unsubscribe();
            isChatWindowDetachedPin.unsubscribe();
            openCloseButton.setOnAction(null);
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
            return openCloseButton;
        }

        Button detailsButton() {
            return detailsButton;
        }

        DisputeCaseMenu menu() {
            return menu;
        }
    }
}
