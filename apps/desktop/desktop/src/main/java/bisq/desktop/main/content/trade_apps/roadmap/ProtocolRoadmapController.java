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

package bisq.desktop.main.content.trade_apps.roadmap;

import bisq.account.protocol_type.TradeProtocolType;
import bisq.common.mu_sig.MuSigActivation;
import bisq.desktop.common.Browser;
import bisq.desktop.common.view.Controller;
import bisq.i18n.Res;
import bisq.presentation.formatters.DateFormatter;
import lombok.Getter;

import java.util.Optional;

public class ProtocolRoadmapController implements Controller {
    @Getter
    private final ProtocolRoadmapView view;
    private final ProtocolRoadmapModel model;

    public ProtocolRoadmapController(TradeProtocolType tradeProtocolType, String url) {
        model = new ProtocolRoadmapModel(tradeProtocolType, url,
                releaseText(tradeProtocolType, MuSigActivation.ACTIVATION_DATE));
        view = new ProtocolRoadmapView(model, this);
    }

    // MuSig is switched on by the activation date of a release, the same date the MuSig card names, so its page and
    // the pages of the protocols built on it never state an estimate that the code does not hold
    static String releaseText(TradeProtocolType tradeProtocolType, Optional<Long> muSigActivationDate) {
        return switch (tradeProtocolType) {
            case MU_SIG -> muSigReleaseText(muSigActivationDate,
                    "tradeApps.MU_SIG.release.activationDate",
                    "tradeApps.MU_SIG.release.notActivated");
            case LIQUID_MU_SIG, BISQ_LIGHTNING -> muSigReleaseText(muSigActivationDate,
                    "tradeApps.builtOnMuSig.release.activationDate",
                    "tradeApps.builtOnMuSig.release.notActivated");
            case BISQ_EASY, SUBMARINE, LIQUID_SWAP, BSQ_SWAP, LIGHTNING_ESCROW, MONERO_SWAP ->
                    Res.get("tradeApps." + tradeProtocolType.name() + ".release");
        };
    }

    private static String muSigReleaseText(Optional<Long> muSigActivationDate, String activationDateKey, String notActivatedKey) {
        return muSigActivationDate
                .map(date -> Res.get(activationDateKey, DateFormatter.formatDate(date)))
                .orElseGet(() -> Res.get(notActivatedKey));
    }

    @Override
    public void onActivate() {
    }

    @Override
    public void onDeactivate() {
    }

    public void onLearnMore() {
        Browser.open(model.getUrl());
    }
}
