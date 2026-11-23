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

package bisq.desktop.main.content.user.accounts.crypto_accounts.create.summary.details;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import javafx.scene.control.Labeled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// BT-31: no form creates subaddress accounts, so the summary of a new account names no subaddress switch. A stored
// private view key is always shown.
@ExtendWith(JavaFxToolkitExtension.class)
class MoneroSummaryDetailsTest {
    private static final String ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";

    @Test
    void theSummaryOfAnAccountWithoutSubaddressesHasNoSubaddressRow() {
        assertThat(MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE).isFalse();
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(texts(payload)).isNotEmpty()
                .doesNotContain(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses")));
    }

    // An account imported from Bisq 1 with subaddresses keeps its rows
    @Test
    void theSummaryOfAnAccountWithSubaddressesShowsItsSubaddressRows() {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of(ADDRESS),
                Optional.of("private-view-key"), Optional.of("sub-address"), Optional.of(0), Optional.of(1));

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(texts(payload))
                .contains(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses"),
                        Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"), "private-view-key",
                        Res.get("paymentAccounts.crypto.summary.details.xmr.indices.description")));
    }

    // A private view key is shown also without subaddresses: the MuSig screens refuse an account because of it
    @Test
    void theSummaryShowsAStoredPrivateViewKeyWithoutSubaddresses() {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.of("private-view-key"), Optional.empty(), Optional.empty(), Optional.empty());

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(texts(payload))
                .contains(Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"), "private-view-key")
                .doesNotContain(Res.get("paymentAccounts.crypto.summary.details.xmr.indices.description")));
    }

    private static List<String> texts(MoneroAccountPayload payload) {
        return new MoneroSummaryDetails(payload).getChildren().stream()
                .filter(Labeled.class::isInstance)
                .map(node -> ((Labeled) node).getText())
                .toList();
    }
}
