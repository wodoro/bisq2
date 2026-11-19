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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

// BU-43: the history tab lists the closed MuSig trades
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigHistoryControllerTest {
    @Test
    void theHistoryListsTheClosedTradesAndFollowsLaterCloses() throws Exception {
        MuSigClosedTrade first = MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice");
        MuSigClosedTrade later = MuSigHistoryTestTrades.closedTrade("offer-2", MuSigTradeState.FAILED,
                Optional.empty(), "bob");
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(first);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryModel model = controller.getModel();
            assertThat(model.getListItems()).extracting(MuSigTradeHistoryListItem::getPeersUserName)
                    .containsExactly("alice");

            closedTrades.add(later);
            closedTrades.add(later);

            assertThat(model.getListItems()).extracting(MuSigTradeHistoryListItem::getPeersUserName)
                    .containsExactlyInAnyOrder("alice", "bob");
            controller.onDeactivate();
            assertThat(model.getListItems()).isEmpty();
        });
    }

    @Test
    void theSearchFiltersTheTradesAndTheTextSaysWhyTheTableIsEmpty() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryModel model = controller.getModel();
            assertThat(model.getPlaceholderText().get()).isEqualTo(Res.get("muSig.trade.history.noTrades"));

            try {
                closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                        Optional.of(1_800_000_000_000L), "alice"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            controller.applySearchPredicate("  ALI ");
            assertThat(model.getFilteredListItems()).hasSize(1);

            controller.applySearchPredicate("nobody");
            assertThat(model.getFilteredListItems()).isEmpty();
            assertThat(model.getPlaceholderText().get()).isEqualTo(Res.get("muSig.trade.history.noMatchingTrades"));
            controller.onDeactivate();
        });
    }

    // One stored trade which cannot be shown must not hide the others
    @Test
    void aTradeWhichCannotBeShownDoesNotHideTheOthers() throws Exception {
        MuSigClosedTrade good = MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice");
        // The trade of a test closed trade is a spy already
        MuSigClosedTrade unreadable = MuSigHistoryTestTrades.closedTrade("offer-2", MuSigTradeState.FAILED,
                Optional.empty(), "bob");
        doThrow(new IllegalStateException("broken contract")).when(unreadable.trade()).getContract();
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(unreadable);
        closedTrades.add(good);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();

            assertThat(controller.getModel().getListItems()).extracting(MuSigTradeHistoryListItem::getPeersUserName)
                    .containsExactly("alice");
            controller.onDeactivate();
        });
    }

    // The close of a trade runs on another thread, so its update reaches the UI thread later. When the user left the
    // tab in between, the cleared list stays empty.
    @Test
    void aCloseWhichArrivesAfterTheTabWasLeftIsNotListed() throws Exception {
        MuSigClosedTrade closedTrade = MuSigHistoryTestTrades.closedTrade("offer-1",
                MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(1_800_000_000_000L), "alice");
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        MuSigHistoryController[] controller = new MuSigHistoryController[1];

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller[0] = new MuSigHistoryController(closedTrades);
            controller[0].onActivate();
            // The UI thread is busy with this task, so the update of the close waits until the tab was left
            Thread closer = new Thread(() -> closedTrades.add(closedTrade));
            closer.start();
            try {
                closer.join();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            controller[0].onDeactivate();
        });

        assertThat(controller[0].getModel().getListItems()).isEmpty();
    }

    @Test
    void aTableWithRowsShowsNoPlaceholderText() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice"));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            controller.applySearchPredicate("nobody");
            controller.applySearchPredicate("");

            assertThat(controller.getModel().getPlaceholderText().get()).isEmpty();
            controller.onDeactivate();
        });
    }
}
