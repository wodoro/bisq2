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

import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatService;
import bisq.chat.common.CommonChannelSelectionService;
import bisq.chat.common.CommonPublicChatChannel;
import bisq.chat.common.CommonPublicChatChannelService;
import bisq.chat.common.SubDomain;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.locale.LanguageRepository;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.common.view.TabButton;
import bisq.desktop.common.view.TabView;
import bisq.desktop.main.content.academy.AcademyController;
import bisq.desktop.main.content.academy.AcademyView;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.CookieKey;
import bisq.settings.SettingsService;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The Learn section is the third tab of the support screen and has its topics as secondary tabs
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class SupportLearnTest {
    // The content area of the smallest window (1000x730) beside the expanded left navigation
    private static final double WIDTH = 807;
    private static final double HEIGHT = 600;
    private static final List<NavigationTarget> TOPICS = List.of(NavigationTarget.OVERVIEW_ACADEMY,
            NavigationTarget.BISQ_ACADEMY,
            NavigationTarget.BITCOIN_ACADEMY,
            NavigationTarget.WALLETS_ACADEMY,
            NavigationTarget.SECURITY_ACADEMY,
            NavigationTarget.PRIVACY_ACADEMY,
            NavigationTarget.FOSS_ACADEMY);
    // The Tagalog label of the privacy topic is wrongly translated as "Overview", which is longer than the topic
    private static final Set<String> LANGUAGES_WITH_A_TOO_WIDE_ROW = Set.of("tl");

    private SettingsService settingsService;
    private ServiceProvider serviceProvider;
    private SupportController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
        settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Navigation.init(settingsService);
        serviceProvider = serviceProvider();
        JavaFxToolkitExtension.runOnFxThread(() -> controller = new SupportController(serviceProvider));
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.close(stage));
        }
        Navigation.applyPersisted(null);
        Navigation.init(null);
        Res.setAndApplyLanguageTag("en");
        Transitions.setSettingsService(null);
    }

    @Test
    void theSupportScreenCreatesTheLearnSection() {
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(controller.createController(NavigationTarget.SUPPORT_LEARN))
                        .containsInstanceOf(AcademyController.class));
    }

    @Test
    void theLearnTabComesAfterTheOtherSupportTabs() {
        assertThat(tabs(controller.getView().getTopBox()))
                .extracting(TabButton::getNavigationTarget)
                .containsExactly(NavigationTarget.SUPPORT_ASSISTANCE,
                        NavigationTarget.SUPPORT_RESOURCES,
                        NavigationTarget.SUPPORT_LEARN);
    }

    // A topic stored by a version with the Learn section in the left navigation, or by this one
    @Test
    void aStoredTopicOpensTheLearnTabWithThatTopic() {
        showWithStoredTarget(NavigationTarget.BISQ_ACADEMY);

        assertThat(selectedTab(controller.getView().getTopBox())).isEqualTo(NavigationTarget.SUPPORT_LEARN);
        assertThat(selectedTab(academyView().getTopBox())).isEqualTo(NavigationTarget.BISQ_ACADEMY);
        assertThat(storedTargets().getLast()).isEqualTo("BISQ_ACADEMY");
    }

    @Test
    void theLearnTabOpensTheOverviewWhenAnotherTabIsStored() {
        Navigation.applyPersisted(NavigationTarget.SUPPORT_RESOURCES);
        show();
        awaitSupportTab(NavigationTarget.SUPPORT_RESOURCES);
        clearInvocations(settingsService);

        JavaFxToolkitExtension.runOnFxThread(() ->
                tab(controller.getView().getTopBox(), NavigationTarget.SUPPORT_LEARN).getOnMouseClicked().handle(null));

        awaitTopic(NavigationTarget.OVERVIEW_ACADEMY);
        assertThat(selectedTab(controller.getView().getTopBox())).isEqualTo(NavigationTarget.SUPPORT_LEARN);
        assertThat(storedTargets()).containsOnly("OVERVIEW_ACADEMY");
    }

    // The next start opens the target which is stored last. The last topic is not the one stored at the start.
    @Test
    void aReturnToSupportShowsTheLastTopicAndStoresItAgain() {
        showWithStoredTarget(NavigationTarget.BISQ_ACADEMY);
        JavaFxToolkitExtension.runOnFxThread(() -> Navigation.navigateTo(NavigationTarget.WALLETS_ACADEMY));
        awaitTopic(NavigationTarget.WALLETS_ACADEMY);
        Region root = controller.getView().getRoot();
        StackPane container = (StackPane) root.getParent();
        JavaFxToolkitExtension.runOnFxThread(() -> container.getChildren().remove(root));
        clearInvocations(settingsService);

        JavaFxToolkitExtension.runOnFxThread(() -> container.getChildren().add(root));

        awaitTopic(NavigationTarget.WALLETS_ACADEMY);
        assertThat(storedTargets().getLast()).isEqualTo("WALLETS_ACADEMY");
        assertThat(selectedTab(controller.getView().getTopBox())).isEqualTo(NavigationTarget.SUPPORT_LEARN);
    }

    // The support screen shows the Learn section again until the dispatch which opened the screen gets to its tab. With
    // animations the Learn section also stays attached while it slides out.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aReturnToAnotherTabOfSupportStoresThatTab(boolean useAnimations) {
        showWithStoredTarget(NavigationTarget.WALLETS_ACADEMY);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(useAnimations));
        Region root = controller.getView().getRoot();
        StackPane container = (StackPane) root.getParent();
        JavaFxToolkitExtension.runOnFxThread(() -> container.getChildren().remove(root));
        clearInvocations(settingsService);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            container.getChildren().add(root);
            Navigation.navigateTo(NavigationTarget.SUPPORT_RESOURCES);
        });

        awaitSupportTab(NavigationTarget.SUPPORT_RESOURCES);
        assertThat(storedTargets()).containsOnly("SUPPORT_RESOURCES");

        clearInvocations(settingsService);
        JavaFxToolkitExtension.runOnFxThread(() -> Navigation.navigateTo(NavigationTarget.SUPPORT_LEARN));

        awaitTopic(NavigationTarget.WALLETS_ACADEMY);
        assertThat(storedTargets()).containsOnly("WALLETS_ACADEMY");
    }

    @Test
    void theTopicTabsFitInTheSmallestWindow() {
        Map<String, TopicRow> rows = topicRows(LanguageRepository.LANGUAGE_TAGS, WIDTH);

        assertThat(languagesWithATooWideRow(rows)).isSubsetOf(LANGUAGES_WITH_A_TOO_WIDE_ROW);
        // So that this does not pass because all rows are in English
        assertThat(rows.get("ru").end()).isGreaterThan(rows.get("en").end());
    }

    // So that the test above does not pass because no row is ever found
    @Test
    void topicTabsWhichDoNotFitAreFound() {
        assertThat(languagesWithATooWideRow(topicRows(List.of("en"), WIDTH / 2))).containsExactly("en");
    }

    @Test
    void theTopicTabsAreAlignedWithTheSupportTabsAndHaveNoTopPaddingOfTheirOwn() {
        showWithStoredTarget(NavigationTarget.OVERVIEW_ACADEMY);

        Bounds supportTab = sceneBounds(tabs(controller.getView().getTopBox()).getFirst());
        Bounds topicTab = sceneBounds(tabs(academyView().getTopBox()).getFirst());
        assertThat(topicTab.getMinX()).isEqualTo(supportTab.getMinX());
        assertThat(academyView().getRoot().getWidth()).isEqualTo(WIDTH);
        // The line below the support tabs has a margin of 20 px
        assertThat(topicTab.getMinY() - supportTab.getMaxY()).isBetween(20d, 25d);
    }

    @Test
    void theMarkerIsUnderTheTabOfTheSelectedTopic() {
        showWithStoredTarget(NavigationTarget.SECURITY_ACADEMY);

        Region marker = (Region) academyView().getRoot().lookup(".tab-view-selection");
        TabButton tab = tab(academyView().getTopBox(), NavigationTarget.SECURITY_ACADEMY);
        LayoutAwait.awaitStableLayout(stage, () -> marker.getWidth() > 0
                && Math.abs(sceneBounds(marker).getMinX() - sceneBounds(tab).getMinX()) < 1
                && Math.abs(marker.getWidth() - (tab.getWidth() - TabButton.BADGE_PADDING)) < 1);
    }

    // The topics scroll in the Learn section. If the support screen scrolled instead, it would keep its scroll position
    // for the next topic, whose tabs and first lines would be out of view.
    @Test
    void aTopicOpenedAtTheBottomOfTheOverviewStartsAtItsTop() {
        showWithStoredTarget(NavigationTarget.OVERVIEW_ACADEMY);
        ScrollPane topicScrollPane = academyView().getScrollPane();
        assertThat(sceneBounds(controller.getView().getScrollPane()).getMaxY())
                .isEqualTo(sceneBounds(topicScrollPane).getMaxY());
        List<Button> topicButtons = topicButtons(topicScrollPane);
        assertThat(topicButtons).hasSize(6);
        assertThat(sceneBounds(topicButtons.getLast()).getMaxY()).isGreaterThan(sceneBounds(topicScrollPane).getMaxY());
        JavaFxToolkitExtension.runOnFxThread(() -> topicScrollPane.setVvalue(1));
        LayoutAwait.awaitLayout(stage, () ->
                sceneBounds(topicScrollPane).contains(sceneBounds(topicButtons.getLast())));

        JavaFxToolkitExtension.runOnFxThread(() -> topicButtons.getLast().fire());

        awaitTopic(NavigationTarget.FOSS_ACADEMY);
        assertThat(topicScrollPane.getVvalue()).isZero();
        assertThat(ViewSnapshots.isInside(academyView().getTopBox(), stage.getScene())).isTrue();
        ScrollPane supportScrollPane = controller.getView().getScrollPane();
        assertThat(supportScrollPane.getContent().getLayoutBounds().getHeight())
                .isLessThanOrEqualTo(supportScrollPane.getViewportBounds().getHeight());
    }

    private void showWithStoredTarget(NavigationTarget stored) {
        Navigation.applyPersisted(stored);
        show();
        awaitTopic(stored);
    }

    private void show() {
        JavaFxToolkitExtension.runOnFxThread(() ->
                stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", WIDTH, HEIGHT));
    }

    private void awaitTopic(NavigationTarget topic) {
        LayoutAwait.awaitStableLayout(stage, () -> controller.getView().getScrollPane().getContent() instanceof Region learn
                && learn == academyView().getRoot()
                && academyView().getScrollPane().getContent() != null
                && selectedTab(academyView().getTopBox()) == topic);
    }

    // A row which does not fit squeezes its tabs, so that their labels pass the line and the marker is too short. Only
    // the Learn section is shown, without the support screen, as this is done for all languages.
    private Map<String, TopicRow> topicRows(List<String> languageTags, double width) {
        JavaFxToolkitExtension.runOnFxThread(() ->
                stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", width, HEIGHT));
        StackPane container = (StackPane) stage.getScene().getRoot();
        Map<String, TopicRow> rows = new HashMap<>();
        languageTags.forEach(languageTag -> JavaFxToolkitExtension.runOnFxThread(() -> {
            Res.setAndApplyLanguageTag(languageTag);
            AcademyView academyView = new AcademyController(serviceProvider).getView();
            container.getChildren().setAll(academyView.getRoot());
            ViewSnapshots.layout(stage.getScene());

            List<TabButton> topicTabs = tabs(academyView.getTopBox());
            assertThat(topicTabs).extracting(TabButton::getNavigationTarget).containsExactlyElementsOf(TOPICS);
            double endOfRow = sceneBounds(topicTabs.getLast().getLabel()).getMaxX();
            boolean isSqueezed = topicTabs.stream().anyMatch(tab -> tab.getWidth() < tab.getLabel().getWidth());
            rows.put(languageTag, new TopicRow(endOfRow, endOfRow > width - TabView.SIDE_PADDING || isSqueezed));
        }));
        return rows;
    }

    private static List<String> languagesWithATooWideRow(Map<String, TopicRow> rows) {
        return rows.keySet().stream().filter(languageTag -> rows.get(languageTag).isTooWide()).toList();
    }

    private record TopicRow(double end, boolean isTooWide) {
    }

    private void awaitSupportTab(NavigationTarget target) {
        LayoutAwait.awaitStableLayout(stage, () -> selectedTab(controller.getView().getTopBox()) == target
                && controller.getView().getScrollPane().getContent() == controller.getModel().getView().get().getRoot());
    }

    private List<String> storedTargets() {
        ArgumentCaptor<String> targets = ArgumentCaptor.forClass(String.class);
        verify(settingsService, atLeastOnce()).setCookie(eq(CookieKey.NAVIGATION_TARGET), targets.capture());
        return targets.getAllValues();
    }

    private AcademyView academyView() {
        return (AcademyView) controller.getModel().getView().get();
    }

    private static NavigationTarget selectedTab(Node tabRow) {
        return tabs(tabRow).stream()
                .filter(TabButton::isSelected)
                .map(TabButton::getNavigationTarget)
                .findAny()
                .orElse(null);
    }

    private static TabButton tab(Node tabRow, NavigationTarget target) {
        return tabs(tabRow).stream().filter(tab -> tab.getNavigationTarget() == target).findAny().orElseThrow();
    }

    private static List<TabButton> tabs(Node tabRow) {
        return nodes(tabRow).filter(TabButton.class::isInstance).map(TabButton.class::cast).toList();
    }

    private static List<Button> topicButtons(ScrollPane topicScrollPane) {
        return nodes(topicScrollPane.getContent())
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .toList();
    }

    private static Stream<Node> nodes(Node node) {
        return node instanceof Parent parent
                ? Stream.concat(Stream.of(node), parent.getChildrenUnmodifiable().stream().flatMap(SupportLearnTest::nodes))
                : Stream.of(node);
    }

    private static Bounds sceneBounds(Node node) {
        return node.localToScene(node.getLayoutBounds());
    }

    private static ServiceProvider serviceProvider() {
        CommonPublicChatChannelService channelService = mock(CommonPublicChatChannelService.class);
        ObservableSet<CommonPublicChatChannel> channels = new ObservableSet<>();
        channels.add(new CommonPublicChatChannel(ChatChannelDomain.SUPPORT, SubDomain.SUPPORT_SUPPORT));
        when(channelService.getChannels()).thenReturn(channels);

        ChatNotificationService chatNotificationService = mock(ChatNotificationService.class);
        when(chatNotificationService.getNotConsumedNotifications()).thenAnswer(invocation -> Stream.empty());
        when(chatNotificationService.getChangedNotification()).thenReturn(new Observable<>());

        ChatService chatService = mock(ChatService.class);
        when(chatService.getChatNotificationService()).thenReturn(chatNotificationService);
        when(chatService.getCommonPublicChatChannelServices()).thenReturn(Map.of(ChatChannelDomain.SUPPORT, channelService));
        when(chatService.getChatChannelSelectionServices()).thenReturn(Map.of(ChatChannelDomain.SUPPORT,
                mock(CommonChannelSelectionService.class)));

        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(serviceProvider.getBisqEasyService().getBisqEasyNotificationsService().getIsNotificationPanelVisible())
                .thenReturn(new Observable<>(false));
        when(serviceProvider.getAlertNotificationsService().getIsAlertBannerVisible())
                .thenReturn(new Observable<>(false));
        when(serviceProvider.getPersistenceService().getAllBackups()).thenReturn(List.of());
        when(serviceProvider.getNetworkService().findServiceNode(TransportType.TOR)).thenReturn(Optional.empty());
        return serviceProvider;
    }
}
