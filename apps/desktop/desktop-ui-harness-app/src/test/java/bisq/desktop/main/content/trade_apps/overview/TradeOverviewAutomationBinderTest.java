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

package bisq.desktop.main.content.trade_apps.overview;

import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TradeOverviewAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheButtonOfEachProtocolCard() {
        TradeOverviewView view = new TradeOverviewView(new TradeOverviewModel(
                List.of(item(TradeAppsAttributes.Type.MU_SIG)),
                List.of(item(TradeAppsAttributes.Type.LIQUID_MU_SIG))),
                mock(TradeOverviewController.class));

        assertNoScope(view.getRoot());
        view.protocolActions().values().forEach(button -> assertNoId(button));

        new TradeOverviewAutomationBinder().bind(view);

        assertScope(view.getRoot(), "trade-overview");
        assertId(view.protocolActions().get(TradeAppsAttributes.Type.MU_SIG), "mu-sig-action");
        assertId(view.protocolActions().get(TradeAppsAttributes.Type.LIQUID_MU_SIG), "liquid-mu-sig-action");
    }

    // A mock, because the constructor takes a TradeProtocolType, which is not on this module's compile classpath
    private static ProtocolListItem item(TradeAppsAttributes.Type type) {
        ProtocolListItem item = mock(ProtocolListItem.class);
        when(item.getTradeAppsAttributesType()).thenReturn(type);
        when(item.getNavigationTarget()).thenReturn(NavigationTarget.MU_SIG_PROTOCOL);
        when(item.getProtocolsName()).thenReturn("Bisq MuSig");
        when(item.getIconId()).thenReturn("protocol-mu-sig");
        when(item.getBasicInfo()).thenReturn("info");
        when(item.getMarkets()).thenReturn("BTC - Any");
        when(item.getReleaseDate()).thenReturn("Q1/26");
        when(item.getSecurityInfo()).thenReturn("security");
        when(item.getPrivacyInfo()).thenReturn("privacy");
        when(item.getConvenienceInfo()).thenReturn("convenience");
        return item;
    }
}
