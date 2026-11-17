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

package bisq.desktop.main.content.wallet.setup_wallet_wizard.backup;

import bisq.desktop.ServiceProvider;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.wallet.WalletService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class SetupWalletWizardBackupControllerTest {
    @Test
    void seedWordsWhichArriveAfterTheStepWasLeftAreNotShown() {
        WalletService walletService = mock(WalletService.class);
        CompletableFuture<List<String>> seedWords = new CompletableFuture<>();
        when(walletService.getSeedWords(any())).thenReturn(seedWords);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        SetupWalletWizardBackupController[] controller = new SetupWalletWizardBackupController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new SetupWalletWizardBackupController(serviceProvider,
                visible -> {
                }, () -> {
                }, () -> "Wallet-Pa55!"));
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onActivate());

        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onDeactivate());
        JavaFxToolkitExtension.runOnFxThread(() -> seedWords.complete(IntStream.range(0, 12).mapToObj(i -> "word" + i).toList()));

        assertTrue(controller[0].getModel().getSeedWords().isEmpty());
    }
}
