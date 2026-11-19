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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.review;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.settings.SettingsService;
import bisq.user.banned.RateLimitExceededException;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferReviewControllerTest {
    private MuSigService muSigService;
    private MuSigOffer offer;
    private CompletableFuture<BroadcastResult> publishResult;
    private final List<Boolean> mainButtonsVisible = new ArrayList<>();
    private final List<NavigationTarget> closedTo = new ArrayList<>();
    private MuSigCreateOfferReviewController controller;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        muSigService = mock(MuSigService.class);
        when(muSigService.getSelectedMuSigOffer()).thenReturn(new Observable<>());
        offer = mock(MuSigOffer.class);
        publishResult = new CompletableFuture<>();
        when(muSigService.publishOffer(offer)).thenReturn(publishResult);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new MuSigCreateOfferReviewController(serviceProvider,
                    mock(CreateOfferUseCase.class),
                    mainButtonsVisible::add,
                    closedTo::add);
            controller.getModel().setOffer(offer);
            // The review itself is not shown: it needs the data of a complete draft, and the popups need only an owner
            StackPane container = new StackPane();
            stage = new Stage();
            stage.setScene(new Scene(container));
            stage.show();
            Overlay.primaryStageOwner = container;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stage != null) {
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // The Create offer button and the Enter key both publish; a second call must not add and broadcast the offer again
    @Test
    void aSecondPublishWhileTheFirstRunsPublishesNothing() throws Exception {
        onFx(() -> controller.publishOffer());
        onFx(() -> controller.publishOffer());

        verify(muSigService, times(1)).publishOffer(offer);
        assertThat(controller.getModel().isPublishInFlight()).isTrue();
    }

    @Test
    void aPublishedOfferShowsTheSuccessAndIsNotPublishedAgain() throws Exception {
        onFx(() -> controller.publishOffer());

        onFx(() -> publishResult.complete(new BroadcastResult()));

        assertThat(controller.getModel().getShowCreateOfferSuccess().get()).isTrue();
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(mainButtonsVisible).containsExactly(false);
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(1)).publishOffer(offer);
    }

    // The offer is in My offers already (MuSigOfferService.publishAndAddOffer adds it before the broadcast), so the
    // user is told so and taken there, instead of a review which looks as if nothing happened
    @Test
    void aFailedBroadcastIsReportedAndLeadsToMyOffers() throws Exception {
        onFx(() -> controller.publishOffer());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> publishResult.completeExceptionally(new RuntimeException("no peers")));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().getShowCreateOfferSuccess().get()).isFalse();
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(closedTo).isEmpty();
        // The cause is logged, not shown
        assertThat(popupTexts()).noneMatch(text -> text.contains("no peers"))
                .anyMatch(text -> text.startsWith("Your offer is saved in 'My offers'"));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-publish-failed-popup"));

        onFx(() -> popupButton(Res.get("action.close")).fire());
        assertThat(closedTo).containsExactly(NavigationTarget.MU_SIG_MY_OFFERS);
    }

    // A publish refused before anything was added can be tried again, for example after the rate limit passed
    @Test
    void aRefusedPublishCanBeTriedAgain() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(new RateLimitExceededException("limit"));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(2)).publishOffer(offer);
    }

    // HenrikJannsen-r1-1: an unchecked exception (MuSig switched off after the review opened) must not leave the
    // in-flight guard set, which made Create offer and Enter do nothing from then on
    @Test
    void anUncheckedExceptionIsReportedAndThePublishCanBeTriedAgain() throws Exception {
        when(muSigService.publishOffer(offer)).thenThrow(new IllegalArgumentException("not activated"));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.publishOffer());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().isPublishInFlight()).isFalse();
        assertThat(closedTo).isEmpty();
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "create-offer-publish-error-popup"));
        onFx(() -> popupButton(Res.get("action.close")).fire());
        onFx(() -> controller.publishOffer());
        verify(muSigService, times(2)).publishOffer(offer);
    }

    private Button popupButton(String text) {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    // The texts of the shown popups
    private List<String> popupTexts() {
        List<String> texts = new ArrayList<>();
        onFx(() -> Window.getWindows().stream()
                .filter(window -> window != stage && window.getScene() != null)
                .forEach(window -> collectTexts(window.getScene().getRoot(), texts)));
        return texts;
    }

    private static void collectTexts(Node node, List<String> texts) {
        if (node instanceof Labeled labeled) {
            texts.add(labeled.getText());
        } else if (node instanceof Text text) {
            texts.add(text.getText());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collectTexts(child, texts));
        }
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}
