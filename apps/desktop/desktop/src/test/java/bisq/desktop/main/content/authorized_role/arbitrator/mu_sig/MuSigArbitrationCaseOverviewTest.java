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

import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.authorized_role.DisputeCaseColors;
import bisq.desktop.main.content.authorized_role.DisputeCaseRows;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.DisputeCaseTexts;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components.MuSigArbitrationCaseOverviewSection;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.desktop.overlay.OverlayModel;
import bisq.i18n.Res;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitratorService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitrationCaseOverviewTest {
    // The case details overlay without its paddings and its scroll bar
    private static final double CONTENT_WIDTH = OverlayModel.WIDTH - 200;
    private static final Color BACKGROUND = Color.web("#242424");
    private static final String PAYMENT_ACCOUNT_DATA = "authorizedRole.disputeActor.disputeCaseDetails.paymentAccountData";

    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private final MuSigArbitratorService service = mock(MuSigArbitratorService.class);
    private MuSigArbitrationCase arbitrationCase;
    private MuSigArbitrationCaseListItem item;
    private VBox root;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        when(serviceProvider.getSupportService().getMuSigArbitratorService()).thenReturn(service);
        when(service.getArbitrationCases()).thenReturn(new ObservableSet<>());
        arbitrationCase = DisputeCaseTestData.arbitrationCase("trade-id-0", "HarnessSeller", "HarnessBuyer",
                new Observable<>(ArbitrationCaseState.OPEN), new Observable<>(false));
        when(service.requestPaymentDetails(arbitrationCase)).thenReturn(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigArbitrationCaseOverviewSection section = new MuSigArbitrationCaseOverviewSection(serviceProvider, false);
            item = new MuSigArbitrationCaseListItem(serviceProvider, arbitrationCase, Optional.empty());
            section.setArbitrationCaseListItem(item);
            root = section.getRoot();
            stage = ViewSnapshots.show(root, "bisq-popup", CONTENT_WIDTH, 400);
            ViewSnapshots.writeIfRequested(stage.getScene(), "arbitration-case-overview");
        });
    }

    @AfterEach
    void tearDown() {
        try {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                if (stage != null) {
                    ViewSnapshots.close(stage);
                }
                if (item != null) {
                    item.onDeactivate();
                }
            });
        } finally {
            DisputeCaseTestData.resetServices();
        }
    }

    // The number after a user name counts the cases of the user, in the plural form of the number
    @Test
    void theCaseCountOfAUserNameHasItsPluralForm() {
        assertThat(DisputeCaseTexts.userNameWithCaseCount("HarnessBuyer", 1)).isEqualTo("HarnessBuyer (1 case)");
        assertThat(DisputeCaseTexts.userNameWithCaseCount("HarnessBuyer", 2)).isEqualTo("HarnessBuyer (2 cases)");
        assertThat(DisputeCaseTexts.userNameWithCaseCount("HarnessBuyer", 0)).isEqualTo("HarnessBuyer (0 cases)");
    }

    // The agent has no source for the deposit transaction ID
    @Test
    void showsNoDepositTransactionId() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(shownLabelTexts())
                    .doesNotContain(Res.get("muSig.trade.details.depositTxId"),
                            Res.get("muSig.trade.details.dataNotYetProvided"))
                    .contains(Res.get("authorizedRole.disputeActor.disputeCaseDetails.buyerUserName"),
                            Res.get(PAYMENT_ACCOUNT_DATA));
        });
    }

    // The fifth row is higher, as it has a button
    @Test
    void theTextsOfTheRowsHaveEvenDistances() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            DisputeCaseRows.assertTextsAreEven(root, 4);
            DisputeCaseRows.assertDescriptionsAreBesideTheirValues(root, 4);
        });
    }

    @Test
    void theDescriptionsAreReadable() {
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(descendants(root))
                .filteredOn(node -> node instanceof Label label
                        && label.getStyleClass().containsAll(List.of("text-fill-grey-dimmed", "medium-text")))
                .isNotEmpty()
                .allSatisfy(node -> assertThat(DisputeCaseColors.contrast((Color) ((Label) node).getTextFill(), BACKGROUND))
                        .isGreaterThanOrEqualTo(4.5)));
    }

    @Test
    void theFetchButtonShowsItsText() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Button button = fetchButton();
            assertThat(button.getText()).isEqualTo(Res.get(PAYMENT_ACCOUNT_DATA + ".fetch"));
            assertThat(button.getStyleClass()).contains("outlined-button");
            assertThat(DisputeCaseColors.contrast((Color) button.getTextFill(), BACKGROUND)).isGreaterThanOrEqualTo(4.5);
            assertThat(isShown(button)).isTrue();
            assertThat(ViewSnapshots.isShownInFull(button)).isTrue();
            assertThat(ViewSnapshots.isInside(button, stage.getScene())).isTrue();
        });
    }

    @Test
    void theFetchButtonRequestsTheDataAndGivesWayToTheWaitingText() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(shownLabelTexts()).doesNotContain(Res.get(PAYMENT_ACCOUNT_DATA + ".waitingForResponse"));
            verify(service, never()).requestPaymentDetails(arbitrationCase);

            Button button = fetchButton();
            button.fire();

            verify(service).requestPaymentDetails(arbitrationCase);
            assertThat(isShown(button)).isFalse();
            assertThat(button.isManaged()).isFalse();
            assertThat(shownLabelTexts()).contains(Res.get(PAYMENT_ACCOUNT_DATA + ".waitingForResponse"));
        });
    }

    @Test
    void theFetchButtonStaysWhenTheRequestWasNotSent() {
        when(service.requestPaymentDetails(arbitrationCase)).thenReturn(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Button button = fetchButton();
            button.fire();

            verify(service).requestPaymentDetails(arbitrationCase);
            assertThat(isShown(button)).isTrue();
            assertThat(shownLabelTexts()).doesNotContain(Res.get(PAYMENT_ACCOUNT_DATA + ".waitingForResponse"));
        });
    }

    // The button which shares its row with the waiting text
    private Button fetchButton() {
        Label waitingLabel = descendants(root)
                .filter(Label.class::isInstance)
                .map(Label.class::cast)
                .filter(label -> Res.get(PAYMENT_ACCOUNT_DATA + ".waitingForResponse").equals(label.getText()))
                .findFirst()
                .orElseThrow();
        return (Button) waitingLabel.getParent().getChildrenUnmodifiable().stream()
                .filter(Button.class::isInstance)
                .findFirst()
                .orElseThrow();
    }

    private List<String> shownLabelTexts() {
        return descendants(root)
                .filter(MuSigArbitrationCaseOverviewTest::isShown)
                .filter(Label.class::isInstance)
                .map(node -> ((Label) node).getText())
                .toList();
    }

    // The value labels have no "label" style class, so that a lookup does not find them
    private static Stream<Node> descendants(Node node) {
        return node instanceof Parent parent
                ? Stream.concat(Stream.of(node), parent.getChildrenUnmodifiable().stream()
                .flatMap(MuSigArbitrationCaseOverviewTest::descendants))
                : Stream.of(node);
    }

    private static boolean isShown(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }
}
