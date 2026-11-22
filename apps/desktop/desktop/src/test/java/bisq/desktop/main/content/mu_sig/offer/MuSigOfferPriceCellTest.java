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

package bisq.desktop.main.content.mu_sig.offer;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.AccessibleAttribute;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-23#2: the marker of an own offer outside the price bound, in the price cell of the offerbook and of My offers
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigOfferPriceCellTest {
    // Tooltip.install keeps the tooltip of a node in its properties under this key
    private static final String TOOLTIP_PROPERTY_KEY = "javafx.scene.control.Tooltip";
    private static final String PRICE_TOOLTIP = "Fixed price";

    private final SimpleBooleanProperty ownOfferPriceOutsideBound = new SimpleBooleanProperty();

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aRowInsideTheBoundShowsThePriceTypeIconAndThePriceTooltipOnly() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            HBox cellContent = renderPriceCell();

            assertThat(marker(cellContent).isVisible()).isFalse();
            assertThat(marker(cellContent).isManaged()).isFalse();
            assertThat(priceTypeIcon(cellContent).isVisible()).isTrue();
            assertThat(cellTooltip(cellContent).getText()).isEqualTo(PRICE_TOOLTIP);
        });
    }

    // The marker has no tooltip of its own: the tooltip of the cell would compete with it. The cell tooltip leads with
    // the bound text while the marker shows, and the marker takes the place of the price type icon.
    @Test
    void aMarkedRowExplainsTheMarkerInTheCellTooltipAndToAScreenReader() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            HBox cellContent = renderPriceCell();

            ownOfferPriceOutsideBound.set(true);

            Label marker = marker(cellContent);
            assertThat(marker.isVisible()).isTrue();
            assertThat(marker.isManaged()).isTrue();
            assertThat(marker.getTooltip()).isNull();
            assertThat(marker.getAccessibleText()).isEqualTo(MuSigOfferUtil.getPriceOutsideBoundTooltip());
            assertThat(priceTypeIcon(cellContent).isVisible()).isFalse();
            assertThat(priceTypeIcon(cellContent).isManaged()).isFalse();
            assertThat(cellTooltip(cellContent).getText())
                    .startsWith(MuSigOfferUtil.getPriceOutsideBoundTooltip())
                    .endsWith(PRICE_TOOLTIP);

            ownOfferPriceOutsideBound.set(false);

            assertThat(marker.isVisible()).isFalse();
            assertThat(cellTooltip(cellContent).getText()).isEqualTo(PRICE_TOOLTIP);
        });
    }

    // A screen reader reads the TEXT attribute of the table cell; the accessible text of the marker inside the graphic
    // does not reach it
    @Test
    void aScreenReaderReadsTheBoundTextOfAMarkedCell() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            HBox cellContent = renderPriceCell();
            TableCell<?, ?> cell = (TableCell<?, ?>) cellContent.getParent();
            assertThat(cell.queryAccessibleAttribute(AccessibleAttribute.TEXT)).isNull();

            ownOfferPriceOutsideBound.set(true);

            assertThat(cell.queryAccessibleAttribute(AccessibleAttribute.TEXT)).isEqualTo(
                    "200000.00 BTC/USD +79.54%. " + MuSigOfferUtil.getPriceOutsideBoundTooltip());

            ownOfferPriceOutsideBound.set(false);

            assertThat(cell.queryAccessibleAttribute(AccessibleAttribute.TEXT)).isNull();
        });
    }

    // The list item updates its price texts before the marker on a market price update, and nothing else re-renders
    // the row of an own offer, so the texts must change with the marker
    @Test
    void thePercentageChangesTogetherWithTheMarker() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigOfferListItem item = priceItem();
            when(item.getFormattedPercentagePrice()).thenReturn("+42.86%");
            HBox cellContent = renderPriceCell(item);
            assertThat(percentage(cellContent).getText()).isEqualTo("+42.86%");

            when(item.getFormattedPercentagePrice()).thenReturn("+79.54%");
            ownOfferPriceOutsideBound.set(true);

            assertThat(percentage(cellContent).getText()).isEqualTo("+79.54%");
        });
    }

    private HBox renderPriceCell() {
        return renderPriceCell(priceItem());
    }

    private MuSigOfferListItem priceItem() {
        MuSigOfferListItem item = mock(MuSigOfferListItem.class);
        when(item.getPriceWithCodeString()).thenReturn("200000.00 BTC/USD");
        when(item.isHasFixPrice()).thenReturn(true);
        when(item.getFormattedPercentagePrice()).thenReturn("+79.54%");
        when(item.getPriceTooltip()).thenReturn(PRICE_TOOLTIP);
        when(item.getOwnOfferPriceOutsideBound()).thenReturn(ownOfferPriceOutsideBound);
        when(item.getPriceOutsideBoundAccessibleText()).thenCallRealMethod();
        return item;
    }

    private HBox renderPriceCell(MuSigOfferListItem item) {
        TableView<MuSigOfferListItem> table = new TableView<>();
        TableColumn<MuSigOfferListItem, MuSigOfferListItem> column = new TableColumn<>();
        column.setCellValueFactory(features -> new ReadOnlyObjectWrapper<>(features.getValue()));
        column.setCellFactory(MuSigOfferUtil.getPriceCellFactory());
        column.setPrefWidth(300);
        table.getColumns().add(column);
        table.getItems().add(item);
        new Scene(table, 400, 200);
        table.applyCss();
        table.layout();

        return (HBox) table.lookup("." + MuSigOfferUtil.PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS).getParent();
    }

    private static Label marker(HBox cellContent) {
        return (Label) cellContent.lookup("." + MuSigOfferUtil.PRICE_OUTSIDE_BOUND_MARKER_STYLE_CLASS);
    }

    // The price type icon (lock or chart) is the label right after the price
    private static Label priceTypeIcon(HBox cellContent) {
        Node node = cellContent.getChildren().get(1);
        assertThat(node).isInstanceOf(Label.class).isNotSameAs(marker(cellContent));
        return (Label) node;
    }

    // The percentage is the last label of the cell
    private static Label percentage(HBox cellContent) {
        return (Label) cellContent.getChildren().get(cellContent.getChildren().size() - 1);
    }

    private static Tooltip cellTooltip(HBox cellContent) {
        Object tooltip = cellContent.getProperties().get(TOOLTIP_PROPERTY_KEY);
        assertThat(tooltip).isInstanceOf(Tooltip.class);
        return (Tooltip) tooltip;
    }
}
