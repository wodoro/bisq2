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

package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MuSigArbitrationCaseHeaderAutomationBinder
        extends AbstractDesktopAutomationViewBinder<MuSigArbitrationCaseHeader.View> {
    @Override
    public Class<MuSigArbitrationCaseHeader.View> viewType() {
        return MuSigArbitrationCaseHeader.View.class;
    }

    @Override
    public void bind(MuSigArbitrationCaseHeader.View view) {
        scope(view.getRoot(), "mu-sig-arbitration-case");
        id(view.closeButton(), "close-case");
        id(view.detailsButton(), "show-details");
        id(view.menu(), "more-menu");
    }
}
