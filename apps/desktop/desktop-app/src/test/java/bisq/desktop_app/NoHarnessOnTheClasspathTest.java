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

package bisq.desktop_app;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The UI harness publishes agent roles signed with a dev key and writes made-up trades (desktop-ui-harness-app). The
// desktop application must never ship it, so no class of the harness is on the classpath of this module
class NoHarnessOnTheClasspathTest {
    @Test
    void noHarnessClassIsOnTheClasspathOfTheDesktopApplication() {
        for (String className : List.of("bisq.desktop_ui_harness_app.DesktopUiHarnessApp",
                "bisq.desktop_ui_harness_app.MuSigAgentRoleFixture",
                "bisq.desktop_ui_harness_app.MuSigOpenTradeFixture")) {
            assertThatThrownBy(() -> Class.forName(className, false, getClass().getClassLoader()))
                    .as(className)
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }
}
