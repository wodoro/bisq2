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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MuSigWarningPathAutomationBinder
        extends AbstractDesktopAutomationViewBinder<MuSigStateWarningPath.View> {
    @Override
    public Class<MuSigStateWarningPath.View> viewType() {
        return MuSigStateWarningPath.View.class;
    }

    @Override
    public void bind(MuSigStateWarningPath.View view) {
        scope(view.getRoot(), "mu-sig-warning-path");
        id(view.headline(), "headline");
        id(view.timing(), "timing");
    }
}
