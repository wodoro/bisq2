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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.review;

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmount;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.MuSigSecurityDepositDisplay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.amount.OfferAmountFormatter;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTakerFunding;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BU-33: the security deposit row and the escrow notice of the take review follow the amount and the price after the
 * review is shown, and the notice fits the review content without moving the last separator. The review is shown at
 * the size of the take offer wizard content (840 x 423); the amounts are illustrative.
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTakeOfferReviewDetailsTest {
    private static final double CONTENT_WIDTH = 840;
    private static final double CONTENT_HEIGHT = 423;
    // The preferred height of the grid before the notice row was added, measured with the same amounts on Linux. Text
    // metrics differ by platform, so it is compared within a pixel.
    private static final double GRID_HEIGHT_BEFORE_THE_NOTICE = 347;
    // The bottom of the last separator before the notice row was added: the 347 px grid centered in the 423 px content
    private static final double LAST_LINE_Y_BEFORE_THE_NOTICE = 385;

    private static final Market USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market ARS = new Market("BTC", "ARS", "Bitcoin", "Argentine Peso");
    // The top margin of the street price notice under the price
    private static final double STREET_PRICE_NOTICE_SPACING = 5;

    private final Observable<TradeAmount> tradeAmount = new Observable<>();
    private final Observable<PriceQuote> priceQuote = new Observable<>();
    private MuSigTakeOfferReviewController controller;
    private MuSigTakeOfferReviewView view;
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
            closeReview();
        }
        Transitions.setSettingsService(null);
    }

    @Test
    void theDepositRowAndTheSellerNoticeFollowAnAmountChange() {
        show(Direction.BUY);
        String depositBefore = onFx(() -> view.securityDepositDetailsLabel().getText());

        JavaFxToolkitExtension.runOnFxThread(() -> tradeAmount.set(amount(1_000_000, 1_000)));

        onFx(() -> {
            assertThat(view.securityDepositDetailsLabel().getText())
                    .isNotEqualTo(depositBefore)
                    .isEqualTo(depositRow(1_000_000));
            assertThat(view.escrowNoticeLabel().getText()).isEqualTo(sellerNotice(1_000_000));
            return null;
        });
    }

    // A price tick which comes with an amount change: the row and the notice keep agreeing
    @Test
    void theDepositRowAndTheSellerNoticeAgreeAfterAnAmountChangeWithAPriceTick() {
        show(Direction.BUY);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            tradeAmount.set(amount(600_000, 700));
            priceQuote.set(PriceQuote.fromFiatPrice(116_666.67, "USD"));
        });

        onFx(() -> {
            assertThat(view.securityDepositDetailsLabel().getText()).isEqualTo(depositRow(600_000));
            assertThat(view.escrowNoticeLabel().getText()).isEqualTo(sellerNotice(600_000));
            return null;
        });
    }

    // A price tick alone re-applies the row and the notice from the taker's amounts in the model, without the amount
    // observer
    @Test
    void aPriceTickAloneReappliesTheDepositRowAndTheSellerNotice() {
        show(Direction.BUY);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.getModel().setTakersBaseSideAmount(Coin.asBtcFromValue(700_000));
            controller.getModel().setTakersQuoteSideAmount(Fiat.fromFaceValue(780, "USD"));
            priceQuote.set(PriceQuote.fromFiatPrice(111_428.57, "USD"));
        });

        onFx(() -> {
            assertThat(view.securityDepositDetailsLabel().getText()).isEqualTo(depositRow(700_000));
            assertThat(view.escrowNoticeLabel().getText()).isEqualTo(sellerNotice(700_000));
            return null;
        });
    }

    @Test
    void aBuyingTakerIsToldThatItLocksItsDeposit() {
        show(Direction.SELL);

        onFx(() -> {
            assertThat(view.escrowNoticeLabel().getText())
                    .isEqualTo(Res.get("muSig.offer.taker.review.escrowNotice.buyer"));
            assertThat(view.escrowNoticeLabel().isManaged()).isTrue();
            return null;
        });
    }

    @Test
    void anAmountWhoseEscrowCannotBeComputedHidesTheNotice() {
        show(Direction.BUY);

        JavaFxToolkitExtension.runOnFxThread(() -> tradeAmount.set(amount(0, 0)));

        onFx(() -> {
            assertThat(view.escrowNoticeLabel().isVisible()).isFalse();
            assertThat(view.escrowNoticeLabel().isManaged()).isFalse();
            return null;
        });
    }

    @Test
    void theRowsAreUnboundWhenTheReviewIsDetached() {
        show(Direction.BUY);

        JavaFxToolkitExtension.runOnFxThread(() -> ((StackPane) view.getRoot().getParent()).getChildren().clear());

        onFx(() -> {
            assertThat(view.securityDepositDetailsLabel().textProperty().isBound()).isFalse();
            assertThat(view.escrowNoticeLabel().textProperty().isBound()).isFalse();
            assertThat(view.escrowNoticeLabel().managedProperty().isBound()).isFalse();
            assertThat(view.streetPriceNotice().managedProperty().isBound()).isFalse();
            return null;
        });
    }

    // The notice row takes the 29 px which the headline margin gave up, so the grid keeps its height and the last
    // separator its position; every text is shown in full
    @Test
    void theNoticeFitsTheReviewForBothRoles() {
        for (Direction makersDirection : Direction.values()) {
            show(makersDirection);
            // The largest amount of the trade limits (a seller notice with the longest number)
            JavaFxToolkitExtension.runOnFxThread(() -> tradeAmount.set(amount(1_234_567_890, 99_999)));

            onFx(() -> {
                ViewSnapshots.layout(stage.getScene());
                GridPane grid = grid();
                assertThat(grid.prefHeight(grid.getWidth())).isCloseTo(GRID_HEIGHT_BEFORE_THE_NOTICE, within(1.0));
                // The English sentence stays on one line, as high as the one line deposit row
                assertThat(view.escrowNoticeLabel().getHeight())
                        .isCloseTo(view.securityDepositDetailsLabel().getHeight(), within(1.0));
                assertThat(labels(grid)).allMatch(ViewSnapshots::isShownInFull);
                assertThat(ViewSnapshots.isInside(lastLine(grid), stage.getScene())).isTrue();
                // The last separator stays where it was before the notice (BU-33)
                assertThat(sceneMaxY(lastLine(grid))).isCloseTo(LAST_LINE_Y_BEFORE_THE_NOTICE, within(1.0));
                ViewSnapshots.writeIfRequested(stage.getScene(), "take-review-escrow-notice-" +
                        (makersDirection.isBuy() ? "seller" : "buyer"));
                return null;
            });
            closeReview();
        }
    }

    // BU-27: the ARS review says under the price that the market price may be a street rate. Other markets keep the
    // layout checked above; the largest review (a selling taker in ARS) still fits the content
    @Test
    void theArsReviewShowsTheStreetPriceNoticeAndStillFits() {
        show(Direction.BUY);
        double usdGridHeight = onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            return grid().getHeight();
        });
        closeReview();
        show(Direction.BUY, ARS);

        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            GridPane grid = grid();
            assertThat(view.streetPriceNotice().isVisible()).isTrue();
            assertThat(view.streetPriceNotice().isManaged()).isTrue();
            // Only the price row grows: by the notice under the price, at most plus its margin (the price
            // row of USD can be a little higher than its details)
            double notice = view.streetPriceNotice().getHeight();
            assertThat(grid.getHeight()).isBetween(usdGridHeight + notice - 1,
                    usdGridHeight + notice + STREET_PRICE_NOTICE_SPACING + 1);
            assertThat(labels(grid)).allMatch(ViewSnapshots::isShownInFull)
                    .anyMatch(label -> label.getText().equals(Res.get("muSig.offer.streetPrice.notice.ARS")));
            // The price and its details stay in the value and details columns of the rows below; the notice starts
            // under the price
            Node depositValue = label(grid, controller.getModel().getFormattedSecurityDepositAsPercent());
            Node priceDetails = label(grid, controller.getModel().getPriceDetails().get());
            assertThat(sceneMinX(view.streetPriceNotice())).isCloseTo(sceneMinX(depositValue), within(1.0));
            assertThat(sceneMinX(priceDetails)).isCloseTo(sceneMinX(view.securityDepositDetailsLabel()), within(1.0));
            assertThat(ViewSnapshots.isInside(lastLine(grid), stage.getScene())).isTrue();
            ViewSnapshots.writeIfRequested(stage.getScene(), "take-review-street-price-notice-ars-seller");
            return null;
        });
    }

    @Test
    void aUsdReviewHasNoStreetPriceNotice() {
        show(Direction.BUY);

        onFx(() -> {
            assertThat(view.streetPriceNotice().isVisible()).isFalse();
            assertThat(view.streetPriceNotice().isManaged()).isFalse();
            return null;
        });
    }

    @Test
    void withoutTheNoticeTheGridIsOneRowShorter() {
        show(Direction.BUY);
        double[] withNotice = new double[2];
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            withNotice[0] = grid().prefHeight(grid().getWidth());
            withNotice[1] = view.escrowNoticeLabel().getHeight();
            return null;
        });

        JavaFxToolkitExtension.runOnFxThread(() -> tradeAmount.set(amount(0, 0)));

        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            // The notice row is gone; a GridPane keeps the vertical gap of a row whose node is not managed
            assertThat(grid().prefHeight(grid().getWidth())).isCloseTo(withNotice[0] - withNotice[1], within(1.0));
            assertThat(labels(grid())).allMatch(ViewSnapshots::isShownInFull);
            return null;
        });
    }

    // Translations which are longer than the English texts wrap instead of being cut. The largest review, a selling
    // taker in ARS, still fits the content from the headline to the last separator when both wrapping texts, the
    // escrow sentence and the street price notice, are about 40 % longer than English, as German texts often are.
    @Test
    void longerTranslationsOfTheNoticesWrapAndStillFit() {
        show(Direction.BUY, ARS);
        String escrowNotice = onFx(() -> longer(view.escrowNoticeLabel().getText()));
        String streetPriceNotice = onFx(() -> longer(streetPriceNoticeLabel().getText()));
        double streetPriceNoticeHeight = onFx(() -> streetPriceNoticeLabel().getHeight());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.getModel().setEscrowNotice(escrowNotice);
            controller.getModel().getStreetPriceNotice().set(streetPriceNotice);
        });

        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            GridPane grid = grid();
            assertThat(view.escrowNoticeLabel().getText()).isEqualTo(escrowNotice);
            assertThat(streetPriceNoticeLabel().getText()).isEqualTo(streetPriceNotice);
            assertThat(view.escrowNoticeLabel().getHeight())
                    .isGreaterThan(view.securityDepositDetailsLabel().getHeight() * 1.5);
            // Under the price the notice has the width of three columns, so the longer text keeps two lines
            assertThat(streetPriceNoticeLabel().getHeight()).isCloseTo(streetPriceNoticeHeight, within(1.0));
            assertThat(labels(grid)).allMatch(ViewSnapshots::isShownInFull);
            assertThat(ViewSnapshots.isInside(headline(grid), stage.getScene())).isTrue();
            assertThat(ViewSnapshots.isInside(lastLine(grid), stage.getScene())).isTrue();
            ViewSnapshots.writeIfRequested(stage.getScene(), "take-review-notices-wrapped-ars-seller");
            return null;
        });
    }

    private void show(Direction makersDirection) {
        show(makersDirection, USD);
    }

    private void show(Direction makersDirection, Market market) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
            when(serviceProvider.getWalletService()).thenReturn(Optional.empty());
            TakeOfferUseCase takeOfferUseCase = mock(TakeOfferUseCase.class, RETURNS_DEEP_STUBS);
            var amountService = takeOfferUseCase.getAmountService();
            var priceService = takeOfferUseCase.getPriceService();
            boolean isArs = market.equals(ARS);
            tradeAmount.set(isArs ? new TradeAmount(Coin.asBtcFromValue(448_858), Fiat.fromFaceValue(600_000, "ARS"))
                    : amount(448_858, 500));
            priceQuote.set(isArs ? PriceQuote.fromFiatPrice(133_672_704, "ARS")
                    : PriceQuote.fromFiatPrice(111_393.92, "USD"));
            doReturn(tradeAmount).when(amountService).fixTradeAmountObservable();
            when(amountService.getFixTradeAmount()).thenAnswer(invocation -> tradeAmount.get());
            doReturn(priceQuote).when(priceService).priceQuoteObservable();
            doReturn(new Observable<>(0d)).when(priceService).priceDeviationObservable();
            when(priceService.getPriceQuote()).thenAnswer(invocation -> priceQuote.get());
            when(priceService.getMarketPriceQuote()).thenAnswer(invocation -> priceQuote.get());
            when(priceService.getPriceDeviation()).thenReturn(0d);

            controller = new MuSigTakeOfferReviewController(serviceProvider, takeOfferUseCase, visible -> {
            }, target -> {
            });
            view = (MuSigTakeOfferReviewView) controller.getView();
            controller.init(offer(makersDirection, market));
            Region root = view.getRoot();
            root.setMinHeight(CONTENT_HEIGHT);
            root.setMaxHeight(CONTENT_HEIGHT);
            stage = ViewSnapshots.show(root, "bisq-content-bg", CONTENT_WIDTH, CONTENT_HEIGHT);
        });
    }

    private static MuSigOffer offer(Direction makersDirection) {
        return offer(makersDirection, USD);
    }

    private static MuSigOffer offer(Direction makersDirection, Market market) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getDirection()).thenReturn(makersDirection);
        when(offer.getTakersDirection()).thenReturn(makersDirection.mirror());
        when(offer.getTakersDisplayDirection()).thenReturn(makersDirection.mirror());
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.25)));
        when(offer.getPriceSpec()).thenReturn(new MarketPriceSpec());
        return offer;
    }

    private static TradeAmount amount(long sats, long usd) {
        return new TradeAmount(Coin.asBtcFromValue(sats), Fiat.fromFaceValue(usd, "USD"));
    }

    private static String depositRow(long sats) {
        return MuSigSecurityDepositDisplay.formatAmount(Coin.asBtcFromValue(
                MuSigSecurityDeposits.compute(offer(Direction.BUY), sats).getSellerSecurityDeposit()));
    }

    private static String sellerNotice(long sats) {
        long total = MuSigTakerFunding.escrow(offer(Direction.BUY), sats).totalSats();
        return Res.get("muSig.offer.taker.review.escrowNotice.seller",
                OfferAmountFormatter.formatDepositAmountAsBTC(Coin.asBtcFromValue(total)));
    }

    private GridPane grid() {
        return (GridPane) view.getRoot().getChildrenUnmodifiable().get(0);
    }

    // The headline is the first node of the grid
    private static Node headline(GridPane grid) {
        return grid.getChildren().get(0);
    }

    private static Node lastLine(GridPane grid) {
        List<Node> lines = List.copyOf(grid.lookupAll(".separator-line"));
        return lines.get(lines.size() - 1);
    }

    private static double sceneMinX(Node node) {
        return node.localToScene(node.getBoundsInLocal()).getMinX();
    }

    private static double sceneMaxY(Node node) {
        return node.localToScene(node.getBoundsInLocal()).getMaxY();
    }

    // The English text plus its first 40 %
    private static String longer(String english) {
        return english + " " + english.substring(0, (int) (english.length() * 0.4));
    }

    // Detaches the review before its window closes, as the wizard does when it leaves the step: closing the window
    // alone keeps the controller observing the shared amount and price
    private void closeReview() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            if (view.getRoot().getParent() instanceof StackPane container) {
                container.getChildren().clear();
            }
            stage.close();
        });
        stage = null;
    }

    private static Labeled label(Node node, String text) {
        return labels(node).stream().filter(label -> label.getText().equals(text)).findFirst().orElseThrow();
    }

    private Labeled streetPriceNoticeLabel() {
        return (Labeled) view.streetPriceNotice().getChildren().get(1);
    }

    private static List<Labeled> labels(Node node) {
        List<Labeled> labels = new ArrayList<>();
        collect(node, labels);
        return labels.stream().filter(Node::isVisible).filter(label -> label.getText() != null && !label.getText().isEmpty()).toList();
    }

    private static void collect(Node node, List<Labeled> labels) {
        if (node instanceof Labeled labeled) {
            labels.add(labeled);
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collect(child, labels));
        }
    }

    private static <T> T onFx(java.util.concurrent.Callable<T> task) {
        List<T> result = new ArrayList<>(1);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            try {
                result.add(task.call());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return result.get(0);
    }
}
