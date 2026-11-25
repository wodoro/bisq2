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

package bisq.desktop.main.content.trade_apps.overview;

import bisq.account.protocol_type.TradeProtocolType;
import bisq.desktop.navigation.NavigationTarget;
import bisq.common.data.Pair;
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.main.content.trade_apps.more.MoreProtocolsController;
import bisq.mu_sig.MuSigService;
import bisq.presentation.formatters.DateFormatter;
import bisq.settings.SettingsService;
import lombok.Getter;

import java.util.List;
import java.util.Optional;

public class TradeOverviewController implements Controller {
    @Getter
    private final TradeOverviewView view;
    @Getter
    private final TradeOverviewModel model;
    private final SettingsService settingsService;
    private final MuSigService muSigService;
    private Pin isMuSigActivatedPin, muSigRunsPin;

    public TradeOverviewController(ServiceProvider serviceProvider) {
        settingsService = serviceProvider.getSettingsService();
        muSigService = serviceProvider.getMuSigService();

        this.model = new TradeOverviewModel(getMainProtocols(), getMoreProtocols());
        this.view = new TradeOverviewView(model, this);
    }

    @Override
    public void onActivate() {
        // The button follows the user's switch, not whether MuSig runs: during a wind-down MuSig keeps running while
        // the switch is off, and the user must be able to switch it on again.
        isMuSigActivatedPin = FxBindings.bind(model.getIsMuSigActivated())
                .to(settingsService.getMuSigActivated());
        muSigRunsPin = FxBindings.bind(model.getMuSigRuns())
                .to(muSigService.getMuSigActivated());
    }

    @Override
    public void onDeactivate() {
        isMuSigActivatedPin.unbind();
        muSigRunsPin.unbind();
    }

    void onSelect(ProtocolListItem protocolListItem) {
        NavigationTarget navigationTarget = protocolListItem.getNavigationTarget();
        if (navigationTarget == NavigationTarget.MORE_TRADE_PROTOCOLS) {
            Navigation.navigateTo(navigationTarget, new MoreProtocolsController.InitData(protocolListItem.getTradeProtocolType()));
        } else {
            Navigation.navigateTo(navigationTarget);
        }
    }

    void onActivateMuSig() {
        settingsService.setMuSigActivated(true);
    }

    void onDeactivateMuSig() {
        settingsService.setMuSigActivated(false);
    }

    private List<ProtocolListItem> getMainProtocols() {
        ProtocolListItem bisqEasy = new ProtocolListItem(TradeAppsAttributes.Type.BISQ_EASY,
                NavigationTarget.BISQ_EASY,
                TradeProtocolType.BISQ_EASY,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.BISQ_EASY)
        );
        ProtocolListItem muSig = new ProtocolListItem(TradeAppsAttributes.Type.MU_SIG,
                NavigationTarget.MU_SIG_PROTOCOL,
                TradeProtocolType.MU_SIG,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.MU_SIG)
        );
        ProtocolListItem submarine = new ProtocolListItem(TradeAppsAttributes.Type.SUBMARINE,
                NavigationTarget.SUBMARINE,
                TradeProtocolType.SUBMARINE,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.SUBMARINE)
        );
        ProtocolListItem liquidFiat = new ProtocolListItem(TradeAppsAttributes.Type.BISQ_LIGHTNING,
                NavigationTarget.BISQ_LIGHTNING,
                TradeProtocolType.BISQ_LIGHTNING,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.BISQ_LIGHTNING)
        );
        return List.of(bisqEasy,
                muSig,
                submarine,
                liquidFiat);
    }

    // The release names the activation date, the only date that switches MuSig on; without one the card names none
    static String muSigReleaseDate(Optional<Long> activationDate) {
        return activationDate.map(DateFormatter::formatDate).orElse("");
    }

    private static String release(TradeProtocolType tradeProtocolType) {
        return switch (tradeProtocolType) {
            // Built on MuSig: they have no release date of their own, also after MuSig has its activation date. See
            // ProtocolRoadmapController.releaseText for the text of their pages.
            case LIQUID_MU_SIG, BISQ_LIGHTNING -> "";
            case MU_SIG -> muSigReleaseDate(MuSigActivation.ACTIVATION_DATE);
            // Bisq Easy is released and Lightning Escrow has no card
            case BISQ_EASY, LIGHTNING_ESCROW -> "";
            case SUBMARINE -> "Q3/26";
            case MONERO_SWAP -> "Q2/27";
            case LIQUID_SWAP -> "Q3/27";
            case BSQ_SWAP -> "Q4/27";
        };
    }

    private List<ProtocolListItem> getMoreProtocols() {
        ProtocolListItem liquidMuSig = new ProtocolListItem(TradeAppsAttributes.Type.LIQUID_MU_SIG,
                NavigationTarget.MORE_TRADE_PROTOCOLS,
                TradeProtocolType.LIQUID_MU_SIG,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.LIQUID_MU_SIG)
        );
        ProtocolListItem moneroSwap = new ProtocolListItem(TradeAppsAttributes.Type.MONERO_SWAP,
                NavigationTarget.MORE_TRADE_PROTOCOLS,
                TradeProtocolType.MONERO_SWAP,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.MONERO_SWAP)
        );
        ProtocolListItem liquidSwap = new ProtocolListItem(TradeAppsAttributes.Type.LIQUID_SWAP,
                NavigationTarget.MORE_TRADE_PROTOCOLS,
                TradeProtocolType.LIQUID_SWAP,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.LIQUID_SWAP)
        );
        ProtocolListItem bsqSwap = new ProtocolListItem(TradeAppsAttributes.Type.BSQ_SWAP,
                NavigationTarget.MORE_TRADE_PROTOCOLS,
                TradeProtocolType.BSQ_SWAP,
                new Pair<>(10000L, 700000L),
                release(TradeProtocolType.BSQ_SWAP)
        );
        return List.of(liquidMuSig,
                moneroSwap,
                liquidSwap,
                bsqSwap);
    }
}
