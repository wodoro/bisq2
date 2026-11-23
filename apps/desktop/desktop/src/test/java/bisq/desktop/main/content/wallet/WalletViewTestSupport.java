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

package bisq.desktop.main.content.wallet;

import bisq.desktop.common.view.TabController;

import java.lang.reflect.Field;

import static org.mockito.Mockito.mock;

final class WalletViewTestSupport {
    private WalletViewTestSupport() {
    }

    // A controller mock for a WalletView under test. TabView.addTab registers each button with the controller's
    // model, which a plain mock lacks.
    static WalletController mockController(WalletModel model) {
        WalletController controller = mock(WalletController.class);
        try {
            Field field = TabController.class.getDeclaredField("model");
            field.setAccessible(true);
            field.set(controller, model);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return controller;
    }

    static WalletModel modelOf(WalletController controller) {
        try {
            Field field = TabController.class.getDeclaredField("model");
            field.setAccessible(true);
            return (WalletModel) field.get(controller);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
