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

package bisq.desktop.main.content.wallet.settings;

import bisq.desktop.common.view.View;
import bisq.desktop.components.controls.BusyAnimation;
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.validator.RegexValidator;
import bisq.desktop.components.controls.validator.TextMinMaxLengthValidator;
import bisq.i18n.Res;
import bisq.wallet.WalletPasswordValidation;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

@Slf4j
public class WalletSettingsView extends View<VBox, WalletSettingsModel, WalletSettingsController> {
    private final Label seedBackupStatusLabel;
    private final MaterialPasswordField passwordField;
    private final Button showSeedWordsButton, verifyButton, cancelButton;
    private final VBox startBox, passwordBox;
    private final StackPane stepContainer;
    private final Node showWordsStep, verifyStep;
    private final MaterialPasswordField currentPasswordField, newPasswordField, confirmPasswordField;
    private final Button changePasswordButton;
    private final Label passwordNotVerifiedLabel, passwordFormHintLabel, passwordStatusLabel, passwordWaitForSyncLabel;
    private final HBox passwordRunningBox;
    // Runs only while a change runs and the view is attached
    private final BusyAnimation passwordBusyAnimation;
    private Subscription seedBackupVerifiedPin, seedBackupStepPin, passwordChangeRunningPin;

    // The two steps are the views of the setup wizard's backup and verify steps, which the backup reuses
    public WalletSettingsView(WalletSettingsModel model,
                              WalletSettingsController controller,
                              Node showWordsStep,
                              Node verifyStep) {
        super(new VBox(20), model, controller);
        this.showWordsStep = showWordsStep;
        this.verifyStep = verifyStep;
        root.setPadding(new Insets(0, 40, 40, 40));

        Label headline = new Label(Res.get("wallet.settings.seedBackup.headline"));
        headline.getStyleClass().add("large-thin-headline");

        seedBackupStatusLabel = new Label();
        seedBackupStatusLabel.setWrapText(true);
        seedBackupStatusLabel.getStyleClass().add("bisq-text-3");
        Label seedBackupScopeLabel = new Label(Res.get("wallet.settings.seedBackup.scope"));
        seedBackupScopeLabel.setWrapText(true);
        seedBackupScopeLabel.getStyleClass().add("bisq-text-3");

        passwordField = new MaterialPasswordField(Res.get("wallet.locked.password"));
        passwordField.setMaxWidth(400);
        showSeedWordsButton = new Button(Res.get("wallet.settings.seedBackup.showSeedWords"));
        startBox = new VBox(20, passwordField, showSeedWordsButton);

        // The steps of the wizard look up the owner of their popups two levels above their own root
        stepContainer = new StackPane();
        stepContainer.setAlignment(Pos.TOP_CENTER);

        verifyButton = new Button(Res.get("wallet.backupSeeds.button.verify"));
        cancelButton = new Button(Res.get("action.cancel"));
        cancelButton.getStyleClass().add("outlined-button");
        HBox buttons = new HBox(10, cancelButton, verifyButton);
        buttons.setAlignment(Pos.CENTER);

        VBox seedBackupBox = new VBox(20, headline, seedBackupStatusLabel, seedBackupScopeLabel, startBox, stepContainer, buttons);
        seedBackupBox.getStyleClass().add("bisq-common-bg");
        seedBackupBox.setPadding(new Insets(30));

        Label passwordHeadline = new Label(Res.get("wallet.settings.password.headline"));
        passwordHeadline.getStyleClass().add("large-thin-headline");
        Label passwordIntroLabel = wrappedLabel(Res.get("wallet.settings.password.intro"));
        Label passwordOpenTradeLabel = wrappedLabel(Res.get("wallet.settings.password.openTrade"));
        passwordOpenTradeLabel.getStyleClass().add("bisq-text-6");
        passwordNotVerifiedLabel = wrappedLabel(Res.get("wallet.settings.password.notVerified"));
        passwordNotVerifiedLabel.getStyleClass().add("bisq-text-yellow");
        currentPasswordField = passwordField("wallet.settings.password.current");
        newPasswordField = passwordField("wallet.settings.password.new", Res.get("wallet.protectWallet.password.rules"));
        newPasswordField.setValidators(new TextMinMaxLengthValidator(WalletPasswordValidation.MIN_LENGTH,
                        WalletPasswordValidation.MAX_LENGTH),
                new RegexValidator(new WalletPasswordValidation()));
        confirmPasswordField = passwordField("wallet.settings.password.confirm");
        passwordFormHintLabel = wrappedLabel("");
        passwordFormHintLabel.getStyleClass().add("bisq-text-error");
        passwordWaitForSyncLabel = wrappedLabel(Res.get("wallet.settings.password.waitForSync"));
        passwordWaitForSyncLabel.getStyleClass().add("bisq-text-yellow");
        changePasswordButton = new Button(Res.get("wallet.settings.password.button"));
        passwordStatusLabel = wrappedLabel("");
        passwordStatusLabel.getStyleClass().add("bisq-text-yellow");
        passwordBusyAnimation = new BusyAnimation(false);
        passwordBusyAnimation.setPrefSize(20, 20);
        passwordBusyAnimation.setMaxSize(20, 20);
        passwordRunningBox = new HBox(10, passwordBusyAnimation,
                wrappedLabel(Res.get("wallet.settings.password.running")));
        passwordRunningBox.setAlignment(Pos.CENTER_LEFT);

        passwordBox = new VBox(20, passwordHeadline, passwordIntroLabel, passwordOpenTradeLabel,
                passwordNotVerifiedLabel,
                currentPasswordField, newPasswordField, confirmPasswordField, passwordFormHintLabel,
                passwordWaitForSyncLabel, changePasswordButton, passwordRunningBox, passwordStatusLabel);
        passwordBox.getStyleClass().add("bisq-common-bg");
        passwordBox.setPadding(new Insets(30));
        root.getChildren().addAll(seedBackupBox, passwordBox);

        cancelButton.visibleProperty().bind(model.getSeedBackupStep().isNotEqualTo(WalletSettingsModel.SeedBackupStep.START));
        cancelButton.managedProperty().bind(cancelButton.visibleProperty());
        verifyButton.visibleProperty().bind(model.getVerifyButtonVisible()
                .and(model.getSeedBackupStep().isEqualTo(WalletSettingsModel.SeedBackupStep.SHOW_WORDS)));
        verifyButton.managedProperty().bind(verifyButton.visibleProperty());
        startBox.visibleProperty().bind(model.getSeedBackupStep().isEqualTo(WalletSettingsModel.SeedBackupStep.START));
        startBox.managedProperty().bind(startBox.visibleProperty());
        passwordFormHintLabel.visibleProperty().bind(passwordFormHintLabel.textProperty().isNotEmpty());
        passwordFormHintLabel.managedProperty().bind(passwordFormHintLabel.visibleProperty());
        passwordStatusLabel.visibleProperty().bind(passwordStatusLabel.textProperty().isNotEmpty());
        passwordStatusLabel.managedProperty().bind(passwordStatusLabel.visibleProperty());
    }

    @Override
    protected void onViewAttached() {
        // ENTER runs the default button of the scene, and with two default buttons the one which registered last,
        // whatever card the focus is in. So at most one button is the default: the change button while the focus is
        // in its card, else the visible button of the seed card. A disabled default button ignores ENTER. While a
        // change runs no button of the seed card is the default, so a second ENTER cannot show the seed words.
        changePasswordButton.defaultButtonProperty().bind(passwordBox.focusWithinProperty());
        showSeedWordsButton.defaultButtonProperty().bind(startBox.visibleProperty()
                .and(passwordBox.focusWithinProperty().not())
                .and(model.getPasswordChangeRunning().not()));
        verifyButton.defaultButtonProperty().bind(verifyButton.visibleProperty()
                .and(passwordBox.focusWithinProperty().not())
                .and(model.getPasswordChangeRunning().not()));
        passwordNotVerifiedLabel.visibleProperty().bind(model.getSeedBackupVerified().not());
        passwordNotVerifiedLabel.managedProperty().bind(passwordNotVerifiedLabel.visibleProperty());
        passwordWaitForSyncLabel.visibleProperty().bind(model.getWalletSynced().not());
        passwordWaitForSyncLabel.managedProperty().bind(passwordWaitForSyncLabel.visibleProperty());
        passwordRunningBox.visibleProperty().bind(model.getPasswordChangeRunning());
        passwordRunningBox.managedProperty().bind(passwordRunningBox.visibleProperty());
        // The running change disables the fields, and JavaFX would move the focus out of the card. The card keeps it.
        passwordChangeRunningPin = EasyBind.subscribe(model.getPasswordChangeRunning(), running -> {
            if (running) {
                passwordBusyAnimation.play();
            } else {
                passwordBusyAnimation.stop();
            }
            if (running && passwordBox.isFocusWithin()) {
                passwordBox.requestFocus();
            }
        });
        passwordField.textProperty().bindBidirectional(model.getPassword());
        showSeedWordsButton.disableProperty().bind(model.getPassword().isEmpty());
        currentPasswordField.textProperty().bindBidirectional(model.getCurrentPassword());
        newPasswordField.textProperty().bindBidirectional(model.getNewPassword());
        confirmPasswordField.textProperty().bindBidirectional(model.getConfirmPassword());
        currentPasswordField.disableProperty().bind(model.getPasswordChangeRunning());
        newPasswordField.disableProperty().bind(model.getPasswordChangeRunning());
        confirmPasswordField.disableProperty().bind(model.getPasswordChangeRunning());
        changePasswordButton.disableProperty().bind(model.getPasswordChangeAllowed().not());
        passwordFormHintLabel.textProperty().bind(Bindings.createStringBinding(
                () -> model.getPasswordChangeFormHintKey().get().isEmpty()
                        ? ""
                        : Res.get(model.getPasswordChangeFormHintKey().get()),
                model.getPasswordChangeFormHintKey()));
        passwordStatusLabel.textProperty().bind(model.getPasswordChangeStatus());

        seedBackupVerifiedPin = EasyBind.subscribe(model.getSeedBackupVerified(), verified ->
                seedBackupStatusLabel.setText(Res.get(verified
                        ? "wallet.settings.seedBackup.verified"
                        : "wallet.settings.seedBackup.notVerified")));
        seedBackupStepPin = EasyBind.subscribe(model.getSeedBackupStep(), this::showStep);

        showSeedWordsButton.setOnAction(e -> controller.onShowSeedWords());
        verifyButton.setOnAction(e -> controller.onVerify());
        cancelButton.setOnAction(e -> controller.onCancelSeedBackup());
        changePasswordButton.setOnAction(e -> controller.onChangePassword());
    }

    @Override
    protected void onViewDetached() {
        changePasswordButton.defaultButtonProperty().unbind();
        showSeedWordsButton.defaultButtonProperty().unbind();
        verifyButton.defaultButtonProperty().unbind();
        passwordNotVerifiedLabel.visibleProperty().unbind();
        passwordNotVerifiedLabel.managedProperty().unbind();
        passwordWaitForSyncLabel.visibleProperty().unbind();
        passwordWaitForSyncLabel.managedProperty().unbind();
        passwordRunningBox.visibleProperty().unbind();
        passwordRunningBox.managedProperty().unbind();
        passwordChangeRunningPin.unsubscribe();
        passwordBusyAnimation.stop();
        passwordField.textProperty().unbindBidirectional(model.getPassword());
        showSeedWordsButton.disableProperty().unbind();
        currentPasswordField.textProperty().unbindBidirectional(model.getCurrentPassword());
        newPasswordField.textProperty().unbindBidirectional(model.getNewPassword());
        confirmPasswordField.textProperty().unbindBidirectional(model.getConfirmPassword());
        currentPasswordField.disableProperty().unbind();
        newPasswordField.disableProperty().unbind();
        confirmPasswordField.disableProperty().unbind();
        changePasswordButton.disableProperty().unbind();
        passwordFormHintLabel.textProperty().unbind();
        passwordStatusLabel.textProperty().unbind();
        newPasswordField.resetValidation();

        seedBackupVerifiedPin.unsubscribe();
        seedBackupStepPin.unsubscribe();
        stepContainer.getChildren().clear();

        showSeedWordsButton.setOnAction(null);
        verifyButton.setOnAction(null);
        cancelButton.setOnAction(null);
        changePasswordButton.setOnAction(null);
    }

    private static MaterialPasswordField passwordField(String descriptionKey) {
        MaterialPasswordField field = new MaterialPasswordField(Res.get(descriptionKey));
        field.setMaxWidth(400);
        return field;
    }

    private static MaterialPasswordField passwordField(String descriptionKey, String help) {
        MaterialPasswordField field = new MaterialPasswordField(Res.get(descriptionKey), null, help);
        field.setMaxWidth(400);
        return field;
    }

    // The settings tab scrolls vertically; a wrapped line keeps its full height in a narrow window
    private static Label wrappedLabel(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.getStyleClass().add("bisq-text-3");
        return label;
    }

    TextInputControl seedPasswordInput() {
        return passwordField.getTextInputControl();
    }

    Button showSeedWordsAction() {
        return showSeedWordsButton;
    }

    TextInputControl currentPasswordInput() {
        return currentPasswordField.getTextInputControl();
    }

    TextInputControl newPasswordInput() {
        return newPasswordField.getTextInputControl();
    }

    TextInputControl confirmPasswordInput() {
        return confirmPasswordField.getTextInputControl();
    }

    Button changePasswordAction() {
        return changePasswordButton;
    }

    Label passwordChangeStatusLabel() {
        return passwordStatusLabel;
    }

    Node passwordCard() {
        return passwordBox;
    }

    Label passwordFormHintLabel() {
        return passwordFormHintLabel;
    }

    Label passwordWaitForSyncLabel() {
        return passwordWaitForSyncLabel;
    }

    Node passwordChangeRunningInfo() {
        return passwordRunningBox;
    }

    BusyAnimation passwordChangeBusyAnimation() {
        return passwordBusyAnimation;
    }

    // Adding a step to the scene activates its controller, removing it deactivates it
    private void showStep(WalletSettingsModel.SeedBackupStep step) {
        switch (step) {
            case START -> stepContainer.getChildren().clear();
            case SHOW_WORDS -> stepContainer.getChildren().setAll(showWordsStep);
            case VERIFY -> stepContainer.getChildren().setAll(verifyStep);
        }
    }
}
