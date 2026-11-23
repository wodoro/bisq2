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

package bisq.desktop.common.view;

import bisq.desktop.main.content.mu_sig.MuSigController;
import bisq.desktop.main.content.mu_sig.MuSigModel;
import bisq.desktop.main.content.mu_sig.MuSigView;
import bisq.desktop.main.content.trade_apps.TradeAppsView;
import bisq.desktop.main.content.wallet.WalletView;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TabViewAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    private static final Map<NavigationTarget, String> EXPECTED_IDS = Map.of(
            NavigationTarget.MU_SIG_DASHBOARD, "mu-sig-dashboard",
            NavigationTarget.MU_SIG_OFFERBOOK, "mu-sig-offerbook",
            NavigationTarget.MU_SIG_MY_OFFERS, "mu-sig-my-offers",
            NavigationTarget.MU_SIG_OPEN_TRADES, "mu-sig-open-trades",
            NavigationTarget.MU_SIG_HISTORY, "mu-sig-history"
    );

    @Test
    void bindsTabBarSelectorsOutsideProductionView() {
        MuSigModel model = new MuSigModel();
        // Package-private members of TabView are reachable only through the TabView type
        TabView<?, ?> view = new MuSigView(model, ViewTestSupport.mockTabController(MuSigController.class, model));

        assertNoScope(view.tabBarScope());
        view.tabActions().forEach(tabButton -> assertNoId(tabButton));

        assertThat(new TabViewAutomationBinder().tryBind(view)).isTrue();

        assertScope(view.tabBarScope(), "mu-sig-tabs");
        assertThat(view.tabActions())
                .extracting(TabButton::getNavigationTarget)
                .containsExactlyInAnyOrderElementsOf(EXPECTED_IDS.keySet());
        view.tabActions().forEach(tabButton -> {
            String automationId = EXPECTED_IDS.get(tabButton.getNavigationTarget());
            assertId(tabButton, automationId);
            assertId(tabButton.numNotificationsIndicator(), automationId + "-badge");
            assertId(tabButton.getNumMessagesBadge().getLabel(), automationId + "-badge-count");
        });
    }

    // The scenarios wait for the badge to show, so its visibility must follow the count
    @Test
    void theBadgeOfATabIsVisibleOnlyWhileItHasNotifications() {
        MuSigModel model = new MuSigModel();
        TabView<?, ?> view = new MuSigView(model, ViewTestSupport.mockTabController(MuSigController.class, model));
        TabButton openTrades = view.tabActions().stream()
                .filter(tabButton -> tabButton.getNavigationTarget() == NavigationTarget.MU_SIG_OPEN_TRADES)
                .findAny()
                .orElseThrow();
        assertThat(openTrades.numNotificationsIndicator().isVisible()).isFalse();

        openTrades.setNumNotifications(1);
        assertThat(openTrades.numNotificationsIndicator().isVisible()).isTrue();
        assertThat(openTrades.getNumMessagesBadge().getLabel().getText()).isEqualTo("1");

        openTrades.setNumNotifications(0);
        assertThat(openTrades.numNotificationsIndicator().isVisible()).isFalse();
    }

    @Test
    void scopeComesFromTheViewClassAndIdsFromTheNavigationTarget() {
        assertThat(TabViewAutomationBinder.scopeOf(MuSigView.class)).isEqualTo("mu-sig-tabs");
        assertThat(TabViewAutomationBinder.scopeOf(WalletView.class)).isEqualTo("wallet-tabs");
        assertThat(TabViewAutomationBinder.scopeOf(TradeAppsView.class)).isEqualTo("trade-apps-tabs");
        assertThat(TabViewAutomationBinder.idOf(NavigationTarget.WALLET_COIN_MANAGEMENT)).isEqualTo("wallet-coin-management");
    }
}
