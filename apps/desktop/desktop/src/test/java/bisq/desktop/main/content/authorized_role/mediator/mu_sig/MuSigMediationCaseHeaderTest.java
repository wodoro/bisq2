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

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.controls.BisqMenuItem;
import bisq.desktop.components.controls.DropdownBisqMenuItem;
import bisq.desktop.main.content.authorized_role.DisputeCaseColors;
import bisq.desktop.main.content.authorized_role.DisputeCaseHeaderLayout;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.DisputeCaseWidths;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.details.MuSigMediationCaseDetailsController;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.mediation.MediationCaseState;
import javafx.css.PseudoClass;
import javafx.event.ActionEvent;
import javafx.event.Event;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Border;
import javafx.scene.paint.Color;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationCaseHeaderTest {
    // The digits are the widest characters of a trade ID
    private static final String TRADE_ID = "00000000-0000-0000-0000-000000000000";

    private final Observable<MediationCaseState> state = new Observable<>(MediationCaseState.OPEN);
    private final Observable<Boolean> hasLeftChat = new Observable<>(false);
    private MuSigMediationCaseHeader header;
    private MuSigMediationCaseListItem item;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                if (stage != null) {
                    menu().getContextMenu().hide();
                    ViewSnapshots.close(stage);
                }
                if (item != null) {
                    item.onDeactivate();
                }
            });
        } finally {
            DisputeCaseTestData.resetServices();
            Res.setAndApplyLanguageTag("en");
        }
    }

    @Test
    void theMenuOfAnOpenCaseOnlyDetachesTheChat() {
        show(DisputeCaseWidths.CARD_AT_1440);

        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.detach"));
        assertThat(header.view().closeButton().getText()).isEqualTo(Res.get("authorizedRole.disputeActor.close"));
    }

    @Test
    void theMenuOfAClosedCaseAlsoLeavesTheChatAndRemovesTheCase() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> state.set(MediationCaseState.CLOSED));

        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.detach"),
                Res.get("authorizedRole.disputeActor.leave"),
                Res.get("authorizedRole.disputeActor.remove"));
        assertThat(header.view().closeButton().getText()).isEqualTo(Res.get("authorizedRole.mediator.reOpen"));
    }

    @Test
    void theMenuOfAClosedCaseWhichTheMediatorLeftDoesNotOfferToLeaveAgain() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            state.set(MediationCaseState.CLOSED);
            hasLeftChat.set(true);
        });

        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.detach"),
                Res.get("authorizedRole.disputeActor.remove"));
    }

    @Test
    void theMenuOfAReopenedCaseDoesNotRemoveIt() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> state.set(MediationCaseState.CLOSED));
        onFx(() -> state.set(MediationCaseState.RE_OPENED));

        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.detach"));
    }

    @Test
    void theMenuRestoresADetachedChat() {
        show(DisputeCaseWidths.CARD_AT_1440);

        onFx(() -> header.setChatWindowDetached(true));
        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.attach"));
        assertThat(menu().getToggleChatWindowItem().getBisqMenuItem().getTooltip().getText())
                .isEqualTo(Res.get("authorizedRole.disputeActor.chat.attach.tooltip"));

        onFx(() -> header.setChatWindowDetached(false));
        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.detach"));
        assertThat(menu().getToggleChatWindowItem().getBisqMenuItem().getTooltip().getText())
                .isEqualTo(Res.get("authorizedRole.disputeActor.chat.detach.tooltip"));
    }

    // The UI harness cannot capture the menu of the detached window
    @Test
    void theMenuOfAClosedCaseWithADetachedChatHasAllItems() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            state.set(MediationCaseState.CLOSED);
            header.setChatWindowDetached(true);
        });

        assertThat(shownMenuItems()).containsExactly(Res.get("authorizedRole.disputeActor.chat.attach"),
                Res.get("authorizedRole.disputeActor.leave"),
                Res.get("authorizedRole.disputeActor.remove"));
        assertEachMenuItemIsShownInFull();
        onFx(() -> {
            menu().getContextMenu().show(menu(), 100, 100);
            ViewSnapshots.writePopupIfRequested(menu().getContextMenu().getScene(), "mediation-case-menu-restore");
        });
    }

    // The menu opens the first time with its shortest item
    @Test
    void eachItemIsShownInFullWhenTheMenuGetsMoreItems() {
        show(DisputeCaseWidths.CARD_AT_1440);
        assertEachMenuItemIsShownInFull();

        onFx(() -> state.set(MediationCaseState.CLOSED));
        assertEachMenuItemIsShownInFull();
        onFx(() -> {
            menu().getContextMenu().show(menu(), 100, 100);
            ViewSnapshots.writePopupIfRequested(menu().getContextMenu().getScene(), "mediation-case-menu-closed");
        });
    }

    // Without an expected fit where the translated header and the card are about equally wide: the fonts of the platform
    // and the next translation decide
    @ParameterizedTest
    @CsvSource({
            DisputeCaseWidths.CARD_AT_1440 + ",false,en,true",
            DisputeCaseWidths.CARD_AT_1400 + ",false,en,true",
            DisputeCaseWidths.CARD_AT_1280 + ",false,en,true",
            DisputeCaseWidths.CARD_AT_1000_COLLAPSED + ",false,en,true",
            DisputeCaseWidths.CARD_AT_1000 + ",false,en,true",
            DisputeCaseWidths.CARD_AT_1440 + ",true,en,true",
            DisputeCaseWidths.CARD_AT_1400 + ",true,en,true",
            DisputeCaseWidths.CARD_AT_1280 + ",true,en,true",
            DisputeCaseWidths.CARD_AT_1000_COLLAPSED + ",true,en,true",
            DisputeCaseWidths.CARD_AT_1000 + ",true,en,true",
            DisputeCaseWidths.CARD_AT_1440 + ",true,de,true",
            DisputeCaseWidths.CARD_AT_1280 + ",true,de,true",
            DisputeCaseWidths.CARD_AT_1000 + ",true,de,true",
            DisputeCaseWidths.CARD_AT_1440 + ",false,de,true",
            DisputeCaseWidths.CARD_AT_1280 + ",false,de,true",
            DisputeCaseWidths.CARD_AT_1000 + ",false,de,true",
            DisputeCaseWidths.CARD_AT_1440 + ",true,ru,true",
            DisputeCaseWidths.CARD_AT_1280 + ",true,ru,true",
            DisputeCaseWidths.CARD_AT_1000 + ",true,ru,true",
            DisputeCaseWidths.CARD_AT_1440 + ",false,ru,true",
            DisputeCaseWidths.CARD_AT_1280 + ",false,ru,true",
            DisputeCaseWidths.CARD_AT_1000 + ",false,ru,true"})
    void nothingInTheHeaderOverlapsOrIsCut(double cardWidth, boolean isClosed, String languageTag, @Nullable Boolean fitsTheCard) {
        Res.setAndApplyLanguageTag(languageTag);
        show(cardWidth);
        onFx(() -> {
            state.set(isClosed ? MediationCaseState.CLOSED : MediationCaseState.OPEN);
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "mediation-case-header-" + (int) cardWidth + "-"
                    + (isClosed ? "closed" : "open") + "-" + languageTag);

            DisputeCaseHeaderLayout.assertNothingOverlapsOrIsCut(header.getRoot(), cardWidth);
            if (fitsTheCard != null) {
                DisputeCaseHeaderLayout.assertFitsTheCard(header.getRoot(), cardWidth, fitsTheCard);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theHeaderFitsTheSmallestWindowWhileTheLeftNavigationIsCollapsed(boolean isClosed) {
        show(DisputeCaseWidths.CARD_AT_1000_COLLAPSED);
        onFx(() -> {
            state.set(isClosed ? MediationCaseState.CLOSED : MediationCaseState.OPEN);
            ViewSnapshots.layout(stage.getScene());

            assertThat(header.getRoot().minWidth(-1)).isLessThanOrEqualTo(DisputeCaseWidths.CARD_AT_1000_COLLAPSED);
        });
    }

    @Test
    void showDetailsMovesIntoTheMenuWhenTheHeaderIsTooNarrowForItsButton() {
        show(DisputeCaseWidths.CARD_AT_1000);
        assertDetailsAreInTheMenu(true);
        double minWidth = header.getRoot().minWidth(-1);

        onFx(() -> stage.setWidth(DisputeCaseWidths.CARD_AT_1440));
        assertDetailsAreInTheMenu(false);
        // Else the page would give the header the width for the button
        assertThat(header.getRoot().minWidth(-1)).isEqualTo(minWidth);

        onFx(() -> stage.setWidth(DisputeCaseWidths.CARD_AT_1000));
        assertDetailsAreInTheMenu(true);
    }

    @Test
    void theMenuShowsTheDetailsOfTheCase() {
        show(DisputeCaseWidths.CARD_AT_1000);

        onFx(() -> {
            try (MockedStatic<Navigation> navigation = mockStatic(Navigation.class)) {
                menu().getMenuItems().getFirst().fire();
                header.view().detailsButton().fire();

                navigation.verify(() -> Navigation.navigateTo(NavigationTarget.MU_SIG_MEDIATION_CASE_DETAILS,
                        new MuSigMediationCaseDetailsController.InitData(item)), times(2));
            }
        });
    }

    // Its description is wider than the ID in some languages
    @Test
    void onlyTheDescriptionOfTheTradeIdIsCut() {
        Res.setAndApplyLanguageTag("ru");
        show(DisputeCaseWidths.CARD_AT_1000);

        onFx(() -> {
            List<Label> descriptions = header.getRoot().lookupAll(".bisq-easy-open-trades-header-description").stream()
                    .map(Label.class::cast)
                    .toList();
            Label description = descriptions.getLast();
            assertThat(descriptions).hasSize(3).filteredOn(label -> label != description).allMatch(ViewSnapshots::isShownInFull);
            Text value = (Text) header.getRoot().lookup(".bisq-easy-open-trades-header-value");
            assertThat(ViewSnapshots.isShownInFull(description)).isFalse();
            assertThat(description.getTooltip().getText()).isEqualTo(Res.get("bisqEasy.tradeState.header.tradeId"));
            assertThat(value.getText()).isEqualTo("00000000");
            assertThat(description.getWidth()).isLessThanOrEqualTo(Math.ceil(value.getLayoutBounds().getWidth()));
        });
    }

    // Only the profiles give way: they have their full width in a large window
    @Test
    void theProfilesHaveTheirFullWidthInALargeWindow() {
        show(DisputeCaseWidths.CARD_AT_1440);

        onFx(() -> DisputeCaseHeaderLayout.profiles(header.getRoot())
                .forEach(profile -> assertThat(profile.getLayoutBounds().getWidth()).isEqualTo(200)));
    }

    @Test
    void theTooltipOfACutNameIsTheOneOfItsProfile() {
        show(DisputeCaseWidths.CARD_AT_1000);

        onFx(() -> DisputeCaseHeaderLayout.profiles(header.getRoot()).forEach(node -> {
            UserProfileDisplay profile = (UserProfileDisplay) node;
            assertThat(profile.getUserName().getTooltip()).isSameAs(profile.getTooltip());
            assertThat(profile.getTooltip().getText()).contains(profile.getUserName().getText());
        }));
    }

    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"ENTER", "SPACE"})
    void theKeysOpenAndCloseTheMenuAndDoNotRunTheMainAction(KeyCode keyCode) {
        AtomicInteger numMainActions = new AtomicInteger();
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            header.view().closeButton().addEventHandler(ActionEvent.ACTION, e -> numMainActions.incrementAndGet());
            menu().requestFocus();
        });
        onFx(() -> {
            assertThat(menu().isFocused()).isTrue();
            assertThat(menu().getAccessibleRole()).isEqualTo(AccessibleRole.MENU_BUTTON);
            assertThat(menu().getAccessibleText()).isEqualTo(Res.get("authorizedRole.disputeActor.menu.accessibleText", TRADE_ID.substring(0, 8)));
        });

        press(keyCode);
        onFx(() -> assertThat(menu().getContextMenu().isShowing()).isTrue());
        press(keyCode);
        onFx(() -> assertThat(menu().getContextMenu().isShowing()).isFalse());
        assertThat(numMainActions).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {DisputeCaseWidths.CARD_AT_1000, DisputeCaseWidths.CARD_AT_1400, DisputeCaseWidths.CARD_AT_1440})
    void theDescriptionsAndTheValuesAreOnOneLine(int cardWidth) {
        show(cardWidth);

        onFx(() -> DisputeCaseHeaderLayout.assertTheDescriptionsAndValuesAreOnOneLine(header.getRoot()));
    }

    // The header shows without a case when the search hides all cases of the list which the agent switches to
    @Test
    void theMenuNamesNoCaseWhenThereIsNone() {
        onFx(() -> assertThat(new DisputeCaseMenu().getAccessibleText()).isEqualTo(Res.get("chat.ellipsisMenu.tooltip")));
        show(DisputeCaseWidths.CARD_AT_1440);
        assertThat(menu().getAccessibleText()).contains(TRADE_ID.substring(0, 8));

        onFx(() -> header.setMediationCaseListItem(null));
        assertThat(menu().getAccessibleText()).isEqualTo(Res.get("chat.ellipsisMenu.tooltip"));

        onFx(() -> header.setMediationCaseListItem(item));
        assertThat(menu().getAccessibleText()).contains(TRADE_ID.substring(0, 8));
    }

    // Enter in the search box of the page would run the default button of the window
    @Test
    void noButtonOfTheHeaderIsTheDefaultButtonOfTheWindow() {
        show(DisputeCaseWidths.CARD_AT_1440);

        onFx(() -> assertThat(header.getRoot().lookupAll(".button"))
                .filteredOn(Button.class::isInstance)
                .isNotEmpty()
                .noneMatch(node -> ((Button) node).isDefaultButton()));
        assertThat(header.view().closeButton().getStyleClass()).contains("default-button");
    }

    // The focus shows around the button and must not move the others
    @Test
    void theFocusOfAButtonIsShownAndDoesNotChangeItsSize() {
        show(DisputeCaseWidths.CARD_AT_1440);

        onFx(() -> {
            for (Button button : List.of(header.view().detailsButton(), header.view().closeButton())) {
                Border border = button.getBorder();
                double width = button.prefWidth(-1);
                double height = button.prefHeight(-1);
                button.pseudoClassStateChanged(PseudoClass.getPseudoClass("focus-visible"), true);
                button.applyCss();

                assertThat(button.getBorder()).isNotNull().isNotEqualTo(border);
                assertThat(button.getBorder().getStrokes().getFirst().getTopStroke()).isEqualTo(Color.web("#fafafa"));
                assertThat(button.prefWidth(-1)).isEqualTo(width);
                assertThat(button.prefHeight(-1)).isEqualTo(height);
            }
        });
    }

    @Test
    void showDetailsIsReadableAndDoesNotLookDisabled() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            Button button = header.view().detailsButton();
            Color text = (Color) button.getTextFill();
            assertThat(DisputeCaseColors.contrast(text, DisputeCaseColors.CARD)).isGreaterThanOrEqualTo(4.5);
            button.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), true);
            button.applyCss();
            assertThat(DisputeCaseColors.contrast((Color) button.getTextFill(), DisputeCaseColors.CARD)).isGreaterThanOrEqualTo(4.5);
            button.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), false);
            header.setMediationCaseListItem(null);
            button.applyCss();
            assertThat(DisputeCaseColors.contrast((Color) button.getTextFill(), DisputeCaseColors.CARD))
                    .isLessThan(DisputeCaseColors.contrast(text, DisputeCaseColors.CARD) / 2);
        });
    }

    // The profiles are no focus stops, and their line and tooltip are for the eye and the mouse
    @Test
    void theProfilesSayTheirRoleAndWhoRequestedTheCase() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            List<String> texts = DisputeCaseHeaderLayout.profiles(header.getRoot()).stream()
                    .map(Node::getAccessibleText)
                    .toList();
            assertThat(texts.getFirst()).contains(Res.get("authorizedRole.disputeActor.table.maker"), "HarnessSeller",
                    Res.get("confirmation.no"));
            assertThat(texts.getLast()).contains(Res.get("authorizedRole.disputeActor.table.taker"), "HarnessBuyer",
                    Res.get("confirmation.yes"));
        });
    }

    @Test
    void theMenuSaysWhetherItIsOpen() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> {
            assertThat(menu().queryAccessibleAttribute(AccessibleAttribute.EXPANDED)).isEqualTo(false);
            menu().getContextMenu().show(menu(), 100, 100);
            assertThat(menu().queryAccessibleAttribute(AccessibleAttribute.EXPANDED)).isEqualTo(true);
            menu().getContextMenu().hide();
        });
        onFx(() -> assertThat(menu().queryAccessibleAttribute(AccessibleAttribute.EXPANDED)).isEqualTo(false));
    }

    @Test
    void theItemsWhichEndTheAccessOfTheAgentAreRed() {
        show(DisputeCaseWidths.CARD_AT_1440);

        assertThat(menu().getToggleChatWindowItem().getStyleClass()).doesNotContain("red-menu-item");
        assertThat(menu().getLeaveItem().getStyleClass()).contains("red-menu-item");
        assertThat(menu().getRemoveItem().getStyleClass()).contains("red-menu-item");
    }

    private void assertDetailsAreInTheMenu(boolean isInMenu) {
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            List<String> otherItems = List.of(Res.get("authorizedRole.disputeActor.chat.detach"));
            assertThat(shownMenuItems()).isEqualTo(isInMenu
                    ? List.of(Res.get("authorizedRole.disputeActor.disputeCaseDetails.show"), otherItems.getFirst())
                    : otherItems);
            assertThat(header.view().detailsButton().isVisible()).isEqualTo(!isInMenu);
            assertThat(header.view().detailsButton().isManaged()).isEqualTo(!isInMenu);
        });
    }

    private void assertEachMenuItemIsShownInFull() {
        onFx(() -> menu().getContextMenu().show(menu(), 100, 100));
        onFx(() -> {
            ViewSnapshots.layout(menu().getContextMenu().getScene());
            List<BisqMenuItem> buttons = shownButtons();
            assertThat(buttons).isNotEmpty()
                    .allSatisfy(button -> {
                        assertThat(ViewSnapshots.isShownInFull(button)).as("%s", button).isTrue();
                        assertThat(button.getWidth()).isEqualTo(buttons.getFirst().getWidth());
                    });
            menu().getContextMenu().hide();
        });
    }

    // A separator keeps the red items, which end the access of the agent, apart from the others. It shows only with
    // them, and the menu still opens and sizes its items
    @Test
    void aSeparatorStandsBeforeTheRedItems() {
        show(DisputeCaseWidths.CARD_AT_1440);
        onFx(() -> assertThat(shownSeparators()).isEmpty());

        onFx(() -> state.set(MediationCaseState.CLOSED));

        onFx(() -> {
            List<MenuItem> shown = menu().getMenuItems().stream().filter(MenuItem::isVisible).toList();
            int leaveIndex = shown.indexOf(menu().getLeaveItem());
            assertThat(leaveIndex).isPositive();
            assertThat(shown.get(leaveIndex - 1)).isInstanceOf(SeparatorMenuItem.class);
            assertThat(shownSeparators()).hasSize(1);
        });
        assertEachMenuItemIsShownInFull();
    }

    private List<MenuItem> shownSeparators() {
        return menu().getMenuItems().stream()
                .filter(MenuItem::isVisible)
                .filter(SeparatorMenuItem.class::isInstance)
                .toList();
    }

    private List<String> shownMenuItems() {
        return shownButtons().stream().map(BisqMenuItem::getText).toList();
    }

    private List<BisqMenuItem> shownButtons() {
        return menu().getMenuItems().stream()
                .filter(MenuItem::isVisible)
                .filter(DropdownBisqMenuItem.class::isInstance)
                .map(item -> ((DropdownBisqMenuItem) item).getBisqMenuItem())
                .toList();
    }

    private void press(KeyCode keyCode) {
        onFx(() -> Event.fireEvent(menu(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", keyCode, false, false, false, false)));
    }

    private DisputeCaseMenu menu() {
        return header.view().menu();
    }

    private void show(double cardWidth) {
        onFx(() -> {
            ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
            header = new MuSigMediationCaseHeader(serviceProvider, () -> {
            }, () -> {
            }, () -> {
            });
            item = new MuSigMediationCaseListItem(serviceProvider,
                    DisputeCaseTestData.mediationCase(TRADE_ID, "HarnessSeller", "HarnessBuyerWithAVeryLongNickName",
                            state, hasLeftChat),
                    Optional.empty());
            header.setMediationCaseListItem(item);
            stage = ViewSnapshots.show(header.getRoot(), "bisq-content-bg", cardWidth, 100);
            ViewSnapshots.layout(stage.getScene());
        });
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
