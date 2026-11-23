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

package bisq.desktop.main.left;

import bisq.desktop.components.controls.Badge;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.Node;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class LeftNavAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    private static final Map<NavigationTarget, String> EXPECTED_IDS = Map.ofEntries(
            Map.entry(NavigationTarget.DASHBOARD, "dashboard"),
            Map.entry(NavigationTarget.BISQ_EASY, "bisq-easy"),
            Map.entry(NavigationTarget.MU_SIG, "mu-sig"),
            Map.entry(NavigationTarget.REPUTATION, "reputation"),
            Map.entry(NavigationTarget.CONTACTS_LIST, "contacts"),
            Map.entry(NavigationTarget.TRADE_PROTOCOLS, "trade-protocols"),
            Map.entry(NavigationTarget.WALLET, "wallet"),
            Map.entry(NavigationTarget.ACADEMY, "academy"),
            Map.entry(NavigationTarget.CHAT, "chat"),
            Map.entry(NavigationTarget.SUPPORT, "support"),
            Map.entry(NavigationTarget.USER, "user"),
            Map.entry(NavigationTarget.NETWORK, "network"),
            Map.entry(NavigationTarget.SETTINGS, "settings"),
            Map.entry(NavigationTarget.AUTHORIZED_ROLE, "authorized-role")
    );

    @Test
    void bindsLeftNavSelectorsOutsideProductionView() {
        LeftNavView view = new LeftNavView(new LeftNavModel(), mock(LeftNavController.class), new VBox());

        assertNoScope(view.mainNavigationScope());
        assertNoId(view.horizontalExpandAction());
        assertNoId(view.horizontalCollapseAction());
        EXPECTED_IDS.keySet().stream()
                .map(target -> navigationAction(view, target))
                .forEach(node -> assertNoId(node));

        new LeftNavAutomationBinder().bind(view);

        assertScope(view.mainNavigationScope(), "left-nav");
        assertId(view.horizontalExpandAction(), "expand");
        assertId(view.horizontalCollapseAction(), "collapse");
        EXPECTED_IDS.forEach((target, automationId) -> assertId(navigationAction(view, target), automationId));
    }

    @Test
    void bindsTheNotificationBadgeOfEveryButton() {
        LeftNavView view = new LeftNavView(new LeftNavModel(), mock(LeftNavController.class), new VBox());

        new LeftNavAutomationBinder().bind(view);

        EXPECTED_IDS.forEach((target, automationId) -> {
            Badge badge = ((LeftNavButton) navigationAction(view, target)).getNumMessagesBadge();
            assertId(badge.getBadge(), automationId + "-badge");
            assertId(badge.getLabel(), automationId + "-badge-count");
        });
    }

    // The scenarios wait for the badge to show, so its visibility must follow the count
    @Test
    void theBadgeOfAButtonIsVisibleOnlyWhileItHasNotifications() {
        LeftNavView view = new LeftNavView(new LeftNavModel(), mock(LeftNavController.class), new VBox());
        LeftNavButton muSig = (LeftNavButton) navigationAction(view, NavigationTarget.MU_SIG);
        Badge badge = muSig.getNumMessagesBadge();
        assertThat(badge.getBadge().isVisible()).isFalse();

        muSig.setNumNotifications(1);
        assertThat(badge.getBadge().isVisible()).isTrue();
        assertThat(badge.getLabel().getText()).isEqualTo("1");

        muSig.setNumNotifications(0);
        assertThat(badge.getBadge().isVisible()).isFalse();
    }

    private static Node navigationAction(LeftNavView view, NavigationTarget target) {
        return view.navigationAction(target).orElseThrow();
    }
}
