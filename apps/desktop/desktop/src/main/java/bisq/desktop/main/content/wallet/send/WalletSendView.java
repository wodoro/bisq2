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

package bisq.desktop.main.content.wallet.send;

import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.common.view.View;
import bisq.desktop.components.containers.Spacer;
import bisq.desktop.components.controls.BisqIconButton;
import bisq.desktop.components.controls.BisqMenuItem;
import bisq.desktop.components.controls.BusyAnimation;
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.overlay.OverlayModel;
import bisq.i18n.Res;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.StringExpression;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.List;

@Slf4j
public class WalletSendView extends View<VBox, WalletSendModel, WalletSendController> {
    private final MaterialTextField address, amount;
    private final MaterialPasswordField password;
    private final Button sendButton, closeIconButton, closeButton;
    private final VBox formBox, fieldsBox, sentBox, sentTxIdsBox, sentOtherTxIdsBox, checkBox, checkTxIdsBox,
            checkOtherTxIdsBox;
    private final Label sentLabel, sentDescriptionLabel, checkHeadlineLabel, checkTextLabel, syncingLabel;
    private final ImageView checkWarningIcon, sentWarningIcon;
    private final BusyAnimation checkBusyAnimation;
    private final ScrollPane scrollPane;
    private final Button checkAgainButton, stopWaitingButton;
    private final HBox checkActionsBox;
    private final ListChangeListener<String> checkTxIdsListener = change -> updateCheckTxIds();
    private final ListChangeListener<String> checkOtherTxIdsListener = change -> updateCheckOtherTxIds();
    private final ListChangeListener<String> sentTxIdsListener = change -> updateSentTxIds();
    private final ListChangeListener<String> sentOtherTxIdsListener = change -> updateSentOtherTxIds();
    private Subscription sendInProgressPin, editablePin, checkTextPin, checkRunningPin, checkAgainRunningPin;

    public WalletSendView(WalletSendModel model, WalletSendController controller) {
        super(new VBox(30), model, controller);

        root.setPrefWidth(OverlayModel.WIDTH - 20);
        root.setPrefHeight(OverlayModel.HEIGHT - 20);
        root.setAlignment(Pos.TOP_LEFT);
        root.setPadding(new Insets(0, 0, 25, 0));

        closeIconButton = BisqIconButton.createIconButton("close");
        HBox closeButtonRow = new HBox(Spacer.fillHBox(), closeIconButton);
        closeButtonRow.setPadding(new Insets(15, 15, 0, 0));

        Label titleLabel = new Label(Res.get("wallet.send.header"));
        titleLabel.getStyleClass().add("bisq-text-headline-2");
        HBox headlineBox = new HBox(Spacer.fillHBox(), titleLabel, Spacer.fillHBox());

        address = new MaterialTextField(Res.get("wallet.send.address"), null, null);
        address.setValidator(model.getAddressValidator());
        amount = new MaterialTextField(Res.get("wallet.send.amount"), null, null);
        amount.setValidator(model.getAmountValidator());
        password = new MaterialPasswordField(Res.get("wallet.send.password"), null, null);

        // Where the check of the last send of unknown outcome stands. While it blocks, it takes the place of the fields.
        checkWarningIcon = ImageUtil.getImageViewById("warning-yellow");
        checkBusyAnimation = new BusyAnimation(false);
        // The size of the icon whose place it takes
        checkBusyAnimation.setPrefSize(22, 22);
        checkHeadlineLabel = new Label();
        checkHeadlineLabel.getStyleClass().addAll("bisq-text-1", "font-medium");
        checkTextLabel = new Label();
        checkTextLabel.getStyleClass().add("bisq-text-6");
        checkTextLabel.setWrapText(true);
        checkTextLabel.setMinHeight(Region.USE_PREF_SIZE);
        checkTxIdsBox = new VBox(5);
        checkOtherTxIdsBox = new VBox(5);
        checkAgainButton = new Button();
        checkAgainButton.getStyleClass().add("outlined-button");
        stopWaitingButton = new Button(Res.get("wallet.send.stopWaiting"));
        stopWaitingButton.getStyleClass().add("outlined-button");
        checkActionsBox = new HBox(10, checkAgainButton, stopWaitingButton);
        HBox checkHeadlineBox = new HBox(10, checkWarningIcon, checkBusyAnimation, checkHeadlineLabel);
        checkHeadlineBox.setAlignment(Pos.CENTER_LEFT);
        checkBox = new VBox(10, checkHeadlineBox, checkTextLabel, checkTxIdsBox, checkOtherTxIdsBox,
                checkActionsBox);

        fieldsBox = new VBox(address, amount, password);

        formBox = new VBox();
        formBox.setPadding(new Insets(0, 70, 0, 70));
        syncingLabel = new Label(Res.get("wallet.send.syncing"));
        syncingLabel.getStyleClass().addAll("normal-text", "bisq-text-yellow");
        syncingLabel.setWrapText(true);
        syncingLabel.setMinHeight(Region.USE_PREF_SIZE);
        VBox.setMargin(syncingLabel, new Insets(0, 0, 15, 0));
        formBox.getChildren().addAll(syncingLabel, checkBox, fieldsBox);

        sentLabel = new Label();
        sentLabel.getStyleClass().add("bisq-text-headline-2");
        sentLabel.setWrapText(true);
        sentDescriptionLabel = new Label();
        sentDescriptionLabel.getStyleClass().add("bisq-text-6");
        sentDescriptionLabel.setWrapText(true);
        sentDescriptionLabel.setMinHeight(Region.USE_PREF_SIZE);
        sentTxIdsBox = new VBox(5);
        sentOtherTxIdsBox = new VBox(5);
        sentWarningIcon = ImageUtil.getImageViewById("warning-yellow");
        HBox sentHeadlineBox = new HBox(10, sentWarningIcon, sentLabel);
        sentHeadlineBox.setAlignment(Pos.CENTER_LEFT);
        sentBox = new VBox(10, sentHeadlineBox, sentDescriptionLabel, sentTxIdsBox, sentOtherTxIdsBox);
        sentBox.setPadding(new Insets(0, 70, 0, 70));

        closeButton = new Button(Res.get("action.close"));
        sendButton = new Button(Res.get("wallet.send.sendBtc"));
        sendButton.setDefaultButton(true);
        HBox buttonsBox = new HBox(20, closeButton, sendButton);
        buttonsBox.setAlignment(Pos.CENTER);

        // The texts, the transactions and the validation errors can need more than the fixed height of the overlay
        scrollPane = new ScrollPane(new VBox(formBox, sentBox));
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scrollPane.setFocusTraversable(false);
        VBox.setVgrow(scrollPane, Priority.ALWAYS);

        root.getChildren().setAll(closeButtonRow, headlineBox, scrollPane, buttonsBox);
    }

    @Override
    protected void onViewAttached() {
        address.textProperty().bindBidirectional(model.getAddress());
        amount.textProperty().bindBidirectional(model.getAmount());
        password.textProperty().bindBidirectional(model.getPassword());
        password.visibleProperty().bind(model.getIsPasswordVisible());
        password.managedProperty().bind(model.getIsPasswordVisible());
        // A blocked send takes no input, and the check names the payment
        fieldsBox.visibleProperty().bind(model.getSendBlocked().not());
        fieldsBox.managedProperty().bind(fieldsBox.visibleProperty());
        // A settled check and the fields share the fixed height of the overlay
        BooleanBinding isCheckSettled = model.getCheckVisible().and(model.getSendBlocked().not());
        root.spacingProperty().bind(Bindings.when(isCheckSettled).then(15).otherwise(30));
        formBox.spacingProperty().bind(Bindings.when(isCheckSettled).then(10).otherwise(20));
        fieldsBox.spacingProperty().bind(Bindings.when(isCheckSettled).then(10).otherwise(20));
        sendButton.disableProperty().bind(model.getSendInProgress().or(model.getSendBlocked()));
        sentLabel.textProperty().bind(model.getSentHeadline());
        sentWarningIcon.visibleProperty().bind(model.getSentWarning());
        sentWarningIcon.managedProperty().bind(model.getSentWarning());
        sentDescriptionLabel.textProperty().bind(model.getSentDescription());
        sentDescriptionLabel.visibleProperty().bind(model.getSentDescription().isNotEmpty());
        sentDescriptionLabel.managedProperty().bind(sentDescriptionLabel.visibleProperty());
        checkBox.visibleProperty().bind(model.getCheckVisible());
        checkBox.managedProperty().bind(model.getCheckVisible());
        syncingLabel.visibleProperty().bind(model.getWalletSyncing());
        syncingLabel.managedProperty().bind(model.getWalletSyncing());
        checkHeadlineLabel.textProperty().bind(model.getCheckHeadline());
        checkTextLabel.textProperty().bind(model.getCheckText());
        // The view is kept, also while the screen is closed, so it can be scrolled below the start of a new text
        checkTextPin = EasyBind.subscribe(model.getCheckText(), text -> scrollPane.setVvalue(scrollPane.getVmin()));
        checkWarningIcon.visibleProperty().bind(model.getCheckWarning());
        checkWarningIcon.managedProperty().bind(model.getCheckWarning());
        checkRunningPin = EasyBind.subscribe(model.getCheckRunning(), running -> {
            if (running) {
                checkBusyAnimation.play();
            } else {
                checkBusyAnimation.stop();
            }
        });
        checkAgainButton.textProperty().bind(model.getCheckAgainText());
        // The headline and the text are labels which take no focus
        StringExpression checkDescription = Bindings.concat(model.getCheckHeadline(), ". ", model.getCheckText());
        checkAgainButton.accessibleHelpProperty().bind(checkDescription);
        stopWaitingButton.accessibleHelpProperty().bind(checkDescription);
        checkAgainButton.visibleProperty().bind(model.getCheckAgainVisible());
        checkAgainButton.managedProperty().bind(model.getCheckAgainVisible());
        stopWaitingButton.visibleProperty().bind(model.getStopWaitingVisible());
        stopWaitingButton.managedProperty().bind(model.getStopWaitingVisible());
        checkActionsBox.managedProperty().bind(model.getCheckAgainVisible().or(model.getStopWaitingVisible()));
        model.getCheckTxIds().addListener(checkTxIdsListener);
        updateCheckTxIds();
        model.getCheckOtherTxIds().addListener(checkOtherTxIdsListener);
        updateCheckOtherTxIds();
        model.getSentTxIds().addListener(sentTxIdsListener);
        updateSentTxIds();
        model.getSentOtherTxIds().addListener(sentOtherTxIdsListener);
        updateSentOtherTxIds();

        sendInProgressPin = EasyBind.subscribe(model.getSendInProgress(), inProgress ->
                sendButton.setText(Res.get(inProgress ? "wallet.send.sending" : "wallet.send.sendBtc")));
        // While a send runs or an earlier one blocks, the form shows what was sent and takes no input
        editablePin = EasyBind.subscribe(model.getSendInProgress().or(model.getSendBlocked()), locked -> {
            address.setEditable(!locked);
            amount.setEditable(!locked);
            password.setEditable(!locked);
        });
        // A disabled button loses the focus; the answer gives it back for the next key press
        checkAgainRunningPin = EasyBind.subscribe(model.getCheckAgainRunning(), running -> {
            boolean ended = checkAgainButton.isDisabled() && !running;
            checkAgainButton.setDisable(running);
            if (ended && model.getCheckAgainVisible().get()) {
                checkAgainButton.requestFocus();
            }
        });

        sendButton.setOnAction(e -> {
            boolean addressValid = address.validate();
            boolean amountValid = amount.validate();
            if (!addressValid || !amountValid) {
                // The fields with their errors are at the end, which can be below the visible part
                scrollPane.layout();
                scrollPane.setVvalue(scrollPane.getVmax());
            }
            controller.onSend();
        });
        checkAgainButton.setOnAction(e -> controller.onCheckAgain());
        stopWaitingButton.setOnAction(e -> controller.onStopWaiting());
        closeIconButton.setOnAction(e -> controller.onClose());
        closeButton.setOnAction(e -> controller.onClose());
    }

    @Override
    protected void onViewDetached() {
        address.textProperty().unbindBidirectional(model.getAddress());
        amount.textProperty().unbindBidirectional(model.getAmount());
        password.textProperty().unbindBidirectional(model.getPassword());
        password.visibleProperty().unbind();
        password.managedProperty().unbind();
        fieldsBox.visibleProperty().unbind();
        fieldsBox.managedProperty().unbind();
        root.spacingProperty().unbind();
        formBox.spacingProperty().unbind();
        fieldsBox.spacingProperty().unbind();
        sendButton.disableProperty().unbind();
        sentLabel.textProperty().unbind();
        sentWarningIcon.visibleProperty().unbind();
        sentWarningIcon.managedProperty().unbind();
        sentDescriptionLabel.textProperty().unbind();
        sentDescriptionLabel.visibleProperty().unbind();
        sentDescriptionLabel.managedProperty().unbind();
        checkBox.visibleProperty().unbind();
        checkBox.managedProperty().unbind();
        syncingLabel.visibleProperty().unbind();
        syncingLabel.managedProperty().unbind();
        checkHeadlineLabel.textProperty().unbind();
        checkTextLabel.textProperty().unbind();
        checkWarningIcon.visibleProperty().unbind();
        checkWarningIcon.managedProperty().unbind();
        checkAgainButton.textProperty().unbind();
        checkAgainButton.accessibleHelpProperty().unbind();
        checkAgainButton.visibleProperty().unbind();
        checkAgainButton.managedProperty().unbind();
        stopWaitingButton.accessibleHelpProperty().unbind();
        stopWaitingButton.visibleProperty().unbind();
        stopWaitingButton.managedProperty().unbind();
        checkActionsBox.managedProperty().unbind();
        model.getCheckTxIds().removeListener(checkTxIdsListener);
        checkTxIdsBox.getChildren().clear();
        model.getCheckOtherTxIds().removeListener(checkOtherTxIdsListener);
        checkOtherTxIdsBox.getChildren().clear();
        model.getSentTxIds().removeListener(sentTxIdsListener);
        sentTxIdsBox.getChildren().clear();
        model.getSentOtherTxIds().removeListener(sentOtherTxIdsListener);
        sentOtherTxIdsBox.getChildren().clear();

        sendInProgressPin.unsubscribe();
        editablePin.unsubscribe();
        checkTextPin.unsubscribe();
        checkRunningPin.unsubscribe();
        checkAgainRunningPin.unsubscribe();

        sendButton.setOnAction(null);
        checkAgainButton.setOnAction(null);
        stopWaitingButton.setOnAction(null);
        closeIconButton.setOnAction(null);
        closeButton.setOnAction(null);

        address.resetValidation();
        amount.resetValidation();
    }

    private void updateCheckTxIds() {
        setTxIds(checkTxIdsBox, model.getCheckTxIds());
    }

    private void updateCheckOtherTxIds() {
        setOtherTxIds(checkOtherTxIdsBox, model.getCheckOtherTxIds());
    }

    private void updateSentOtherTxIds() {
        setOtherTxIds(sentOtherTxIdsBox, model.getSentOtherTxIds());
    }

    private void updateSentTxIds() {
        setTxIds(sentTxIdsBox, model.getSentTxIds());
        boolean sent = !model.getSentTxIds().isEmpty();
        formBox.setVisible(!sent);
        formBox.setManaged(!sent);
        sendButton.setVisible(!sent);
        sendButton.setManaged(!sent);
        sentBox.setVisible(sent);
        sentBox.setManaged(sent);
    }

    private void setTxIds(VBox box, List<String> txIds) {
        Label descriptionLabel = new Label(Res.get(txIds.size() > 1 ? "wallet.send.txIds" : "wallet.send.txId"));
        descriptionLabel.getStyleClass().add("bisq-text-3");
        box.getChildren().setAll(descriptionLabel);
        box.getChildren().addAll(txIds.stream().map(this::createTxIdRow).toList());
        box.setVisible(!txIds.isEmpty());
        box.setManaged(!txIds.isEmpty());
    }

    private void setOtherTxIds(VBox box, List<String> txIds) {
        setTxIds(box, txIds);
        WalletSendCheckTexts.otherTxIdsText(txIds).ifPresent(text -> {
            Label label = new Label(text);
            label.getStyleClass().add("bisq-text-6");
            label.setWrapText(true);
            label.setMinHeight(Region.USE_PREF_SIZE);
            box.getChildren().set(0, label);
        });
    }

    private HBox createTxIdRow(String txId) {
        Label label = new Label(txId);
        label.getStyleClass().add("bisq-text-1");
        BisqMenuItem copyButton = new BisqMenuItem("copy-green", "copy-white");
        copyButton.setTooltip(Res.get("wallet.send.copyTxId"));
        copyButton.setAccessibleText(Res.get("wallet.send.copyTxId") + " " + txId);
        copyButton.setOnAction(e -> controller.onCopyTxId(txId));
        HBox row = new HBox(10, label, copyButton);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    TextInputControl addressInput() {
        return address.getTextInputControl();
    }

    TextInputControl amountInput() {
        return amount.getTextInputControl();
    }

    TextInputControl passwordInput() {
        return password.getTextInputControl();
    }

    Button sendAction() {
        return sendButton;
    }

    Button closeAction() {
        return closeButton;
    }

    Button checkAgainAction() {
        return checkAgainButton;
    }

    Button stopWaitingAction() {
        return stopWaitingButton;
    }

    Label syncingInfo() {
        return syncingLabel;
    }

    Label checkStatus() {
        return checkTextLabel;
    }

    ScrollPane content() {
        return scrollPane;
    }

    BusyAnimation checkProgress() {
        return checkBusyAnimation;
    }

    VBox checkTransactions() {
        return checkTxIdsBox;
    }

    VBox checkOtherTransactions() {
        return checkOtherTxIdsBox;
    }

    VBox sentOtherTransactions() {
        return sentOtherTxIdsBox;
    }

    ImageView sentWarning() {
        return sentWarningIcon;
    }
}
