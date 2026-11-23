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

package bisq.desktop.main.content.mu_sig;

import bisq.chat.ChatChannelDomain;
import bisq.chat.notifications.ChatNotification;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.TabButton;
import bisq.desktop.main.content.ContentTabController;
import bisq.desktop.main.content.mu_sig.trade.history.MuSigHistoryController;
import bisq.desktop.main.content.mu_sig.offer.my_offers.MuSigMyOffersController;
import bisq.desktop.main.content.mu_sig.offer.listing.MuSigOfferbookController;
import bisq.desktop.main.content.mu_sig.onboarding.MuSigDashboardController;
import bisq.desktop.main.content.mu_sig.trade.pending.MuSigPendingTradesController;
import bisq.desktop.navigation.NavigationTarget;
import lombok.Getter;

import java.util.Optional;

public class MuSigController extends ContentTabController<MuSigModel> {
    @Getter
    private final MuSigView view;
    private final ChatNotificationService chatNotificationService;
    private Pin changedChatNotificationPin;

    public MuSigController(ServiceProvider serviceProvider) {
        super(new MuSigModel(), NavigationTarget.MU_SIG, serviceProvider);

        chatNotificationService = serviceProvider.getChatService().getChatNotificationService();

        view = new MuSigView(model, this);
    }

    @Override
    public void onActivate() {
        super.onActivate();

        // The count can have changed while the tab bar was not shown
        updateOpenTradesNotifications();
        changedChatNotificationPin = chatNotificationService.getChangedNotification().addObserver(this::handleNotification);
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();

        changedChatNotificationPin.unbind();
    }

    @Override
    protected Optional<? extends Controller> createController(NavigationTarget navigationTarget) {
        return switch (navigationTarget) {
            case MU_SIG_DASHBOARD -> Optional.of(new MuSigDashboardController());
            case MU_SIG_OFFERBOOK -> Optional.of(new MuSigOfferbookController(serviceProvider));
            case MU_SIG_MY_OFFERS -> Optional.of(new MuSigMyOffersController(serviceProvider));
            case MU_SIG_OPEN_TRADES -> Optional.of(new MuSigPendingTradesController(serviceProvider));
            case MU_SIG_HISTORY -> Optional.of(new MuSigHistoryController(serviceProvider));
            default -> Optional.empty();
        };
    }

    private void handleNotification(ChatNotification notification) {
        if (notification != null && notification.getChatChannelDomain() == ChatChannelDomain.MU_SIG_OPEN_TRADES) {
            UIThread.run(this::updateOpenTradesNotifications);
        }
    }

    private void updateOpenTradesNotifications() {
        findTabButton(NavigationTarget.MU_SIG_OPEN_TRADES).ifPresent(tabButton ->
                tabButton.setNumNotifications(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)));
    }

    private Optional<TabButton> findTabButton(NavigationTarget navigationTarget) {
        return model.getTabButtons().stream()
                .filter(tabButton -> navigationTarget == tabButton.getNavigationTarget())
                .findAny();
    }
}
