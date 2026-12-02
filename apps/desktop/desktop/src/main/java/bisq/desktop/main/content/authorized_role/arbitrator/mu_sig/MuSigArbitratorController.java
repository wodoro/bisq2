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

import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeSelectionService;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.main.content.authorized_role.DisputeCaseId;
import bisq.desktop.main.content.authorized_role.TableItemActivation;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerController;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.arbitration.mu_sig.MuSigArbitratorService;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfileService;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.InvalidationListener;
import javafx.collections.transformation.SortedList;
import javafx.stage.Stage;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.Optional;

import static bisq.chat.ChatChannelDomain.MU_SIG_OPEN_TRADES;
import static bisq.i18n.Res.get;

@Slf4j
public class MuSigArbitratorController implements Controller {
    @Getter
    protected final MuSigArbitratorModel model;
    @Getter
    private final MuSigArbitratorView view;
    protected final ServiceProvider serviceProvider;
    protected final ChatService chatService;
    protected final UserIdentityService userIdentityService;
    protected final UserProfileService userProfileService;
    protected final ChatMessageContainerController chatMessageContainerController;

    private final MuSigOpenTradeSelectionService selectionService;
    private final MuSigArbitrationCaseHeader muSigArbitrationCaseHeader;
    private final MuSigArbitratorService muSigArbitratorService;
    private final MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private final InvalidationListener itemListener;
    private final TableItemActivation itemActivation = new TableItemActivation();
    private Pin arbitrationCaseListItemPin;
    private Subscription chatWindowPin, selectedItemPin, searchPredicatePin, closedCasesPredicatePin, selectedItemChannelPin;

    public MuSigArbitratorController(ServiceProvider serviceProvider) {
        this.serviceProvider = serviceProvider;
        chatService = serviceProvider.getChatService();
        userIdentityService = serviceProvider.getUserService().getUserIdentityService();
        userProfileService = serviceProvider.getUserService().getUserProfileService();
        MuSigOpenTradeChannelService channelService = chatService.getMuSigOpenTradeChannelService();
        selectionService = chatService.getMuSigOpenTradesSelectionService();
        muSigArbitratorService = serviceProvider.getSupportService().getMuSigArbitratorService();
        muSigOpenTradeChannelService = chatService.getMuSigOpenTradeChannelService();

        chatMessageContainerController = new ChatMessageContainerController(serviceProvider, MU_SIG_OPEN_TRADES, e -> {
        });
        muSigArbitrationCaseHeader = new MuSigArbitrationCaseHeader(serviceProvider,
                this::closeCaseHandler,
                this::onToggleChatWindow);

        model = new MuSigArbitratorModel();
        view = new MuSigArbitratorView(model, this, muSigArbitrationCaseHeader.getRoot(), chatMessageContainerController.getView().getRoot());

        itemListener = observable -> {
            // We need to set predicate when a new item gets added.
            // Delaying it a render frame as otherwise the list shows an empty row for unclear reasons.
            UIThread.runOnNextRenderFrame(() -> {
                model.getListItems().setPredicate(item -> model.getSearchPredicate().get().test(item) && model.getClosedCasesPredicate().get().test(item));
                updateSelection();
                updateEmptyState();
            });
        };
    }

    @Override
    public void onActivate() {
        applyFilteredListPredicate(model.getShowClosedCases().get());

        model.getListItems().addListener(itemActivation);
        arbitrationCaseListItemPin = FxBindings.<MuSigArbitrationCase, MuSigArbitrationCaseListItem>bind(model.getListItems())
                .map(arbitrationCase -> {
                    MuSigArbitrationRequest muSigArbitrationRequest = arbitrationCase.getMuSigArbitrationRequest();
                    Optional<MuSigOpenTradeChannel> channel = arbitrationCase.hasArbitratorLeftChat()
                            ? Optional.empty()
                            : muSigOpenTradeChannelService.findChannelByTradeId(muSigArbitrationRequest.getTradeId());
                    return new MuSigArbitrationCaseListItem(serviceProvider, arbitrationCase, channel);
                })
                .to(muSigArbitratorService.getArbitrationCases());

        chatWindowPin = EasyBind.subscribe(model.getChatWindow(),
                chatWindow -> muSigArbitrationCaseHeader.setChatWindowDetached(chatWindow != null));
        selectedItemPin = EasyBind.subscribe(model.getSelectedItem(), this::selectedItemChanged);

        searchPredicatePin = EasyBind.subscribe(model.getSearchPredicate(), searchPredicate -> updatePredicate());
        closedCasesPredicatePin = EasyBind.subscribe(model.getClosedCasesPredicate(), closedCasesPredicate -> updatePredicate());
        maybeSelectFirst();
        updateEmptyState();

        model.getListItems().addListener(itemListener);
    }

    @Override
    public void onDeactivate() {
        doCloseChatWindow();

        arbitrationCaseListItemPin.unbind();
        model.getListItems().removeListener(itemListener);
        model.getListItems().onDeactivate();
        model.getListItems().removeListener(itemActivation);
        model.reset();

        chatWindowPin.unsubscribe();
        selectedItemPin.unsubscribe();
        searchPredicatePin.unsubscribe();
        closedCasesPredicatePin.unsubscribe();

        clearSelectedItemChannelPin();
    }

    void onSelectItem(MuSigArbitrationCaseListItem item) {
        model.getSelectedItem().set(item);
    }

    void onToggleClosedCases() {
        model.getShowClosedCases().set(!model.getShowClosedCases().get());
        applyShowClosedCasesChange();
    }


    void onToggleChatWindow() {
        if (model.getChatWindow().get() == null) {
            model.getChatWindow().set(new Stage());
        } else {
            doCloseChatWindow();
        }
    }

    void onCloseChatWindow() {
        doCloseChatWindow();
    }

    private void doCloseChatWindow() {
        if (model.getChatWindow().get() != null) {
            model.getChatWindow().get().hide();
        }
        model.getChatWindow().set(null);
    }

    @VisibleForTesting
    void closeCaseHandler() {
        onCaseStateChanged();
    }

    // A case was closed, so the list tests each case again. A selected case which is still listed stays selected (rule
    // 19 of mu-sig-dispute-agents.md): the agent may have selected it while the confirmation of the other case was
    // shown. Only a selection which left the list gives way to the first listed case (updateSelection and
    // selectedItemChanged)
    private void onCaseStateChanged() {
        updatePredicate();
    }

    private void selectedItemChanged(MuSigArbitrationCaseListItem item) {
        muSigArbitrationCaseHeader.setArbitrationCaseListItem(item);
        clearSelectedItemChannelPin();
        model.getChatWindowTitle().set(item == null ? null : getChatWindowTitle(item.getCaseId()));
        if (item == null) {
            model.getChatAvailable().set(false);
            model.getChatUnavailableTitle().set(null);
            model.getChatUnavailableDescription().set(null);
            selectionService.selectChannel(null);
            maybeSelectFirst();
            updateEmptyState();
        } else {
            selectedItemChannelPin = EasyBind.subscribe(item.channelProperty(), maybeChannel -> {
                applyChatState(item, maybeChannel);
                maybeChannel.ifPresentOrElse(
                        channel -> {
                            if (!channel.equals(selectionService.getSelectedChannel().get())) {
                                selectionService.selectChannel(channel);
                            }
                        },
                        () -> {
                            if (selectionService.getSelectedChannel().get() != null) {
                                selectionService.selectChannel(null);
                            }
                        });
            });
        }
    }

    private String getChatWindowTitle(DisputeCaseId caseId) {
        return get("authorizedRole.arbitrator.chat.window.title", serviceProvider.getConfig().getAppName(),
                caseId.shortTradeId(), caseId.makerName(), caseId.takerName());
    }

    private void applyChatState(MuSigArbitrationCaseListItem item, Optional<MuSigOpenTradeChannel> maybeChannel) {
        if (maybeChannel.isPresent()) {
            model.getChatAvailable().set(true);
            model.getChatUnavailableTitle().set(null);
            model.getChatUnavailableDescription().set(null);
        } else if (item.getMuSigArbitrationCase().hasArbitratorLeftChat()) {
            model.getChatAvailable().set(false);
            model.getChatUnavailableTitle().set(get("authorizedRole.disputeActor.chat.unavailable.left.title"));
            model.getChatUnavailableDescription().set(get("authorizedRole.arbitrator.chat.unavailable.left.description"));
        } else {
            model.getChatAvailable().set(false);
            model.getChatUnavailableTitle().set(get("authorizedRole.disputeActor.chat.unavailable.pending.title"));
            model.getChatUnavailableDescription().set(get("authorizedRole.arbitrator.chat.unavailable.pending.description"));
        }
    }

    private void applyShowClosedCasesChange() {
        model.getSelectedItem().set(null);
        // Need a predicate change to trigger a list update
        applyFilteredListPredicate(!model.getShowClosedCases().get());
        applyFilteredListPredicate(model.getShowClosedCases().get());
        maybeSelectFirst();
    }

    private void updatePredicate() {
        model.getListItems().setPredicate(item -> model.getSearchPredicate().get().test(item) && model.getClosedCasesPredicate().get().test(item));
        updateSelection();
        updateEmptyState();
    }

    // The selected case stays when the search hides it, as the agent may be writing in its chat
    private void updateSelection() {
        MuSigArbitrationCaseListItem selectedItem = model.getSelectedItem().get();
        if (selectedItem == null) {
            maybeSelectFirst();
        } else if (!model.getListItems().contains(selectedItem) || !model.getClosedCasesPredicate().get().test(selectedItem)) {
            model.getSelectedItem().set(null);
        }
    }

    private void applyFilteredListPredicate(boolean showClosedCases) {
        if (showClosedCases) {
            model.getClosedCasesPredicate().set(item -> item.getMuSigArbitrationCase().getArbitrationCaseState() == ArbitrationCaseState.CLOSED);
        } else {
            model.getClosedCasesPredicate().set(item -> item.getMuSigArbitrationCase().getArbitrationCaseState() != ArbitrationCaseState.CLOSED);
        }
    }

    private void updateEmptyState() {
        boolean isEmpty = model.getListItems().stream().noneMatch(model.getClosedCasesPredicate().get());
        model.getNoOpenCases().set(isEmpty);
        model.getNoSearchMatch().set(!isEmpty && model.getListItems().getFilteredList().isEmpty());
        if (isEmpty) {
            model.getSelectedItem().set(null);
        }
    }

    private void maybeSelectFirst() {
        UIThread.runOnNextRenderFrame(() -> {
            // The sortedList is already sorted by date (triggered by the usage of the dateColumn)
            SortedList<MuSigArbitrationCaseListItem> sortedList = model.getListItems().getSortedList();
            if (model.getSelectedItem().get() == null && !sortedList.isEmpty()) {
                onSelectItem(sortedList.getFirst());
            }
        });
    }

    private void clearSelectedItemChannelPin() {
        if (selectedItemChannelPin != null) {
            selectedItemChannelPin.unsubscribe();
            selectedItemChannelPin = null;
        }
    }
}
