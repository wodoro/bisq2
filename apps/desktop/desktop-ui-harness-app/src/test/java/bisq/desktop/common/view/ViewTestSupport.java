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

import java.lang.reflect.Field;

import static org.mockito.Mockito.mock;

public final class ViewTestSupport {
    private ViewTestSupport() {
    }

    // Runs the attach callbacks of the view without a scene or a controller activation
    public static void attach(View<?, ?, ?> view) {
        view.onViewAttachedInternal();
    }

    // TabView.addTab registers each button with the controller's model, which a plain mock lacks
    public static <M extends TabModel, C extends TabController<M>> C mockTabController(Class<C> controllerClass, M model) {
        C controller = mock(controllerClass);
        try {
            Field field = TabController.class.getDeclaredField("model");
            field.setAccessible(true);
            field.set(controller, model);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return controller;
    }
}
