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

package bisq.desktop.main.content.wallet.coin_management;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import bisq.wallet.vo.Utxo;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.paint.Paint;
import javafx.scene.text.Text;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletCoinManagementViewTest {
    // The tab area of a 1440x900 and of a 1024x730 window: without the left navigation, the top bar and the tabs
    private static final double[][] TAB_SIZES = {{1247, 730}, {831, 560}};
    private static final List<Utxo> TAPROOT_COINS = List.of(
            new Utxo("a20a6c8b56700ddede93fc13a304befcd70b519ff773df9750331b9cccc8138a", 0, 1_250_000L,
                    "bcrt1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqvg32hk", 6, false),
            new Utxo("961af9fc84f5cc49df833a58f794c20fd94f26cfbb8695780201a61bf072fb5d", 1, 750_000L,
                    "bcrt1p4qhjn9zdvkux4e44uhx8tc55attvtyu358kutcqkudyccelu0waslcutpz", 3, true),
            new Utxo("a4f579d1630eb3228cdca3bf5ad779aa141971594d172b7a94e08ad45d08f347", 2, 10_000L, "", 12, false));

    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(stage::hide);
        }
        Transitions.setSettingsService(null);
    }

    @Test
    void theSyncingHintShowsWhileTheWalletSyncsWithAndWithoutCoins() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);

        assertThat(isShown(view.syncingInfo())).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getWalletSyncing().set(true));
        assertThat(isShown(view.syncingInfo())).as("syncing, no coins").isTrue();
        // As on the password card (WalletSettingsView), so one state shows with one level of urgency
        assertThat(view.syncingInfo().getStyleClass()).contains("bisq-text-yellow");

        JavaFxToolkitExtension.runOnFxThread(() -> model.getListItems().addAll(items()));
        assertThat(isShown(view.syncingInfo())).as("syncing, with coins").isTrue();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getWalletSyncing().set(false));
        assertThat(isShown(view.syncingInfo())).isFalse();
    }

    @Test
    void anEmptyListSaysNoCoinsWhetherTheWalletSyncsOrNot() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);

        assertThat(placeholderText(view.coinTable())).isEqualTo("No coins");
        JavaFxToolkitExtension.runOnFxThread(() -> model.getWalletSyncing().set(true));
        assertThat(placeholderText(view.coinTable())).isEqualTo("No coins");
    }

    // 64 character addresses are cut in the middle instead of widening the table, so the table never scrolls
    // sideways, and the table starts in the upper half of the tab, also with the syncing hint
    @Test
    void theTableFitsTheTabAtBothWindowSizes() {
        for (double[] size : TAB_SIZES) {
            for (boolean syncing : new boolean[]{false, true}) {
                WalletCoinManagementModel model = new WalletCoinManagementModel();
                model.getListItems().addAll(items());
                model.getWalletSyncing().set(syncing);
                WalletCoinManagementView view = show(model, size);

                JavaFxToolkitExtension.runOnFxThread(() -> {
                    TableView<WalletUtxoListItem> table = view.coinTable();
                    assertThat(view.getRoot().getWidth()).isLessThanOrEqualTo(size[0]);
                    assertThat(TableScrolling.findHorizontalScrollBar(table)).as("at %s", (int) size[0]).isEmpty();
                    assertThat(table.getColumns()).allSatisfy(column ->
                            assertThat(column.getWidth()).isGreaterThanOrEqualTo(column.getMinWidth()));
                    assertThat(table.localToScene(table.getBoundsInLocal()).getMinY()).isLessThan(size[1] / 2);
                    assertThat(ViewSnapshots.isShownInFull(view.introLabel()))
                            .as("intro not cut at %s", (int) size[0])
                            .isTrue();
                    assertThat(ViewSnapshots.isShownInFull((Label) view.syncingInfo()))
                            .as("sync line not cut at %s", (int) size[0])
                            .isTrue();
                    ViewSnapshots.writeIfRequested(stage.getScene(),
                            "wallet-coins-" + (syncing ? "syncing-" : "") + (int) size[0]);
                });
                JavaFxToolkitExtension.runOnFxThread(stage::hide);
            }
        }
    }

    // A description in the address column is not mistaken for an address, and a cell reused for an address is not muted.
    // The test reads the fill which the text node shows, as the table's own rule for that node wins over a cell style.
    @Test
    void onlyTheNonStandardOutputCellIsShownMuted() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            ViewSnapshots.layout(stage.getScene());
            Map<String, Paint> fillOfText = new HashMap<>();
            view.coinTable().lookupAll(".table-cell").stream()
                    .map(node -> (TableCell<?, ?>) node)
                    .filter(cell -> cell.getText() != null && cell.lookup(".text") instanceof Text)
                    .forEach(cell -> fillOfText.put(cell.getText(), ((Text) cell.lookup(".text")).getFill()));
            Paint muted = fillOfText.get("Non-standard output");
            assertThat(muted).isNotNull();
            assertThat(fillOfText.entrySet())
                    .filteredOn(entry -> !entry.getKey().equals("Non-standard output"))
                    .isNotEmpty()
                    .allSatisfy(entry -> assertThat(entry.getValue()).as(entry.getKey()).isNotEqualTo(muted));
        });
    }

    // BU-06: a context menu request of the platform, here one which a key triggered, opens the copy menu of the selected
    // row too
    @Test
    void aKeyboardContextMenuRequestOfThePlatformOpensTheCopyMenuOfTheSelectedRow() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementController controller = mock(WalletCoinManagementController.class);
        WalletCoinManagementView view = show(model, TAB_SIZES[0], controller);
        WalletUtxoListItem[] selected = new WalletUtxoListItem[1];

        JavaFxToolkitExtension.runOnFxThread(() -> {
            TableView<WalletUtxoListItem> table = view.coinTable();
            table.requestFocus();
            table.getSelectionModel().select(model.getSortedList().stream()
                    .filter(WalletUtxoListItem::isAddressKnown)
                    .findFirst()
                    .orElseThrow());
            selected[0] = table.getSelectionModel().getSelectedItem();
            Bounds bounds = table.localToScreen(table.getBoundsInLocal());
            Event.fireEvent(table, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 10, 10,
                    bounds.getMinX() + 10, bounds.getMinY() + 10, true, null));
        });
        assertThat(view.copyMenu().isShowing()).isTrue();
        assertThat(view.copyAddressAction().isDisable()).isFalse();
        assertThat(view.copyOutputAction().isDisable()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> view.copyAddressAction().fire());
        JavaFxToolkitExtension.runOnFxThread(() -> view.copyOutputAction().fire());

        verify(controller).onCopyAddress(selected[0]);
        verify(controller).onCopyOutput(selected[0]);
        JavaFxToolkitExtension.runOnFxThread(() -> view.copyMenu().hide());
    }

    // The view opens the menu itself for the context menu key and Shift+F10, so the keyboard path does not depend on
    // the platform; a later request of the platform for the same key finds the menu open and changes nothing
    @Test
    void theContextMenuKeyAndShiftF10OpenTheCopyMenuOfTheSelectedRow() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);
        TableView<WalletUtxoListItem> table = view.coinTable();
        AtomicInteger requestsAfterTheFilter = new AtomicInteger();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            table.addEventHandler(ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> requestsAfterTheFilter.incrementAndGet());
            table.requestFocus();
            table.getSelectionModel().select(model.getSortedList().get(0));
        });

        for (KeyEvent key : List.of(keyPressed(KeyCode.CONTEXT_MENU, false), keyPressed(KeyCode.F10, true))) {
            JavaFxToolkitExtension.runOnFxThread(() -> Event.fireEvent(table, key));
            assertThat(view.copyMenu().isShowing()).as(key.getCode().getName()).isTrue();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                Bounds bounds = table.localToScreen(table.getBoundsInLocal());
                Event.fireEvent(table, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 10, 10,
                        bounds.getMinX() + 10, bounds.getMinY() + 10, true, null));
            });
            assertThat(requestsAfterTheFilter.get()).as("the repeated request of the platform").isZero();
            JavaFxToolkitExtension.runOnFxThread(() -> view.copyMenu().hide());
        }
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Event.fireEvent(table, keyPressed(KeyCode.F10, false));
            assertThat(view.copyMenu().isShowing()).as("F10 without Shift").isFalse();
        });
    }

    // The menu opens under the selected row, not at the top of the table, so it is clear which row it serves
    @Test
    void theCopyMenuOpensUnderTheSelectedRow() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);
        TableView<WalletUtxoListItem> table = view.coinTable();
        int index = 1;
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ViewSnapshots.layout(stage.getScene());
            table.requestFocus();
            table.getSelectionModel().select(index);
            Event.fireEvent(table, keyPressed(KeyCode.CONTEXT_MENU, false));
        });
        assertThat(view.copyMenu().isShowing()).isTrue();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            Bounds row = table.lookupAll(".table-row-cell").stream()
                    .filter(node -> node instanceof TableRow<?> tableRow && tableRow.getIndex() == index)
                    .findFirst()
                    .map(node -> node.localToScreen(node.getBoundsInLocal()))
                    .orElseThrow();
            assertThat(view.copyMenu().getAnchorX()).isCloseTo(row.getMinX() + 10, within(1.0));
            assertThat(view.copyMenu().getAnchorY()).isCloseTo(row.getMaxY(), within(1.0));
            view.copyMenu().hide();
        });
    }

    // Shortcut+C is the keyboard path on every platform, also on a Mac keyboard without both keys
    @Test
    void shortcutCCopiesTheOutputOfTheSelectedRow() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementController controller = mock(WalletCoinManagementController.class);
        WalletCoinManagementView view = show(model, TAB_SIZES[0], controller);
        TableView<WalletUtxoListItem> table = view.coinTable();
        boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac");
        KeyEvent shortcutC = new KeyEvent(KeyEvent.KEY_PRESSED, "c", "c", KeyCode.C, false, !mac, false, mac);

        JavaFxToolkitExtension.runOnFxThread(() -> Event.fireEvent(table, shortcutC.copyFor(table, table)));
        verify(controller, never()).onCopyOutput(any());

        WalletUtxoListItem[] selected = new WalletUtxoListItem[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            table.getSelectionModel().select(model.getSortedList().get(0));
            selected[0] = table.getSelectionModel().getSelectedItem();
            Event.fireEvent(table, shortcutC.copyFor(table, table));
        });
        verify(controller).onCopyOutput(selected[0]);
    }

    // The menu tells the user that the shortcut exists. It is text only: an accelerator would act on the whole scene.
    @Test
    void theCopyOutputItemShowsItsShortcut() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);

        String shortcut = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN).getDisplayText();
        assertThat(view.copyOutputShortcutLabel().getText()).isEqualTo(shortcut);
        assertThat(((CustomMenuItem) view.copyOutputAction()).getContent().lookupAll(".label"))
                .contains(view.copyOutputShortcutLabel());
        assertThat(view.copyOutputAction().getAccelerator()).isNull();
    }

    private static KeyEvent keyPressed(KeyCode code, boolean shift) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false, false);
    }

    @Test
    void theCopyMenuOffersOnlyWhatTheSelectedRowHas() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);

        assertThat(view.coinTable().getContextMenu()).isSameAs(view.copyMenu());
        assertThat(view.copyAddressAction().isDisable()).as("no row selected").isTrue();
        assertThat(view.copyOutputAction().isDisable()).as("no row selected").isTrue();

        JavaFxToolkitExtension.runOnFxThread(() -> view.coinTable().getSelectionModel().select(
                model.getSortedList().stream().filter(item -> !item.isAddressKnown()).findFirst().orElseThrow()));
        assertThat(view.copyAddressAction().isDisable()).as("non-standard output").isTrue();
        assertThat(view.copyOutputAction().isDisable()).as("non-standard output").isFalse();
    }

    // A block changes the confirmations of every coin, and the refresh replaces every row as FxBindings does (clear, then
    // add). The selected output stays selected, so the copy menu keeps its row; a row the user deselected stays so.
    @Test
    void aRefreshOfTheCoinsKeepsTheSelectedOutput() {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        model.getListItems().addAll(items());
        WalletCoinManagementView view = show(model, TAB_SIZES[0]);
        TableView<WalletUtxoListItem> table = view.coinTable();
        String output = TAPROOT_COINS.get(0).getTxId() + ":" + TAPROOT_COINS.get(0).getVout();
        JavaFxToolkitExtension.runOnFxThread(() -> table.getSelectionModel().select(model.getSortedList().stream()
                .filter(item -> item.getOutput().equals(output))
                .findFirst()
                .orElseThrow()));

        JavaFxToolkitExtension.runOnFxThread(() -> refreshWithOneMoreConfirmation(model));

        WalletUtxoListItem selected = table.getSelectionModel().getSelectedItem();
        assertThat(selected).isNotNull();
        assertThat(selected.getOutput()).isEqualTo(output);
        assertThat(selected.getNumConfirmations()).isEqualTo(TAPROOT_COINS.get(0).getNumConfirmations() + 1);
        assertThat(view.copyAddressAction().isDisable()).isFalse();
        assertThat(view.copyOutputAction().isDisable()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> table.getSelectionModel().clearSelection());
        JavaFxToolkitExtension.runOnFxThread(() -> refreshWithOneMoreConfirmation(model));
        assertThat(table.getSelectionModel().isEmpty()).as("deselected by the user").isTrue();
    }

    private static void refreshWithOneMoreConfirmation(WalletCoinManagementModel model) {
        List<WalletUtxoListItem> refreshed = model.getListItems().stream()
                .map(WalletUtxoListItem::getUtxo)
                .map(utxo -> new Utxo(utxo.getTxId(), utxo.getVout(), utxo.getAmount(), utxo.getAddress(),
                        utxo.getNumConfirmations() + 1, utxo.isLocked()))
                .map(WalletUtxoListItem::new)
                .toList();
        model.getListItems().clear();
        model.getListItems().addAll(refreshed);
    }

    // As in the wallet tabs: a scroll pane which fits the view to its width and height
    private WalletCoinManagementView show(WalletCoinManagementModel model, double[] size) {
        return show(model, size, mock(WalletCoinManagementController.class));
    }

    private WalletCoinManagementView show(WalletCoinManagementModel model,
                                          double[] size,
                                          WalletCoinManagementController controller) {
        WalletCoinManagementView[] view = new WalletCoinManagementView[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            view[0] = new WalletCoinManagementView(model, controller);
            ScrollPane scrollPane = new ScrollPane(view[0].getRoot());
            scrollPane.setFitToWidth(true);
            scrollPane.setFitToHeight(true);
            stage = ViewSnapshots.show(scrollPane, "bisq-content-bg", size[0], size[1]);
        });
        return view[0];
    }

    private static List<WalletUtxoListItem> items() {
        return TAPROOT_COINS.stream().map(WalletUtxoListItem::new).toList();
    }

    private static boolean isShown(Node node) {
        return node.isVisible() && node.isManaged() && node.getScene() != null;
    }

    private static String placeholderText(TableView<?> table) {
        return ((Label) table.getPlaceholder()).getText();
    }
}
