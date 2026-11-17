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
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.i18n.Res;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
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
    private final VBox startBox;
    private final StackPane stepContainer;
    private final Node showWordsStep, verifyStep;
    private Subscription seedBackupVerifiedPin, seedBackupStepPin;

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
        showSeedWordsButton.setDefaultButton(true);
        startBox = new VBox(20, passwordField, showSeedWordsButton);

        // The steps of the wizard look up the owner of their popups two levels above their own root
        stepContainer = new StackPane();
        stepContainer.setAlignment(Pos.TOP_CENTER);

        verifyButton = new Button(Res.get("wallet.backupSeeds.button.verify"));
        verifyButton.setDefaultButton(true);
        cancelButton = new Button(Res.get("action.cancel"));
        cancelButton.getStyleClass().add("outlined-button");
        HBox buttons = new HBox(10, cancelButton, verifyButton);
        buttons.setAlignment(Pos.CENTER);

        VBox seedBackupBox = new VBox(20, headline, seedBackupStatusLabel, seedBackupScopeLabel, startBox, stepContainer, buttons);
        seedBackupBox.getStyleClass().add("bisq-common-bg");
        seedBackupBox.setPadding(new Insets(30));
        root.getChildren().add(seedBackupBox);

        cancelButton.visibleProperty().bind(model.getSeedBackupStep().isNotEqualTo(WalletSettingsModel.SeedBackupStep.START));
        cancelButton.managedProperty().bind(cancelButton.visibleProperty());
        verifyButton.visibleProperty().bind(model.getVerifyButtonVisible()
                .and(model.getSeedBackupStep().isEqualTo(WalletSettingsModel.SeedBackupStep.SHOW_WORDS)));
        verifyButton.managedProperty().bind(verifyButton.visibleProperty());
        startBox.visibleProperty().bind(model.getSeedBackupStep().isEqualTo(WalletSettingsModel.SeedBackupStep.START));
        startBox.managedProperty().bind(startBox.visibleProperty());
    }

    @Override
    protected void onViewAttached() {
        passwordField.textProperty().bindBidirectional(model.getPassword());
        showSeedWordsButton.disableProperty().bind(model.getPassword().isEmpty());

        seedBackupVerifiedPin = EasyBind.subscribe(model.getSeedBackupVerified(), verified ->
                seedBackupStatusLabel.setText(Res.get(verified
                        ? "wallet.settings.seedBackup.verified"
                        : "wallet.settings.seedBackup.notVerified")));
        seedBackupStepPin = EasyBind.subscribe(model.getSeedBackupStep(), this::showStep);

        showSeedWordsButton.setOnAction(e -> controller.onShowSeedWords());
        verifyButton.setOnAction(e -> controller.onVerify());
        cancelButton.setOnAction(e -> controller.onCancelSeedBackup());
    }

    @Override
    protected void onViewDetached() {
        passwordField.textProperty().unbindBidirectional(model.getPassword());
        showSeedWordsButton.disableProperty().unbind();

        seedBackupVerifiedPin.unsubscribe();
        seedBackupStepPin.unsubscribe();
        stepContainer.getChildren().clear();

        showSeedWordsButton.setOnAction(null);
        verifyButton.setOnAction(null);
        cancelButton.setOnAction(null);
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
