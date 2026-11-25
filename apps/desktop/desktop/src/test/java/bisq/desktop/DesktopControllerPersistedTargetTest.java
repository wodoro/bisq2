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

package bisq.desktop;

import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Model;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.common.view.NavigationController;
import bisq.desktop.common.view.NavigationModel;
import bisq.desktop.common.view.View;
import bisq.desktop.navigation.NavigationTarget;
import javafx.scene.Parent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// At the start the app opens the screen of the last session, whose target is stored by its name
@ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
class DesktopControllerPersistedTargetTest {
    // The current target is static, so it can be the expected one of a test before that test runs
    @BeforeEach
    void setUp() {
        Navigation.getCurrentNavigationTarget().set(NavigationTarget.REPUTATION);
    }

    @AfterEach
    void tearDown() {
        Navigation.applyPersisted(null);
    }

    @Test
    void aStoredTargetIsOpenedAndKeptForTheHostsOnItsPath() {
        DesktopController.navigateToPersisted("SUPPORT_RESOURCES");

        assertThat(Navigation.getCurrentNavigationTarget().get()).isEqualTo(NavigationTarget.SUPPORT_RESOURCES);
        assertThat(Navigation.getPersistedNavigationTarget()).contains(NavigationTarget.SUPPORT_RESOURCES);
    }

    // ACADEMY was the Learn section while it was an entry of the left navigation
    @ParameterizedTest
    @ValueSource(strings = {"NOT_A_TARGET", "ACADEMY"})
    void aStoredNameWithoutATargetOpensTheDashboard(String name) {
        DesktopController.navigateToPersisted(name);

        assertThat(Navigation.getCurrentNavigationTarget().get()).isEqualTo(NavigationTarget.DASHBOARD);
    }

    @Test
    void aStoredTargetWhichCannotBeOpenedOpensTheDashboard() {
        FailingHost host = new FailingHost();
        host.onActivateInternal();
        try {
            DesktopController.navigateToPersisted("SUPPORT_RESOURCES");
        } finally {
            host.onDeactivateInternal();
        }

        assertThat(host.failed).isTrue();
        assertThat(Navigation.getCurrentNavigationTarget().get()).isEqualTo(NavigationTarget.DASHBOARD);
    }

    private static class FailingHost extends NavigationController {
        private final NavigationModel model = new NavigationModel() {
            @Override
            public NavigationTarget getDefaultNavigationTarget() {
                return NavigationTarget.NONE;
            }
        };
        private boolean failed;

        private FailingHost() {
            super(NavigationTarget.CONTENT);
        }

        @Override
        protected Optional<? extends Controller> createController(NavigationTarget navigationTarget) {
            if (navigationTarget == NavigationTarget.SUPPORT_RESOURCES) {
                failed = true;
                throw new IllegalStateException("No screen");
            }
            return Optional.empty();
        }

        @Override
        protected NavigationModel getModel() {
            return model;
        }

        @Override
        public View<? extends Parent, ? extends Model, ? extends Controller> getView() {
            return null;
        }

        @Override
        public void onActivate() {
        }

        @Override
        public void onDeactivate() {
        }
    }
}
