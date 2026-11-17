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

package bisq.desktop.main.content.wallet.setup_wallet_wizard.verify;

import bisq.desktop.ServiceProvider;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.wallet.WalletService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class SetupWalletWizardVerifyControllerTest {
    // The backup is recorded with the last correct answer, before the success screen, so that a user who closes the
    // app on that screen keeps the record
    @Test
    @SuppressWarnings("unchecked")
    void theLastCorrectAnswerRecordsTheBackupBeforeTheStepCloses() {
        WalletService walletService = mock(WalletService.class);
        when(walletService.getSeedWords(any())).thenReturn(CompletableFuture.completedFuture(
                IntStream.range(0, 12).mapToObj(i -> "word" + i).toList()));
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        Consumer<NavigationTarget> closeAndNavigateTo = mock(Consumer.class);
        SetupWalletWizardVerifyController[] controller = new SetupWalletWizardVerifyController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new SetupWalletWizardVerifyController(serviceProvider,
                visible -> {
                }, closeAndNavigateTo, () -> {
                }, () -> "Wallet-Pa55!"));
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onActivate());
        SetupWalletWizardVerifyModel model = controller[0].getModel();

        for (int question = 0; question < SetupWalletWizardVerifyModel.QUESTIONS_COUNT; question++) {
            int correct = model.getCorrectAnswerIndices().get(question);
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller[0].onAnswerSelected(correct);
                controller[0].onNextWordSelected();
            });
            if (question < SetupWalletWizardVerifyModel.QUESTIONS_COUNT - 1) {
                verify(walletService, never()).markSeedBackupVerified();
                JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onGoToNextQuestion());
            }
        }

        assertEquals(SetupWalletWizardVerifyModel.ScreenState.SUCCESS, model.getCurrentScreenState().get());
        verify(walletService).markSeedBackupVerified();
        verify(closeAndNavigateTo, never()).accept(any());

        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onGoToWallet());

        InOrder inOrder = inOrder(walletService, closeAndNavigateTo);
        inOrder.verify(walletService).markSeedBackupVerified();
        inOrder.verify(closeAndNavigateTo).accept(NavigationTarget.WALLET);
    }

    // The quiz holds seed words as answers; they must not stay after the step was left, also not through a late answer
    @Test
    void leavingTheStepForgetsTheQuizWordsAlsoWhenTheWordsArriveLate() {
        WalletService walletService = mock(WalletService.class);
        CompletableFuture<List<String>> seedWords = new CompletableFuture<>();
        when(walletService.getSeedWords(any())).thenReturn(seedWords);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        SetupWalletWizardVerifyController[] controller = new SetupWalletWizardVerifyController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new SetupWalletWizardVerifyController(serviceProvider,
                visible -> {
                }, target -> {
                }, () -> {
                }, () -> "Wallet-Pa55!"));
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onActivate());

        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onDeactivate());
        JavaFxToolkitExtension.runOnFxThread(() -> seedWords.complete(IntStream.range(0, 12).mapToObj(i -> "word" + i).toList()));

        SetupWalletWizardVerifyModel model = controller[0].getModel();
        assertTrue(model.getQuestionPositions().isEmpty());
        assertTrue(model.getAnswerChoices().isEmpty());
        assertFalse(model.getQuestionsReady().get());
    }

    @Test
    void aDeactivatedStepForgetsTheQuizWordsItShowed() {
        WalletService walletService = mock(WalletService.class);
        when(walletService.getSeedWords(any())).thenReturn(CompletableFuture.completedFuture(
                IntStream.range(0, 12).mapToObj(i -> "word" + i).toList()));
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        SetupWalletWizardVerifyController[] controller = new SetupWalletWizardVerifyController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new SetupWalletWizardVerifyController(serviceProvider,
                visible -> {
                }, target -> {
                }, () -> {
                }, () -> "Wallet-Pa55!"));
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onActivate());
        assertTrue(controller[0].getModel().getQuestionsReady().get());

        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onDeactivate());

        assertTrue(controller[0].getModel().getAnswerChoices().isEmpty());
    }
}
