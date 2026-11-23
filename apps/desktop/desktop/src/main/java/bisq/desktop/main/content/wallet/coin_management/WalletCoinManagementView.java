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

import bisq.desktop.common.view.View;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.controls.DropdownMenuItem;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.components.table.RichTableView;
import bisq.i18n.Res;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Callback;

import javax.annotation.Nullable;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

// Read only: the list shows the coins of the wallet and offers no action on them except copying their address or output
public class WalletCoinManagementView extends View<VBox, WalletCoinManagementModel, WalletCoinManagementController> {
    private static final String MUTED_STYLE = "wallet-coin-description";
    private static final KeyCombination COPY_OUTPUT = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);

    private final RichTableView<WalletUtxoListItem> richTableView;
    private final Label introLabel, syncingLabel, copyOutputShortcutLabel;
    private final ContextMenu copyMenu;
    private final DropdownMenuItem copyAddressItem, copyOutputItem;
    // A refresh of the UTXOs, about once a block, replaces every row (clear, then add), which clears the selection.
    // The output of the selected row is kept across it and selected again, so the copy menu keeps its row.
    @Nullable
    private String selectedOutput;
    private final ChangeListener<WalletUtxoListItem> selectedItemListener = (observable, oldItem, newItem) ->
            rememberSelectedOutput(oldItem, newItem);
    private final ListChangeListener<WalletUtxoListItem> reselectAfterRefresh = change -> selectRememberedOutput();
    private final EventHandler<KeyEvent> copyKeyHandler = this::onCopyKey;
    private final EventHandler<ContextMenuEvent> repeatedMenuRequestFilter = this::consumeRepeatedMenuRequest;

    public WalletCoinManagementView(WalletCoinManagementModel model, WalletCoinManagementController controller) {
        super(new VBox(10), model, controller);

        introLabel = new Label(Res.get("wallet.coinManagement.intro"));
        introLabel.setWrapText(true);
        introLabel.getStyleClass().addAll("normal-text", "text-fill-grey-dimmed");

        syncingLabel = new Label(Res.get("wallet.coinManagement.syncing"));
        syncingLabel.setWrapText(true);
        // The same warning color as the sync line of the password card: one state, one level of urgency
        syncingLabel.getStyleClass().addAll("normal-text", "bisq-text-yellow");
        // The table takes the height of the tab, and the box would shrink a wrapped line to one cut line to make room
        introLabel.setMinHeight(Region.USE_PREF_SIZE);
        syncingLabel.setMinHeight(Region.USE_PREF_SIZE);

        richTableView = new RichTableView<>(model.getSortedList(), Res.get("wallet.coinManagement.headline"));
        richTableView.getTableView().setPlaceholderText(Res.get("wallet.coinManagement.empty"));
        configTableView();

        // The tooltip of a cut cell needs a mouse and its text cannot be copied, so the full address and output are
        // also reachable from the context menu of the selected row: a right click selects its row, and the view itself
        // opens the menu for the row selected with the arrow keys on the context menu key or Shift+F10, so it does not
        // depend on the platform's own context menu request (macOS has neither key). Shortcut+C copies the output of
        // the selected row on every platform.
        copyAddressItem = new DropdownMenuItem(new Label(Res.get("wallet.coinManagement.copyAddress")));
        // The item shows the shortcut as text only. A menu accelerator would add Shortcut+C to the whole scene, where it
        // would fire next to the table's own handler and take the key from text fields; a custom item does not render
        // an accelerator anyway.
        copyOutputShortcutLabel = new Label(COPY_OUTPUT.getDisplayText());
        copyOutputShortcutLabel.getStyleClass().add("text-fill-grey-dimmed");
        Region shortcutSpacer = new Region();
        HBox.setHgrow(shortcutSpacer, Priority.ALWAYS);
        HBox copyOutputContent = new HBox(20, new Label(Res.get("wallet.coinManagement.copyOutput")), shortcutSpacer,
                copyOutputShortcutLabel);
        copyOutputContent.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(copyOutputContent, Priority.ALWAYS);
        copyOutputItem = new DropdownMenuItem(copyOutputContent);
        copyMenu = new ContextMenu(copyAddressItem, copyOutputItem);
        copyMenu.getStyleClass().add("dropdown-menu-popup");

        root.getChildren().addAll(introLabel, syncingLabel, richTableView);
        VBox.setMargin(introLabel, new Insets(0, 0, 10, 0));
        root.setPadding(new Insets(0, 40, 40, 40));
    }

    @Override
    protected void onViewAttached() {
        richTableView.initialize();
        TableView<WalletUtxoListItem> table = richTableView.getTableView();
        table.setContextMenu(copyMenu);
        copyAddressItem.disableProperty().bind(Bindings.createBooleanBinding(
                () -> selectedItem().filter(WalletUtxoListItem::isAddressKnown).isEmpty(),
                table.getSelectionModel().selectedItemProperty()));
        copyOutputItem.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        copyAddressItem.setOnAction(e -> selectedItem().ifPresent(controller::onCopyAddress));
        copyOutputItem.setOnAction(e -> selectedItem().ifPresent(controller::onCopyOutput));
        table.getSelectionModel().selectedItemProperty().addListener(selectedItemListener);
        table.getItems().addListener(reselectAfterRefresh);
        table.addEventHandler(KeyEvent.KEY_PRESSED, copyKeyHandler);
        table.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, repeatedMenuRequestFilter);
        syncingLabel.visibleProperty().bind(model.getWalletSyncing());
        syncingLabel.managedProperty().bind(model.getWalletSyncing());
    }

    @Override
    protected void onViewDetached() {
        copyMenu.hide();
        TableView<WalletUtxoListItem> table = richTableView.getTableView();
        table.setContextMenu(null);
        copyAddressItem.disableProperty().unbind();
        copyOutputItem.disableProperty().unbind();
        copyAddressItem.setOnAction(null);
        copyOutputItem.setOnAction(null);
        table.getSelectionModel().selectedItemProperty().removeListener(selectedItemListener);
        table.getItems().removeListener(reselectAfterRefresh);
        table.removeEventHandler(KeyEvent.KEY_PRESSED, copyKeyHandler);
        table.removeEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, repeatedMenuRequestFilter);
        selectedOutput = null;
        richTableView.dispose();
        syncingLabel.visibleProperty().unbind();
        syncingLabel.managedProperty().unbind();
    }

    TableView<WalletUtxoListItem> coinTable() {
        return richTableView.getTableView();
    }

    Node syncingInfo() {
        return syncingLabel;
    }

    Label introLabel() {
        return introLabel;
    }

    ContextMenu copyMenu() {
        return copyMenu;
    }

    MenuItem copyAddressAction() {
        return copyAddressItem;
    }

    MenuItem copyOutputAction() {
        return copyOutputItem;
    }

    Label copyOutputShortcutLabel() {
        return copyOutputShortcutLabel;
    }

    private void onCopyKey(KeyEvent event) {
        Optional<WalletUtxoListItem> selected = selectedItem();
        if (selected.isEmpty()) {
            return;
        }
        if (event.getCode() == KeyCode.CONTEXT_MENU || (event.getCode() == KeyCode.F10 && event.isShiftDown())) {
            showCopyMenuAtSelectedRow();
            event.consume();
        } else if (COPY_OUTPUT.match(event)) {
            controller.onCopyOutput(selected.get());
            event.consume();
        }
    }

    // Windows and Linux may send their own request for the same key after the view opened the menu
    private void consumeRepeatedMenuRequest(ContextMenuEvent event) {
        if (event.isKeyboardTrigger() && copyMenu.isShowing()) {
            event.consume();
        }
    }

    // Under the selected row if it is shown, else at the top of the table
    private void showCopyMenuAtSelectedRow() {
        if (copyMenu.isShowing()) {
            return;
        }
        TableView<WalletUtxoListItem> table = richTableView.getTableView();
        int index = table.getSelectionModel().getSelectedIndex();
        Optional<Bounds> rowBounds = table.lookupAll(".table-row-cell").stream()
                .filter(node -> node instanceof TableRow<?> row && row.getIndex() == index && row.isVisible())
                .findFirst()
                .map(row -> row.localToScreen(row.getBoundsInLocal()));
        Bounds tableBounds = table.localToScreen(table.getBoundsInLocal());
        if (rowBounds.isPresent()) {
            copyMenu.show(table, rowBounds.get().getMinX() + 10, rowBounds.get().getMaxY());
        } else if (tableBounds != null) {
            copyMenu.show(table, tableBounds.getMinX() + 10, tableBounds.getMinY() + 10);
        }
    }

    // A row which is still listed was deselected by the user; a row which is gone was removed by a refresh
    private void rememberSelectedOutput(@Nullable WalletUtxoListItem oldItem, @Nullable WalletUtxoListItem newItem) {
        if (newItem != null) {
            selectedOutput = newItem.getOutput();
        } else if (oldItem != null && richTableView.getTableView().getItems().contains(oldItem)) {
            selectedOutput = null;
        }
    }

    // Each item of a refresh is new, as a block changes the confirmations of every coin, so the row is found by its
    // output (txid:vout)
    private void selectRememberedOutput() {
        TableView<WalletUtxoListItem> table = richTableView.getTableView();
        if (selectedOutput == null || !table.getSelectionModel().isEmpty()) {
            return;
        }
        table.getItems().stream()
                .filter(item -> item.getOutput().equals(selectedOutput))
                .findFirst()
                .ifPresent(item -> table.getSelectionModel().select(item));
    }

    private Optional<WalletUtxoListItem> selectedItem() {
        return Optional.ofNullable(richTableView.getTableView().getSelectionModel().getSelectedItem());
    }

    private void configTableView() {
        richTableView.getColumns().add(new BisqTableColumn.Builder<WalletUtxoListItem>()
                .title(Res.get("wallet.coinManagement.address"))
                .minWidth(150)
                .left()
                .valueSupplier(WalletUtxoListItem::getAddress)
                .setCellFactory(cutInTheMiddle(WalletUtxoListItem::getAddress, item -> !item.isAddressKnown()))
                .build());

        richTableView.getColumns().add(new BisqTableColumn.Builder<WalletUtxoListItem>()
                .title(Res.get("wallet.coinManagement.output"))
                .minWidth(150)
                .left()
                .valueSupplier(WalletUtxoListItem::getOutput)
                .setCellFactory(cutInTheMiddle(WalletUtxoListItem::getOutput, item -> false))
                .build());

        richTableView.getColumns().add(new BisqTableColumn.Builder<WalletUtxoListItem>()
                .title(Res.get("wallet.coinManagement.amount"))
                .minWidth(120)
                .valueSupplier(WalletUtxoListItem::getAmountAsString)
                .comparator(Comparator.comparing(WalletUtxoListItem::getAmount))
                .sortType(TableColumn.SortType.DESCENDING)
                .build());

        richTableView.getColumns().add(new BisqTableColumn.Builder<WalletUtxoListItem>()
                .title(Res.get("wallet.coinManagement.confirmations"))
                .minWidth(120)
                .valueSupplier(WalletUtxoListItem::getNumConfirmationsAsString)
                .comparator(Comparator.comparingInt(WalletUtxoListItem::getNumConfirmations))
                .sortType(TableColumn.SortType.DESCENDING)
                .right()
                .build());

        richTableView.getColumns().add(new BisqTableColumn.Builder<WalletUtxoListItem>()
                .title(Res.get("wallet.coinManagement.status"))
                .minWidth(100)
                .left()
                .valueSupplier(WalletUtxoListItem::getStatus)
                .build());
    }

    // An address or an output is a long string without spaces; its start and its end tell it apart. A muted cell holds
    // a description instead of a value, such as "Non-standard output".
    private static Callback<TableColumn<WalletUtxoListItem, WalletUtxoListItem>, TableCell<WalletUtxoListItem, WalletUtxoListItem>> cutInTheMiddle(
            Function<WalletUtxoListItem, String> textSupplier,
            Predicate<WalletUtxoListItem> muted) {
        return column -> new TableCell<>() {
            private final BisqTooltip tooltip = new BisqTooltip();

            {
                setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
            }

            @Override
            protected void updateItem(WalletUtxoListItem item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove(MUTED_STYLE);
                if (item != null && !empty) {
                    if (muted.test(item)) {
                        getStyleClass().add(MUTED_STYLE);
                    }
                    String text = textSupplier.apply(item);
                    setText(text);
                    tooltip.setText(text);
                    setTooltip(tooltip);
                } else {
                    setText("");
                    setTooltip(null);
                }
            }
        };
    }
}
