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


package bisq.desktop.main.content.user.accounts.crypto_accounts.details;

import bisq.account.accounts.AccountOrigin;
import bisq.account.accounts.crypto.MoneroAccount;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.timestamp.AccountTimestampService;
import bisq.account.timestamp.KeyType;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.security.keys.KeyGeneration;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.control.Tooltip;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

// BT-31: autoconfirm is paused (bisq2#4178). An account stored with autoconfirm switched on by an earlier build must
// not look as if its XMR payments were checked, so the details show no autoconfirm section while it is not supported.
@ExtendWith(JavaFxToolkitExtension.class)
class MoneroAccountDetailsTest {
    private static final String PRIVATE_VIEW_KEY = "f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06";
    private static final String ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";

    @Test
    void anAccountWithStoredAutoconfirmShowsNoAutoconfirmSection() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MoneroAccountDetails details = new MoneroAccountDetails(account(), mock(AccountTimestampService.class, RETURNS_DEEP_STUBS));
            Stage stage = ViewSnapshots.show(details, "bisq-content-bg", 1100, 900);
            try {
                List<String> texts = texts(details);
                assertThat(texts).contains(ADDRESS)
                        .doesNotContain(Res.get("paymentAccounts.crypto.address.autoConf").toUpperCase(),
                                Res.get("paymentAccounts.crypto.address.autoConf.numConfirmations"),
                                Res.get("paymentAccounts.crypto.address.autoConf.maxTradeAmount"),
                                Res.get("paymentAccounts.crypto.address.autoConf.explorerUrls"));
                ViewSnapshots.writeIfRequested(stage.getScene(), "monero-account-details-stored-autoconf");
            } finally {
                details.dispose();
                stage.close();
            }
        });
    }

    // BT-31: no form creates subaddress accounts, so an account without them shows no subaddress section
    @Test
    void anAccountWithoutSubaddressesShowsNoSubaddressSection() {
        assertThat(MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE).isFalse();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MoneroAccountDetails details = new MoneroAccountDetails(account(), mock(AccountTimestampService.class, RETURNS_DEEP_STUBS));
            try {
                assertThat(texts(details))
                        .doesNotContain(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses").toUpperCase());
            } finally {
                details.dispose();
            }
        });
    }

    // An account imported from Bisq 1 with subaddresses keeps its section, so the user can see what it stores
    @Test
    void anImportedAccountWithSubaddressesShowsItsSubaddressSection() {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of(ADDRESS),
                Optional.of("private-view-key"), Optional.of("sub-address"), Optional.of(0), Optional.of(1));
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MoneroAccountDetails details = new MoneroAccountDetails(account(payload),
                    mock(AccountTimestampService.class, RETURNS_DEEP_STUBS));
            try {
                assertThat(texts(details))
                        .contains(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses").toUpperCase(),
                                Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"));
            } finally {
                details.dispose();
            }
        });
    }

    // BT-31: an earlier build accepted a private view key without subaddresses through the REST API. The MuSig screens
    // refuse such an account because of the key, so its details show the key. The value column cuts a 64 character
    // key at a narrow window, so the key is also in a tooltip.
    @Test
    void aStoredPrivateViewKeyWithoutSubaddressesIsShown() {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.of(PRIVATE_VIEW_KEY), Optional.empty(), Optional.empty(), Optional.empty());
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MoneroAccountDetails details = new MoneroAccountDetails(account(payload),
                    mock(AccountTimestampService.class, RETURNS_DEEP_STUBS));
            Stage stage = ViewSnapshots.show(details, "bisq-content-bg", 1100, 900);
            try {
                assertThat(texts(details))
                        .contains(Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"), PRIVATE_VIEW_KEY)
                        .doesNotContain(Res.get("paymentAccounts.crypto.address.xmr.accountIndex"));
                assertThat(findLabeled(details, PRIVATE_VIEW_KEY).map(Labeled::getTooltip).map(Tooltip::getText))
                        .contains(PRIVATE_VIEW_KEY);
                ViewSnapshots.writeIfRequested(stage.getScene(), "monero-account-details-private-view-key-without-subaddresses");
            } finally {
                details.dispose();
                stage.close();
            }
        });
    }

    // An earlier build stored subaddress requests from the REST API as sent, so the indices can be missing
    @Test
    void anAccountWithSubaddressesWithoutIndicesShowsItsSection() {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-id", ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of(ADDRESS),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MoneroAccountDetails details = new MoneroAccountDetails(account(payload),
                    mock(AccountTimestampService.class, RETURNS_DEEP_STUBS));
            try {
                assertThat(texts(details))
                        .contains(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses").toUpperCase())
                        .doesNotContain(Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"),
                                Res.get("paymentAccounts.crypto.address.xmr.accountIndex"));
            } finally {
                details.dispose();
            }
        });
    }

    // As an earlier build stored it when the user switched autoconfirm on in the form
    private static MoneroAccount account() {
        return account(new MoneroAccountPayload("payload-id",
                ADDRESS,
                false,
                Optional.of(true),
                Optional.of(10),
                Optional.of(10_000_000L),
                Optional.of("https://xmrblocks.bisq.services"),
                false,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty()));
    }

    private static MoneroAccount account(MoneroAccountPayload payload) {
        return new MoneroAccount("account-id",
                System.currentTimeMillis(),
                "Monero Alice",
                payload,
                KeyGeneration.generateDefaultEcKeyPair(),
                KeyType.EC,
                AccountOrigin.BISQ2_NEW);
    }

    private static Optional<Labeled> findLabeled(Node node, String text) {
        if (node instanceof Labeled labeled && text.equals(labeled.getText())) {
            return Optional.of(labeled);
        }
        if (node instanceof Parent parent) {
            return parent.getChildrenUnmodifiable().stream()
                    .map(child -> findLabeled(child, text))
                    .flatMap(Optional::stream)
                    .findFirst();
        }
        return Optional.empty();
    }

    private static List<String> texts(Node node) {
        List<String> texts = new ArrayList<>();
        collect(node, texts);
        return texts;
    }

    private static void collect(Node node, List<String> texts) {
        if (node instanceof Labeled labeled && labeled.getText() != null) {
            texts.add(labeled.getText());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collect(child, texts));
        }
    }
}
