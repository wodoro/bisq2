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

package bisq.desktop.main.content.support;

import bisq.desktop.common.view.TabButton;
import bisq.desktop.common.view.TabModel;
import bisq.desktop.common.view.TabViewAutomationBinder;
import bisq.desktop.common.view.ViewTestSupport;
import bisq.desktop.main.content.academy.AcademyController;
import bisq.desktop.main.content.academy.AcademyModel;
import bisq.desktop.main.content.academy.AcademyView;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// The Learn section is a tab of the support screen and a tab view itself, with its topics as tabs
class SupportLearnTabsAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void theLearnTabOfSupportHasASelector() {
        SupportModel model = new SupportModel();
        SupportView view = new SupportView(model, ViewTestSupport.mockTabController(SupportController.class, model));

        assertThat(new TabViewAutomationBinder().tryBind(view)).isTrue();

        TabButton learnTab = tab(model, NavigationTarget.SUPPORT_LEARN);
        assertId(learnTab, "support-learn");
        assertScope(learnTab.getParent(), "support-tabs");
    }

    @Test
    void theTopicTabsHaveSelectorsInAScopeOfTheirOwn() {
        AcademyModel model = new AcademyModel();
        AcademyView view = new AcademyView(model, ViewTestSupport.mockTabController(AcademyController.class, model));

        assertThat(new TabViewAutomationBinder().tryBind(view)).isTrue();

        TabButton overviewTab = tab(model, NavigationTarget.OVERVIEW_ACADEMY);
        assertId(overviewTab, "overview-academy");
        assertScope(overviewTab.getParent(), "academy-tabs");
        assertId(tab(model, NavigationTarget.FOSS_ACADEMY), "foss-academy");
    }

    private static TabButton tab(TabModel model, NavigationTarget navigationTarget) {
        return model.getTabButtons().stream()
                .filter(tabButton -> tabButton.getNavigationTarget() == navigationTarget)
                .findAny()
                .orElseThrow();
    }
}
