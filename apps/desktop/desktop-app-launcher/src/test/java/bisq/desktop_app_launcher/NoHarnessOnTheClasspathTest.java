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

package bisq.desktop_app_launcher;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The UI harness publishes agent roles signed with a dev key and writes made-up trades (desktop-ui-harness-app). The
// installers package this launcher, which must never ship it, so neither a class nor the jar of the harness is on
// the classpath of this module. Some harness classes live in bisq.desktop packages, so the class check names one of
// them
class NoHarnessOnTheClasspathTest {
    @Test
    void noHarnessClassIsOnTheClasspathOfTheLauncher() {
        for (String className : List.of("bisq.desktop_ui_harness_app.DesktopUiHarnessApp",
                "bisq.desktop_ui_harness_app.MuSigAgentRoleFixture",
                "bisq.desktop_ui_harness_app.MuSigOpenTradeFixture",
                "bisq.desktop.splash.SplashAutomationBinder")) {
            assertThatThrownBy(() -> Class.forName(className, false, getClass().getClassLoader()))
                    .as(className)
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }

    @Test
    void noClasspathEntryIsOfTheHarnessModule() {
        List<String> entries = Arrays.asList(System.getProperty("java.class.path").split(File.pathSeparator));
        // The check reads the real classpath of the test, which holds the test libraries
        assertThat(entries).anyMatch(entry -> entry.contains("junit"));
        assertThat(entries).noneMatch(entry -> entry.contains("desktop-ui-harness-app"));
    }
}
