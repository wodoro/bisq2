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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.trade_apps.overview;

import bisq.account.protocol_type.TradeProtocolType;
import bisq.common.application.DevMode;
import bisq.common.data.Pair;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import javafx.scene.Node;
import javafx.scene.control.Button;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@ExtendWith(JavaFxToolkitExtension.class)
class TradeOverviewViewTest {
    @Test
    void theMuSigCardSaysComingSoonAndNamesAReleaseOnlyWhileMuSigDoesNotRun() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ProtocolListItem muSig = new ProtocolListItem(TradeAppsAttributes.Type.MU_SIG,
                    NavigationTarget.MU_SIG_PROTOCOL,
                    TradeProtocolType.MU_SIG,
                    new Pair<>(10000L, 700000L),
                    "Q1/26");
            TradeOverviewModel model = new TradeOverviewModel(List.of(muSig), List.of());
            TradeOverviewView view = new TradeOverviewView(model, mock(TradeOverviewController.class));
            view.onViewAttached();

            assertThat(view.muSigUpcomingNodes()).hasSize(2).allMatch(Node::isVisible).allMatch(Node::isManaged);

            model.getMuSigRuns().set(true);
            // Hidden nodes leave no gap: they take no space in the layout
            assertThat(view.muSigUpcomingNodes()).noneMatch(Node::isVisible).noneMatch(Node::isManaged);

            model.getMuSigRuns().set(false);
            assertThat(view.muSigUpcomingNodes()).allMatch(Node::isVisible).allMatch(Node::isManaged);

            view.onViewDetached();
        });
    }

    // Dev mode: the card button switches MuSig on and off. Deactivate is outlined, Activate is the filled default button.
    @Test
    void theMuSigButtonIsOutlinedOnlyWhileItDeactivates() {
        DevMode.setDevMode(true);
        try {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                TradeOverviewModel model = new TradeOverviewModel(List.of(muSigItem("")), List.of());
                TradeOverviewView view = new TradeOverviewView(model, mock(TradeOverviewController.class));
                Button button = view.protocolActions().get(TradeAppsAttributes.Type.MU_SIG);
                view.onViewAttached();

                model.getIsMuSigActivated().set(true);
                assertThat(button.getStyleClass()).containsOnlyOnce("outlined-button");
                assertThat(button.isDefaultButton()).isFalse();

                model.getIsMuSigActivated().set(false);
                assertThat(button.getStyleClass()).doesNotContain("outlined-button");
                assertThat(button.isDefaultButton()).isTrue();

                // Detach and attach again, as on a navigation away and back
                view.onViewDetached();
                view.onViewAttached();
                model.getIsMuSigActivated().set(true);
                assertThat(button.getStyleClass()).containsOnlyOnce("outlined-button");

                view.onViewDetached();
            });
        } finally {
            DevMode.setDevMode(false);
        }
    }

    private static ProtocolListItem muSigItem(String releaseDate) {
        return new ProtocolListItem(TradeAppsAttributes.Type.MU_SIG,
                NavigationTarget.MU_SIG_PROTOCOL,
                TradeProtocolType.MU_SIG,
                new Pair<>(10000L, 700000L),
                releaseDate);
    }
}
