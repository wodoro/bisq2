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
package bisq.desktop.main.content.authorized_role.mediator.mu_sig;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.authorized_role.DisputeCaseRows;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.components.MuSigMediationCaseDetailSection;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.user.profile.UserProfile;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationCaseDetailTest {
    private static final String DETAILS = "authorizedRole.disputeActor.disputeCaseDetails.";
    private static final String ADDRESS = "Tor address: abcdefghijklmnopqrstuvwxyz.onion:1000";
    private static final String TWO_ADDRESSES = "Clearnet address: 127.0.0.1:1000\n" + ADDRESS;

    // The case details overlay without its paddings and its scroll bar
    private static final double CONTENT_WIDTH = OverlayModel.WIDTH - 200;

    private MuSigMediationCaseListItem item;
    private VBox root;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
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

    // Some rows have an icon, and the icon is not part of the line of the text
    @Test
    void theTextsOfTheRowsHaveEvenDistances() {
        show(ADDRESS);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            DisputeCaseRows.assertTextsAreEven(root, 7);
            DisputeCaseRows.assertDescriptionsAreBesideTheirValues(root, 7);
        });
    }

    // A trader has one address for each transport, each in its own line
    @Test
    void theAddressesOfATraderAreShownInFull() {
        show(ADDRESS);
        double lineHeight = addressLabel("buyer").getHeight();
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.close(stage));
        show(TWO_ADDRESSES);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            ViewSnapshots.writeIfRequested(stage.getScene(), "mediation-case-details-two-addresses");
            for (String trader : List.of("buyer", "seller")) {
                Label address = addressLabel(trader);
                assertThat(address.getText()).isEqualTo(TWO_ADDRESSES);
                assertThat(ViewSnapshots.isShownInFull(address)).isTrue();
                assertThat(address.getHeight()).as("Height of two lines of %s", lineHeight).isEqualTo(2 * lineHeight);
                assertThat(address.getBoundsInParent().getMinY()).isGreaterThanOrEqualTo(0);
                assertThat(address.getBoundsInParent().getMaxY()).isLessThanOrEqualTo(addressRow(trader).getHeight());
            }
            assertThat(addressRow("seller").getBoundsInParent().getMinY())
                    .isGreaterThanOrEqualTo(addressRow("buyer").getBoundsInParent().getMaxY());
        });
    }

    private Label addressLabel(String trader) {
        return DisputeCaseRows.value(addressRow(trader));
    }

    private HBox addressRow(String trader) {
        return DisputeCaseRows.row(root, Res.get(DETAILS + trader + "NetworkAddress"));
    }

    private void show(String address) {
        ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
        MuSigMediationCase mediationCase = DisputeCaseTestData.mediationCase("trade-id-0", "HarnessSeller", "HarnessBuyer",
                new Observable<>(MediationCaseState.OPEN), new Observable<>(false));
        doReturn(new Observable<>(false)).when(mediationCase).hasPeerReportedContractHashObservable();
        MuSigMediationRequest request = mediationCase.getMuSigMediationRequest();
        for (UserProfile trader : List.of(request.getRequester(), request.getPeer())) {
            doReturn(address).when(trader).getAddressByTransportDisplayString(anyInt());
        }
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigMediationCaseDetailSection section = new MuSigMediationCaseDetailSection(false);
            if (item != null) {
                item.onDeactivate();
            }
            item = new MuSigMediationCaseListItem(serviceProvider, mediationCase, Optional.empty());
            section.setMediationCaseListItem(item);
            root = section.getRoot();
            stage = ViewSnapshots.show(root, "bisq-popup", CONTENT_WIDTH, 400);
        });
    }
}
