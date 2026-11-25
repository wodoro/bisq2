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

package bisq.desktop.main.content.support;

import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Model;
import bisq.desktop.common.view.View;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.main.content.ContentTabView;
import bisq.desktop.main.content.academy.AcademyView;
import bisq.i18n.Res;
import javafx.scene.Parent;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class SupportView extends ContentTabView<SupportModel, SupportController> {
    SupportView(SupportModel model, SupportController controller) {
        super(model, controller);

        addTab(Res.get("support.assistance"), NavigationTarget.SUPPORT_ASSISTANCE);
        addTab(Res.get("support.resources"), NavigationTarget.SUPPORT_RESOURCES);
        addTab(Res.get("support.learn"), NavigationTarget.SUPPORT_LEARN);
    }

    // The Learn section scrolls its topics itself, so that each topic starts at its top
    @Override
    protected boolean useFitToHeight(View<? extends Parent, ? extends Model, ? extends Controller> childView) {
        return childView instanceof AcademyView || super.useFitToHeight(childView);
    }
}
