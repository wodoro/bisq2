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

package bisq.desktop.main.content.wallet;

import bisq.desktop.common.view.ViewTestSupport;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.beans.property.Property;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WalletAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheControlsOfTheLockedPageAndTheTabs() {
        WalletModel model = new WalletModel();
        setWalletState(model, "LOCKED");
        WalletView view = new WalletView(model, ViewTestSupport.mockTabController(WalletController.class, model));
        ViewTestSupport.attach(view);

        assertNoScope(view.getRoot());
        assertNoId(view.unlockAction().orElseThrow());

        new WalletAutomationBinder().bind(view);

        assertScope(view.getRoot(), "wallet");
        assertId(view.unlockPasswordInput().orElseThrow(), "unlock-password");
        assertId(view.unlockAction().orElseThrow(), "unlock");
        assertThat(view.setupWalletAction()).isEmpty();
        assertThat(model.getTabButtons())
                .filteredOn(tabButton -> tabButton.getNavigationTarget() == NavigationTarget.WALLET_COIN_MANAGEMENT)
                .singleElement()
                .satisfies(tabButton -> assertId(tabButton, "wallet-coin-management"));
    }

    @Test
    void bindsTheControlsOfTheMissingPage() {
        WalletModel model = new WalletModel();
        setWalletState(model, "MISSING");
        WalletView view = new WalletView(model, ViewTestSupport.mockTabController(WalletController.class, model));
        ViewTestSupport.attach(view);

        new WalletAutomationBinder().bind(view);

        assertId(view.retryAction().orElseThrow(), "retry");
        assertId(view.restoreMissingWalletAction().orElseThrow(), "restore-missing");
        assertThat(view.unlockAction()).isEqualTo(Optional.empty());
    }

    @Test
    void bindsTheControlsOfTheNotSetUpPage() {
        WalletModel model = new WalletModel();
        // The page shows NOT_SET_UP once the daemon answered
        setWalletState(model, "NOT_SET_UP");
        WalletView view = new WalletView(model, ViewTestSupport.mockTabController(WalletController.class, model));
        ViewTestSupport.attach(view);

        new WalletAutomationBinder().bind(view);

        assertId(view.setupWalletAction().orElseThrow(), "setup");
        assertId(view.restoreWalletAction().orElseThrow(), "restore");
    }

    // Until the daemon answered, the page shows the checking headline and nothing to act on
    @Test
    void bindsTheHeadlineOfTheCheckingPage() {
        WalletModel model = new WalletModel();
        WalletView view = new WalletView(model, ViewTestSupport.mockTabController(WalletController.class, model));
        ViewTestSupport.attach(view);

        new WalletAutomationBinder().bind(view);

        assertId(view.checkingHeadline().orElseThrow(), "checking");
        assertThat(view.setupWalletAction()).isEmpty();
        assertThat(view.restoreWalletAction()).isEmpty();
    }

    // The wallet module is not on the test compile classpath of the harness app, so the state is set by name
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void setWalletState(WalletModel model, String stateName) {
        try {
            Class<? extends Enum> stateClass = (Class<? extends Enum>) Class.forName("bisq.wallet.WalletService$State");
            Property property = (Property) WalletModel.class.getMethod("getKnownWalletState").invoke(model);
            property.setValue(Optional.of(Enum.valueOf(stateClass, stateName)));
        } catch (ReflectiveOperationException e) {
            // A rename of the enum or the getter must read as a rename, not as a binder defect
            throw new IllegalStateException("Cannot set WalletModel.knownWalletState to bisq.wallet.WalletService.State."
                    + stateName + "; was the enum or WalletModel.getKnownWalletState renamed?", e);
        }
    }
}
