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

package bisq.desktop.common;

import bisq.common.observable.Observable;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.util.WaitForAsyncUtils;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class TransitionsTest {
    @BeforeEach
    void useAnimations() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(true));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    // The wizards replace their content and slide the old step out. Next, Back and Next again within the slide-out
    // brings back the step that still slides out.
    @Test
    void aStepWhichComesBackWhileItSlidesOutStaysShown() throws Exception {
        Pane content = new Pane();
        Region first = step();
        Region second = step();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            content.getChildren().setAll(first);
            content.getChildren().setAll(second);
            Transitions.transitLeftOut(second, first);
            content.getChildren().setAll(first);
            Transitions.transitRightOut(first, second);
            content.getChildren().setAll(second);
            Transitions.transitLeftOut(second, first);
        });

        // Ends after the slide-in, which starts later and lasts longer than the stale slide-out
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> second.getOpacity() == 1);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(content.getChildren()).containsExactly(second);
        assertThat(second.getTranslateX()).isZero();
    }

    // Forward path of every wizard: the old step slides out and leaves its parent, and keeps no reference to the
    // finished animation
    @Test
    void aStepWhichSlidesOutLeavesItsParent() throws Exception {
        Pane content = new Pane();
        Region first = step();
        Region second = step();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            content.getChildren().setAll(first);
            content.getChildren().add(second);
            Transitions.transitLeftOut(second, first);
        });

        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> !content.getChildren().contains(first));
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> second.getOpacity() == 1);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(content.getChildren()).containsExactly(second);
        assertThat(first.getProperties()).isEmpty();
    }

    @Test
    void withoutAnimationsTheOldStepLeavesAtOnce() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Pane content = new Pane();
        Region first = step();
        Region second = step();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            content.getChildren().setAll(first);
            content.getChildren().add(second);
            Transitions.transitRightOut(second, first);
        });

        assertThat(content.getChildren()).containsExactly(second);
        assertThat(first.getProperties()).isEmpty();
        // The slide-in is still scheduled; it must run while the settings service is set
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> second.getOpacity() == 1);
        WaitForAsyncUtils.waitForFxEvents();
    }

    private static Region step() {
        Region region = new Region();
        region.resize(400, 300);
        return region;
    }
}
