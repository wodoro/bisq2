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

package bisq.desktop.main.content.academy;

import bisq.desktop.common.view.TabButton;
import bisq.desktop.common.view.TabView;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import javafx.geometry.Insets;
import javafx.scene.layout.VBox;

// A secondary tab view: the content tab view of the support screen, which hosts it, has the padding at the top
public class AcademyView extends TabView<AcademyModel, AcademyController> {

    public AcademyView(AcademyModel model, AcademyController controller) {
        super(model, controller);

        addTab(Res.get("academy.overview"), NavigationTarget.OVERVIEW_ACADEMY);
        addTab(Res.get("academy.overview.bisq"), NavigationTarget.BISQ_ACADEMY);
        addTab(Res.get("academy.overview.bitcoin"), NavigationTarget.BITCOIN_ACADEMY);
        addTab(Res.get("academy.overview.wallets"), NavigationTarget.WALLETS_ACADEMY);
        addTab(Res.get("academy.overview.security"), NavigationTarget.SECURITY_ACADEMY);
        addTab(Res.get("academy.overview.privacy"), NavigationTarget.PRIVACY_ACADEMY);
        addTab(Res.get("academy.overview.foss"), NavigationTarget.FOSS_ACADEMY);
    }

    @Override
    protected void setupTopBox() {
        super.setupTopBox();

        topBox.setPadding(new Insets(0, SIDE_PADDING, 0, SIDE_PADDING));
        // In the smallest window the seven topics of the long translations, as Russian, need the smaller gap
        tabs.setSpacing(20);
    }

    @Override
    protected void setupLineAndMarker() {
        super.setupLineAndMarker();

        lineSidePadding = SIDE_PADDING;
        VBox.setMargin(lineAndMarker, new Insets(0, lineSidePadding, 20, lineSidePadding));
    }

    @Override
    protected void onViewAttached() {
    }

    @Override
    protected void onViewDetached() {
    }

    @Override
    protected double getSelectionMarkerX(TabButton selectedTabButton) {
        return super.getSelectionMarkerX(selectedTabButton) - SIDE_PADDING;
    }
}
