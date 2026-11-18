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

package bisq.desktop.main.content.wallet;

import bisq.wallet.WalletService;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * The decisions of one restore form (BU-05): one restore at a time, and where its result goes. The form may be
 * closed while a restore runs; a result after the close appears as a popup of its own, so a failure is not lost and a
 * success does not hide the form twice. {@link RestoreWalletPopup} draws the form.
 */
final class RestoreWalletFlow {
    interface Form {
        void showError(String text);

        // While busy the input and the restore button are disabled and the form says that the restore runs
        void setBusy(boolean busy);

        void clearInput();

        // Hides the form without the close handler, after a successful restore
        void hide();

        void showWarning(String text);

        void showInformation(String text);
    }

    private final Function<WalletRestoreForm.Input, CompletableFuture<WalletService.RestoreResult>> restore;
    private final Executor uiExecutor;
    private final Runnable onRestored;
    private final Form form;
    private boolean inProgress;
    private boolean closed;

    RestoreWalletFlow(Function<WalletRestoreForm.Input, CompletableFuture<WalletService.RestoreResult>> restore,
                      Executor uiExecutor,
                      Runnable onRestored,
                      Form form) {
        this.restore = restore;
        this.uiExecutor = uiExecutor;
        this.onRestored = onRestored;
        this.form = form;
    }

    void onOpened() {
        closed = false;
    }

    void onClosed() {
        closed = true;
        form.clearInput();
    }

    void start(String seedWordsText, String password, String confirmPassword) {
        if (inProgress) {
            return;
        }
        WalletRestoreForm.Result result = WalletRestoreForm.validate(seedWordsText, password, confirmPassword);
        if (result.error().isPresent()) {
            form.showError(result.error().get());
            return;
        }
        form.showError("");
        inProgress = true;
        form.setBusy(true);
        restore.apply(result.input().orElseThrow())
                .whenComplete((restoreResult, throwable) -> uiExecutor.execute(() -> finish(restoreResult, throwable)));
    }

    private void finish(WalletService.RestoreResult restoreResult, Throwable throwable) {
        inProgress = false;
        form.setBusy(false);
        if (throwable != null) {
            if (closed) {
                form.showWarning(WalletRestoreForm.toAfterCloseMessage(throwable));
            } else {
                form.showError(WalletRestoreForm.toErrorMessage(throwable));
            }
            return;
        }
        if (!closed) {
            form.hide();
            onClosed();
        }
        onRestored.run();
        form.showInformation(WalletRestoreForm.toSuccessMessage(restoreResult.importedKeysRestored()));
    }
}
