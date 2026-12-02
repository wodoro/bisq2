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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.price;

import bisq.desktop.common.Icons;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.common.utils.TooltipUtil;
import bisq.desktop.common.view.View;
import bisq.desktop.components.containers.Spacer;
import bisq.desktop.components.containers.WizardOverlay;
import bisq.desktop.components.controls.UnorderedList;
import bisq.desktop.components.controls.validator.ValidatorBase;
import bisq.desktop.main.content.mu_sig.offer.draft.components.MuSigPercentageText;
import bisq.desktop.main.content.mu_sig.offer.draft.components.MuSigPriceInputBox;
import bisq.i18n.Res;
import de.jensd.fx.fontawesome.AwesomeIcon;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.text.DecimalFormat;
import java.util.HashSet;
import java.util.Set;

@Slf4j
public class MuSigCreateOfferPriceView extends View<VBox, MuSigCreateOfferPriceModel, MuSigCreateOfferPriceController> {
    private static final String SELECTED_MODEL_STYLE_CLASS = "selected-model";
    private static final DecimalFormat DECIMAL_FORMAT = new DecimalFormat("00");
    // The thumb of the slider reaches 9 px above its track (mu_sig.css, .slider.price-slider .thumb). A margin of a
    // VBox child has no CSS property, so it stays here
    private static final double THUMB_OVERHANG = 9;

    private final MuSigPriceInputBox percentageInputBox;
    @Getter
    private final VBox overlay;
    private final Pane priceInputBox;
    private final TextInputControl fixedPriceTextInputControl;
    private final Pane triggerPriceBox;
    private final TextInputControl triggerPriceTextInputControl;
    private final Label triggerPriceInfoLabel;
    private final Button percentagePriceButton, fixedPriceButton, closeOverlayButton;
    private final Label warningIcon, feedbackSentence, minSliderValue, maxSliderValue, limitNoticeLabel;
    private final HBox feedbackBox;
    private final Slider slider;
    private final Hyperlink showLearnWhyButton;
    private final ImageView percentagePriceIconGreen, percentagePriceIconGrey, fixedPriceIconGreen, fixedPriceIconGrey;
    private final Set<Subscription> subscriptions = new HashSet<>();
    private UIScheduler updatePriceSpecScheduler;

    public MuSigCreateOfferPriceView(MuSigCreateOfferPriceModel model,
                                     MuSigCreateOfferPriceController controller,
                                     Pane priceInputBox,
                                     TextInputControl fixedPriceTextInputControl,
                                     Pane triggerPriceBox,
                                     TextInputControl triggerPriceTextInputControl,
                                     Label triggerPriceInfoLabel) {
        super(new VBox(10), model, controller);

        this.priceInputBox = priceInputBox;
        this.fixedPriceTextInputControl = fixedPriceTextInputControl;
        this.triggerPriceBox = triggerPriceBox;
        this.triggerPriceTextInputControl = triggerPriceTextInputControl;
        this.triggerPriceInfoLabel = triggerPriceInfoLabel;

        // Pricing model selection
        percentagePriceButton = new Button(Res.get("muSig.offer.create.price.percentage.title"));
        percentagePriceButton.getStyleClass().add("model-selection-item");
        percentagePriceButton.setGraphicTextGap(8);
        percentagePriceIconGreen = ImageUtil.getImageViewById("chart-icon-green");
        percentagePriceIconGrey = ImageUtil.getImageViewById("chart-icon-grey");
        fixedPriceButton = new Button(Res.get("muSig.offer.create.price.tradePrice.title"));
        fixedPriceButton.getStyleClass().add("model-selection-item");
        fixedPriceButton.setGraphicTextGap(8);
        fixedPriceIconGreen = ImageUtil.getImageViewById("lock-icon-green");
        fixedPriceIconGrey = ImageUtil.getImageViewById("lock-icon-grey");
        Label separator = new Label("|");

        HBox percentagePriceBox = new HBox(percentagePriceButton);
        percentagePriceBox.getStyleClass().add("model-selection-item-box");
        percentagePriceBox.setAlignment(Pos.CENTER_RIGHT);
        HBox fixedPriceBox = new HBox(fixedPriceButton);
        fixedPriceBox.getStyleClass().add("model-selection-item-box");
        fixedPriceBox.setAlignment(Pos.CENTER_LEFT);

        HBox pricingModels = new HBox(30, percentagePriceBox, separator, fixedPriceBox);
        pricingModels.getStyleClass().addAll("selection-models", "bisq-text-3");

        // Input box
        percentageInputBox = new MuSigPriceInputBox(Res.get("muSig.offer.create.price.percentage.inputBoxText"),
                MuSigPercentageText.FIELD_REGEX);
        percentageInputBox.setValidator(new ValidatorBase(Res.get("validation.invalidPercentage")) {
            @Override
            protected void eval() {
                hasErrors.set(!MuSigPercentageText.isPercentage(((TextInputControl) getSrcControl()).getText()));
            }
        });
        percentageInputBox.textInputSymbolTextProperty().set("%");
        // The step has no height to spare in the relative price mode: the notice takes one line in the space above the
        // slider, and a longer text is cut and shown in full in its tooltip (mu_sig.css)
        limitNoticeLabel = new Label();
        limitNoticeLabel.getStyleClass().addAll("trade-wizard-amount-limit-info", "mu-sig-price-limit-notice");
        VBox fieldsBox = new VBox(20, priceInputBox, percentageInputBox);
        fieldsBox.setAlignment(Pos.TOP_CENTER);
        fieldsBox.setMinWidth(340);
        fieldsBox.setPrefWidth(340);
        fieldsBox.setMaxWidth(340);

        // Slider
        slider = new Slider();
        slider.setMin(model.getSliderMin());
        slider.setMax(model.getSliderMax());
        // One percent point for an arrow key. The default increment is larger than the range of the slider.
        slider.setBlockIncrement(0.01 * (model.getSliderMax() - model.getSliderMin())
                / (model.getMaxPercentage() - model.getMinPercentage()));
        slider.getStyleClass().add("price-slider");

        minSliderValue = new Label();
        minSliderValue.getStyleClass().add("range-value");
        minSliderValue.setAlignment(Pos.BASELINE_LEFT);

        maxSliderValue = new Label();
        maxSliderValue.getStyleClass().add("range-value");
        maxSliderValue.setAlignment(Pos.BASELINE_RIGHT);
        HBox sliderIndicators = new HBox(minSliderValue, Spacer.fillHBox(), maxSliderValue);
        VBox.setMargin(sliderIndicators, new Insets(2.5, 0, 0, 0));
        VBox sliderBox = new VBox(2, limitNoticeLabel, slider, sliderIndicators);

        // Feedback sentence
        warningIcon = new Label();
        warningIcon.getStyleClass().add("text-fill-grey-dimmed");
        warningIcon.setPadding(new Insets(0, 2.5, 0, 0));
        warningIcon.setMinWidth(Label.USE_PREF_SIZE);
        Icons.getIconForLabel(AwesomeIcon.WARNING_SIGN, warningIcon, "1em");

        feedbackSentence = new Label();
        feedbackSentence.getStyleClass().add("trade-wizard-amount-limit-info");

        showLearnWhyButton = new Hyperlink(Res.get("muSig.offer.create.price.feedback.learnWhySection.openButton"));
        showLearnWhyButton.getStyleClass().add("trade-wizard-amount-limit-info-overlay-link");
        showLearnWhyButton.setMinWidth(Hyperlink.USE_PREF_SIZE);

        feedbackBox = new HBox(2.5, warningIcon, feedbackSentence, showLearnWhyButton);
        feedbackBox.setAlignment(Pos.CENTER);

        // Overlay
        Label learnWhyIntroLabel = new Label(Res.get("muSig.offer.create.price.feedback.learnWhySection.description.intro"));
        learnWhyIntroLabel.getStyleClass().addAll("learn-why-text", "wrap-text");
        learnWhyIntroLabel.setPadding(WizardOverlay.TEXT_CONTENT_PADDING);
        UnorderedList learnWhyExpositionList = new UnorderedList(Res.get("muSig.offer.create.price.feedback.learnWhySection.description.exposition"),
                "learn-why-text", 7, 10, "- ", "- ");
        learnWhyExpositionList.setPadding(WizardOverlay.TEXT_CONTENT_PADDING);
        closeOverlayButton = new Button(Res.get("muSig.offer.create.price.feedback.learnWhySection.closeButton"));
        overlay = new WizardOverlay(root)
                .info()
                .headlineFromI18nKey("muSig.offer.create.price.feedback.learnWhySection.title")
                .description(new VBox(40, learnWhyIntroLabel, learnWhyExpositionList))
                .buttons(closeOverlayButton)
                .build();

        VBox.setMargin(slider, new Insets(THUMB_OVERHANG - 2, 0, 0, 0));
        root.setAlignment(Pos.TOP_CENTER);
        root.getChildren().addAll(pricingModels, fieldsBox, sliderBox, triggerPriceBox, feedbackBox);
        root.getStyleClass().add("bisq-easy-trade-wizard-price-step");
    }

    @Override
    protected void onViewAttached() {
        minSliderValue.setText(DECIMAL_FORMAT.format(model.getMinPercentage() * 100) + "%");
        maxSliderValue.setText(DECIMAL_FORMAT.format(model.getMaxPercentage() * 100) + "%");
        priceInputBox.visibleProperty().bind(model.getUseFixPrice());
        priceInputBox.managedProperty().bind(model.getUseFixPrice());
        percentageInputBox.visibleProperty().bind(model.getUseFixPrice().not());
        percentageInputBox.managedProperty().bind(model.getUseFixPrice().not());
        triggerPriceBox.visibleProperty().bind(model.getUseFixPrice().not());
        triggerPriceBox.managedProperty().bind(model.getUseFixPrice().not());
        percentageInputBox.textProperty().bindBidirectional(model.getPercentageInput());
        percentageInputBox.conversionPriceTextProperty().bind(model.getPriceAsString());
        percentageInputBox.conversionPriceSymbolTextProperty().set(model.getMarketCodes().get());
        percentageInputBox.initialize();
        feedbackSentence.textProperty().bind(model.getFeedbackSentence());
        limitNoticeLabel.textProperty().bind(model.getLimitNotice());
        limitNoticeLabel.visibleProperty().bind(model.getLimitNotice().isNotEmpty());
        subscriptions.add(EasyBind.subscribe(limitNoticeLabel.textProperty(),
                text -> UIThread.runOnNextRenderFrame(() -> {
                    // The tooltip of an earlier text would stay
                    limitNoticeLabel.setTooltip(null);
                    TooltipUtil.showTooltipIfTruncated(limitNoticeLabel);
                })));
        warningIcon.visibleProperty().bind(model.getShouldShowWarningIcon());
        warningIcon.managedProperty().bind(model.getShouldShowWarningIcon());
        feedbackBox.visibleProperty().bind(model.getShouldShowFeedback());
        feedbackBox.managedProperty().bind(model.getShouldShowFeedback());
        slider.valueProperty().bindBidirectional(model.getPriceSliderValue());
        // The percentage slider expresses a floating deviation; while the fixed price is
        // authoritative it is disabled.
        slider.disableProperty().bind(model.getUseFixPrice());
        model.getSliderFocus().bind(slider.focusedProperty());

        subscriptions.add(EasyBind.subscribe(percentageInputBox.textInputFocusedProperty(), controller::onPercentageFocused));

        subscriptions.add(EasyBind.subscribe(model.getUseFixPrice(), useFixPrice -> {
            stopUpdatePriceSpecScheduler();
            updatePriceSpecScheduler = UIScheduler.run(this::updatePriceSpec).after(100);
        }));

        percentagePriceButton.setOnAction(e -> controller.usePercentagePrice());
        fixedPriceButton.setOnAction(e -> controller.useFixedPrice());
        showLearnWhyButton.setOnAction(e -> controller.onShowOverlay());
        closeOverlayButton.setOnAction(e -> controller.onCloseOverlay());

        // Needed to trigger focusOut event on amount components
        // We handle all parents mouse events.
        Parent node = root;
        while (node.getParent() != null) {
            node.setOnMousePressed(e -> root.requestFocus());
            node = node.getParent();
        }
    }

    @Override
    protected void onViewDetached() {
        subscriptions.forEach(Subscription::unsubscribe);
        subscriptions.clear();
        stopUpdatePriceSpecScheduler();

        priceInputBox.visibleProperty().unbind();
        priceInputBox.managedProperty().unbind();
        percentageInputBox.visibleProperty().unbind();
        percentageInputBox.managedProperty().unbind();
        triggerPriceBox.visibleProperty().unbind();
        triggerPriceBox.managedProperty().unbind();
        percentageInputBox.textProperty().unbindBidirectional(model.getPercentageInput());
        percentageInputBox.conversionPriceTextProperty().unbind();
        percentageInputBox.dispose();
        feedbackSentence.textProperty().unbind();
        limitNoticeLabel.textProperty().unbind();
        limitNoticeLabel.visibleProperty().unbind();
        feedbackBox.visibleProperty().unbind();
        feedbackBox.managedProperty().unbind();
        warningIcon.visibleProperty().unbind();
        warningIcon.managedProperty().unbind();
        slider.valueProperty().unbindBidirectional(model.getPriceSliderValue());
        slider.disableProperty().unbind();
        model.getSliderFocus().unbind();

        percentagePriceButton.setOnAction(null);
        fixedPriceButton.setOnAction(null);
        showLearnWhyButton.setOnAction(null);
        closeOverlayButton.setOnAction(null);

        Parent node = root;
        while (node.getParent() != null) {
            node.setOnMousePressed(null);
            node = node.getParent();
        }
    }

    private void stopUpdatePriceSpecScheduler() {
        if (updatePriceSpecScheduler != null) {
            updatePriceSpecScheduler.stop();
            updatePriceSpecScheduler = null;
        }
    }

    private void updatePriceSpec() {
        updatePriceSpecButtonsStyle();
        updatePercentagePrice();
        controller.onUpdatePriceSpec();
        controller.onPriceComponentUpdated();
    }

    private void updatePercentagePrice() {
        if (model.getUseFixPrice().get()) {
            percentageInputBox.deactivate();
        } else {
            boolean shouldRequestFocus = model.isShouldFocusPriceComponent();
            percentageInputBox.activate(shouldRequestFocus);
        }
    }

    private void updatePriceSpecButtonsStyle() {
        fixedPriceButton.getStyleClass().remove(SELECTED_MODEL_STYLE_CLASS);
        percentagePriceButton.getStyleClass().remove(SELECTED_MODEL_STYLE_CLASS);
        if (model.getUseFixPrice().get()) {
            fixedPriceButton.getStyleClass().add(SELECTED_MODEL_STYLE_CLASS);
            fixedPriceButton.setGraphic(fixedPriceIconGreen);
            percentagePriceButton.setGraphic(percentagePriceIconGrey);
        } else {
            percentagePriceButton.getStyleClass().add(SELECTED_MODEL_STYLE_CLASS);
            percentagePriceButton.setGraphic(percentagePriceIconGreen);
            fixedPriceButton.setGraphic(fixedPriceIconGrey);
        }
    }

    TextInputControl percentageInput() {
        return percentageInputBox.getTextInputControl();
    }

    Button percentagePriceModeAction() {
        return percentagePriceButton;
    }

    Button fixedPriceModeAction() {
        return fixedPriceButton;
    }

    Slider priceSlider() {
        return slider;
    }

    Label limitNotice() {
        return limitNoticeLabel;
    }

    TextInputControl triggerPriceInput() {
        return triggerPriceTextInputControl;
    }

    Label triggerPriceInfo() {
        return triggerPriceInfoLabel;
    }

    TextInputControl fixedPriceInput() {
        return fixedPriceTextInputControl;
    }
}
