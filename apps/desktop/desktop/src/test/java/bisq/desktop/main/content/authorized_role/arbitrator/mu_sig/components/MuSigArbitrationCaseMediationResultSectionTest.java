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

package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components;

import bisq.contract.ContractService;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.user.profile.UserProfile;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// DR-12: the arbitrator sees when the mediator's payouts are ones which the mediator's own close would have refused
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigArbitrationCaseMediationResultSectionTest {
    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aMediationResultWithInvalidPayoutsIsShownWithTheWarning() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigArbitrationCaseMediationResultSection section = section(false);
            Stage stage = ViewSnapshots.show(section.getRoot(), "bisq-content-bg", 900, 420);
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-arbitration-mediation-result-invalid-payouts");

            assertThat(warning(section).isVisible()).isTrue();
            assertThat(warning(section).isManaged()).isTrue();
            assertThat(ViewSnapshots.isInside(warning(section), stage.getScene())).isTrue();
            stage.hide();
        });
    }

    @Test
    void aMediationResultWithValidPayoutsIsShownWithoutTheWarning() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigArbitrationCaseMediationResultSection section = section(true);
            Stage stage = ViewSnapshots.show(section.getRoot(), "bisq-content-bg", 900, 420);
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-arbitration-mediation-result-valid-payouts");

            assertThat(warning(section).isVisible()).isFalse();
            assertThat(warning(section).isManaged()).isFalse();
            stage.hide();
        });
    }

    private static MuSigArbitrationCaseMediationResultSection section(boolean mediationPayoutsValid) {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-arbitration-section");
        MuSigMediationResult result = new MuSigMediationResult(ContractService.getContractHash(trade.getContract()),
                MediationResultReason.OTHER, MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(9_000_000L), Optional.of(1_000L), Optional.empty(), Optional.of("Seller did not respond"));
        MuSigArbitrationCaseMediationResultSection section = new MuSigArbitrationCaseMediationResultSection();
        section.setMediationResult(result);
        section.setMediator(mediator());
        section.setMediationPayoutsValid(mediationPayoutsValid);
        return section;
    }

    private static Label warning(MuSigArbitrationCaseMediationResultSection section) {
        String text = Res.get("authorizedRole.arbitrator.mediationResult.invalidPayouts");
        for (Node node : section.getRoot().getChildren()) {
            if (node instanceof Label label && text.equals(label.getText())) {
                return label;
            }
        }
        throw new AssertionError("No warning label");
    }

    // The user name of a real profile is resolved through the user profile service, which this test does not start
    private static UserProfile mediator() {
        UserProfile mediator = mock(UserProfile.class);
        when(mediator.getUserName()).thenReturn("Mediator");
        return mediator;
    }
}
