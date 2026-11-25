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
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OverviewAcademyAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    private static final Map<NavigationTarget, String> EXPECTED_IDS = Map.of(
            NavigationTarget.BISQ_ACADEMY, "bisq",
            NavigationTarget.BITCOIN_ACADEMY, "bitcoin",
            NavigationTarget.WALLETS_ACADEMY, "wallets",
            NavigationTarget.SECURITY_ACADEMY, "security",
            NavigationTarget.PRIVACY_ACADEMY, "privacy",
            NavigationTarget.FOSS_ACADEMY, "foss"
    );

    @Test
    void bindsTheButtonOfEachTopic() {
        OverviewAcademyView view = new OverviewAcademyView(new OverviewAcademyModel(), mock(OverviewAcademyController.class));

        assertNoScope(view.getRoot());
        assertThat(view.topicActions().keySet()).isEqualTo(EXPECTED_IDS.keySet());
        view.topicActions().values().forEach(button -> assertNoId(button));

        new OverviewAcademyAutomationBinder().bind(view);

        assertScope(view.getRoot(), "academy-overview");
        view.topicActions().forEach((target, button) -> assertId(button, EXPECTED_IDS.get(target)));
    }
}
