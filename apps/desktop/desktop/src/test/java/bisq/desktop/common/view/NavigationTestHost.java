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

package bisq.desktop.common.view;

import bisq.desktop.navigation.NavigationTarget;
import javafx.scene.Parent;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Records every target which Navigation dispatches to the host it is registered for, for tests outside this package
 * (registration is package-private). It counts each dispatch, unlike Navigation.getCurrentNavigationTarget, which
 * suppresses a repeated target. Tests which use it hold the "Navigation" resource lock and close it in finally.
 */
public final class NavigationTestHost extends NavigationController implements AutoCloseable {
    private final List<NavigationTarget> received = new CopyOnWriteArrayList<>();

    private NavigationTestHost(NavigationTarget host) {
        super(host);
    }

    public static NavigationTestHost register(NavigationTarget host) {
        NavigationTestHost testHost = new NavigationTestHost(host);
        Navigation.addNavigationController(host, testHost);
        return testHost;
    }

    public List<NavigationTarget> received() {
        return List.copyOf(received);
    }

    @Override
    public void close() {
        Navigation.removeNavigationController(host, this);
    }

    @Override
    void processNavigationTarget(NavigationTarget navigationTarget, Optional<Object> data) {
        received.add(navigationTarget);
    }

    @Override
    protected Optional<? extends Controller> createController(NavigationTarget navigationTarget) {
        return Optional.empty();
    }

    @Override
    protected NavigationModel getModel() {
        return null;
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
