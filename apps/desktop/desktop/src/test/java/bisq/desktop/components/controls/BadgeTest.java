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

package bisq.desktop.components.controls;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class BadgeTest {
    // The fade of the badge reads the animation setting
    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    // The group is visible only while the badge shows a text, also before its first text
    @Test
    void theBadgeIsVisibleOnlyWhileItShowsAText() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Badge badge = new Badge();
            assertThat(badge.getBadge().isVisible()).isFalse();
            // Kept in the layout as before, so a badge without a control keeps its size
            assertThat(badge.getBadge().isManaged()).isTrue();

            badge.setText("1");
            assertThat(badge.getBadge().isVisible()).isTrue();

            badge.setText("");
            assertThat(badge.getBadge().isVisible()).isFalse();
        });
    }

    // The trade phase boxes show a completed phase by a check mark graphic: they set the graphic, then clear the
    // number
    @Test
    void aBadgeShownByAGraphicStaysVisibleAfterItsTextIsCleared() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Badge badge = new Badge();
            badge.setText("2");

            badge.getLabel().setGraphic(new Region());
            badge.setText("");

            assertThat(badge.getBadge().isVisible()).isTrue();
            assertThat(badge.getBadge().isManaged()).isTrue();
        });
    }
}
