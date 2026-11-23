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

import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

import java.util.Locale;

/**
 * Selectors for the tab bar of every {@link TabView}: scope {@code <view>-tabs} from the view class
 * (MuSigView: {@code mu-sig-tabs}), one id per tab from its navigation target (MU_SIG_OFFERBOOK: {@code mu-sig-offerbook}),
 * and per tab its notification badge ({@code mu-sig-offerbook-badge}) and the number in it ({@code mu-sig-offerbook-badge-count}).
 * The observer binds only the first matching binder, so this one is registered after the binders of specific views,
 * and a binder of a tab view delegates to it.
 */
public final class TabViewAutomationBinder extends AbstractDesktopAutomationViewBinder<TabView<?, ?>> {
    @Override
    @SuppressWarnings("unchecked")
    public Class<TabView<?, ?>> viewType() {
        return (Class<TabView<?, ?>>) (Class<?>) TabView.class;
    }

    @Override
    public void bind(TabView<?, ?> view) {
        scope(view.tabBarScope(), scopeOf(view.getClass()));
        view.tabActions().forEach(tabButton -> {
            String automationId = idOf(tabButton.getNavigationTarget());
            id(tabButton, automationId);
            // Visible only while the tab has notifications; read the count only then
            id(tabButton.numNotificationsIndicator(), automationId + "-badge");
            id(tabButton.getNumMessagesBadge().getLabel(), automationId + "-badge-count");
        });
    }

    static String scopeOf(Class<?> viewClass) {
        String name = viewClass.getSimpleName().replaceFirst("View$", "");
        return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT) + "-tabs";
    }

    static String idOf(NavigationTarget navigationTarget) {
        return navigationTarget.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
