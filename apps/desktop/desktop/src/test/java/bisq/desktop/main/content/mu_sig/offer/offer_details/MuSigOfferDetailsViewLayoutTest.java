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

package bisq.desktop.main.content.mu_sig.offer.offer_details;

import bisq.common.market.Market;
import bisq.common.monetary.Monetary;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.OfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeOfferAmounts;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ScrollPane;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The offer details need an offer in the offerbook, which the UI harness cannot create without a network. This test
 * shows the popup at the overlay size with a range offer, the widest fee value, and checks that the trade fee row
 * renders its markup. The amounts, price and payment method are illustrative; the fee and deposit texts come from
 * the same keys and formatters as in the app.
 */
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigOfferDetailsViewLayoutTest {
    private static final double OVERLAY_WIDTH = 920;
    private static final double OVERLAY_HEIGHT = 550;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void theTradeFeeRowShowsTheFeeAndTheRoleOfTheViewer() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigOffer offer = mock(MuSigOffer.class);
            when(offer.getMarket()).thenReturn(new Market("BTC", "USD", "Bitcoin", "US Dollar"));
            when(offer.getDirection()).thenReturn(Direction.SELL);
            OfferAmounts amounts = new RangeOfferAmounts(
                    new RangeAmount(Monetary.from(200_000, "BTC"), Monetary.from(1_000_000, "BTC")),
                    new RangeAmount(Monetary.from(1_800_000, "USD"), Monetary.from(9_000_000, "USD")));
            String feeLine = MuSigOfferDetailsHelper.formatTradeFeeLine(offer, Optional.of(amounts), false);
            String fee = MuSigOfferDetailsHelper.formatTradeFee(offer, Optional.of(amounts), false,
                    MuSigTradeFee.SCHEDULE);

            MuSigOfferDetailsModel model = new MuSigOfferDetailsModel();
            model.setDirection(Res.get("muSig.offer.details.direction.sell"));
            model.setBaseSideCurrencyCode("BTC");
            model.setQuoteSideCurrencyCode("USD");
            model.setBaseSideAmount(Res.get("muSig.offer.details.baseSideRangeAmount", "0.00200000", "0.01000000", "BTC"));
            model.setQuoteSideAmount(Res.get("muSig.offer.details.quoteSideRangeAmount", "180.00", "900.00", "USD"));
            model.setPrice(Res.get("muSig.offer.details.price", "90,000.00", "BTC/USD"));
            model.setPriceDetails(Res.get("muSig.offer.details.priceDetails.marketPrice"));
            model.setTakerSidePaymentMethodDescription(Res.get("muSig.offer.details.quoteSidePaymentMethodDescription"));
            model.setTakerSidePaymentMethods("Zelle");
            model.setId("4a1b2c3d-5e6f-7a8b-9c0d-1e2f3a4b5c6d");
            model.setDate("Nov 18, 2026, 2:35 PM");
            model.setSecurityDeposit(Res.get("muSig.offer.details.securityDeposit.rangeAmount",
                    "25%", "0.00050000", "0.00250000", "BTC"));
            model.setFee(feeLine);
            MuSigOfferDetailsView view = new MuSigOfferDetailsView(model, mock(MuSigOfferDetailsController.class));

            Stage stage = ViewSnapshots.show(view.getRoot(), "popup-bg", OVERLAY_WIDTH, OVERLAY_HEIGHT);
            try {
                List<String> flows = textFlows(view.getRoot()).stream()
                        .map(MuSigOfferDetailsViewLayoutTest::shownText)
                        .toList();
                assertThat(flows).noneMatch(text -> text.contains("<") || text.contains("style="));
                assertThat(flows).contains(fee + " (your trade fee if you take this offer)");
                ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-offer-details");
            } finally {
                stage.hide();
            }
        });
    }

    private static String shownText(TextFlow textFlow) {
        return textFlow.getChildren().stream()
                .filter(Text.class::isInstance)
                .map(node -> ((Text) node).getText())
                .collect(Collectors.joining());
    }

    private static List<TextFlow> textFlows(Node node) {
        List<TextFlow> textFlows = new ArrayList<>();
        if (node instanceof TextFlow textFlow) {
            textFlows.add(textFlow);
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> textFlows.addAll(textFlows(child)));
        }
        if (node instanceof ScrollPane scrollPane && scrollPane.getContent() != null) {
            textFlows.addAll(textFlows(scrollPane.getContent()));
        }
        return textFlows;
    }
}
