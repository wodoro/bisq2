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

package bisq.desktop.main.content.academy.overview;

import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

import java.util.Map;

public final class OverviewAcademyAutomationBinder extends AbstractDesktopAutomationViewBinder<OverviewAcademyView> {
    private static final Map<NavigationTarget, String> TOPIC_IDS = Map.of(
            NavigationTarget.BISQ_ACADEMY, "bisq",
            NavigationTarget.BITCOIN_ACADEMY, "bitcoin",
            NavigationTarget.WALLETS_ACADEMY, "wallets",
            NavigationTarget.SECURITY_ACADEMY, "security",
            NavigationTarget.PRIVACY_ACADEMY, "privacy",
            NavigationTarget.FOSS_ACADEMY, "foss"
    );

    @Override
    public Class<OverviewAcademyView> viewType() {
        return OverviewAcademyView.class;
    }

    @Override
    public void bind(OverviewAcademyView view) {
        scope(view.getRoot(), "academy-overview");
        view.topicActions().forEach((target, button) -> id(button, TOPIC_IDS.get(target)));
    }
}
