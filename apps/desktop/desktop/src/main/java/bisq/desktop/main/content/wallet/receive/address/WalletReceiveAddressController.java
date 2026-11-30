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

package bisq.desktop.main.content.wallet.receive.address;

import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.utils.KeyHandlerUtil;
import bisq.desktop.common.view.Controller;
import bisq.i18n.Res;
import bisq.wallet.UnusedAddressRefusal;
import bisq.wallet.WalletService;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.scene.input.KeyEvent;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

@Slf4j
public class WalletReceiveAddressController implements Controller {
    @Getter
    private final WalletReceiveAddressView view;
    private final WalletReceiveAddressModel model;
    private final WalletService walletService;
    private final Runnable onNextHandler;
    private final Consumer<Boolean> navigationButtonsVisibleHandler;
    // On the UI thread. A callback of an earlier request, which a retry can still send after the cancel, changes nothing
    private int requestGeneration;
    private Optional<CompletableFuture<ReceiveAddressEntry>> unusedAddressRequest = Optional.empty();

    public WalletReceiveAddressController(ServiceProvider serviceProvider,
                                          Consumer<Boolean> navigationButtonsVisibleHandler,
                                          Runnable onNextHandler) {
        this.navigationButtonsVisibleHandler = navigationButtonsVisibleHandler;
        this.onNextHandler = onNextHandler;

        model = new WalletReceiveAddressModel();
        view = new WalletReceiveAddressView(model, this);
        walletService = serviceProvider.getWalletService().orElseThrow();
    }

    public ReadOnlyStringProperty getReceiveAddress() {
        return model.getReceiveAddress();
    }

    public void reset() {
        cancelRequest();
        model.reset();
    }

    public boolean validate() {
        boolean isAddressNoteUnsaved = model.getIsAddressNoteEditable().get()
                && model.getReceiveAddressNote().get() != null
                && !model.getReceiveAddressNote().get().isBlank();
        boolean skipSavingAddressNote = model.getSkipSavingAddressNote().get();
        if (isAddressNoteUnsaved && !skipSavingAddressNote) {
            navigationButtonsVisibleHandler.accept(false);
            model.getShouldShowOverlay().set(true);
            return false;
        }

        return true;
    }

    @Override
    public void onActivate() {
        model.getSkipSavingAddressNote().set(false);
        // Back from the QR code the screen keeps its address, which can be a new one the user created
        if (model.getReceiveAddress().get() == null) {
            requestUnusedAddress();
        }
    }

    @Override
    public void onDeactivate() {
        cancelRequest();
    }

    void onGenerateQrCode() {
        onNextHandler.run();
    }

    void onTryAgain() {
        requestUnusedAddress();
    }

    void onCopyToClipboard() {
        ClipboardUtil.copyToClipboard(model.getReceiveAddress().get());
    }

    void onCreateNewReceiveAddress() {
        walletService.createReceiveAddress()
                .thenAccept(receiveAddressEntry -> {
                    UIThread.run(() -> {
                        model.getReceiveAddressEntry().set(receiveAddressEntry);
                        model.getReceiveAddress().set(receiveAddressEntry.getAddress());
                        model.getReceiveAddressNote().set(null);
                        updateIsNewAddress(true);
                    });
                });
    }

    void onSaveAddressNote() {
        UIThread.run(() -> {
            if (model.getReceiveAddressEntry().get() != null
                    && model.getReceiveAddressNote().get() != null) {
                String addressNote = model.getReceiveAddressNote().get().trim();
                if (addressNote.isEmpty()) {
                    return;
                }
                boolean wasUpdated = walletService.updateReceiveAddress(
                        model.getReceiveAddressEntry().get(), Optional.of(addressNote));
                if (wasUpdated) {
                    model.getIsAddressNoteEditable().set(false);
                }
            }
        });
    }

    void onClearAddressNote() {
        UIThread.run(() -> {
            model.getReceiveAddressNote().set("");
        });
    }

    void onAddAddressNote() {
        UIThread.run(() -> {
            boolean shouldShowAddressNote = model.getShouldShowAddressNote().get();
            model.getShouldShowAddressNote().set(!shouldShowAddressNote);
        });
    }

    void onProceedOverlay() {
        UIThread.run(() -> {
            model.getSkipSavingAddressNote().set(true);
            model.getShouldShowOverlay().set(false);
            navigationButtonsVisibleHandler.accept(true);
            onNextHandler.run();
        });
    }

    void onCloseOverlay() {
        if (model.getShouldShowOverlay().get()) {
            navigationButtonsVisibleHandler.accept(true);
            model.getShouldShowOverlay().set(false);
        }
    }

    void onKeyPressedWhileShowingOverlay(KeyEvent keyEvent) {
        KeyHandlerUtil.handleEnterKeyEvent(keyEvent, this::onProceedOverlay);
        KeyHandlerUtil.handleEscapeKeyEvent(keyEvent, this::onCloseOverlay);
    }

    private void requestUnusedAddress() {
        // One request per screen: an older one would ask on until the wallet recovers, unseen
        cancelRequest();
        int generation = ++requestGeneration;
        model.getAddressStatus().set(null);
        model.getAddressStatusIsError().set(false);
        model.getCanTryAgain().set(false);
        // A wallet whose first scan of the chain is not done gives no address yet, so the service asks again until it
        // does. Its callback runs once per refusal, also before getUnusedAddressWhileRecovering returns.
        CompletableFuture<ReceiveAddressEntry> request = walletService.getUnusedAddressWhileRecovering(() ->
                UIThread.run(() -> {
                    if (generation == requestGeneration) {
                        model.getAddressStatus().set(Res.get("wallet.receive.recovering"));
                    }
                }));
        unusedAddressRequest = Optional.of(request);
        request.whenComplete((receiveAddressEntry, throwable) -> UIThread.run(() -> {
            if (generation != requestGeneration) {
                return;
            }
            if (throwable == null) {
                model.getAddressStatus().set(null);
                model.getReceiveAddressEntry().set(receiveAddressEntry);
                model.getReceiveAddress().set(receiveAddressEntry.getAddress());
                model.getReceiveAddressNote().set(receiveAddressEntry.getNote().orElse(null));
                updateIsNewAddress(false);
            } else {
                boolean noChainSource = UnusedAddressRefusal.find(throwable)
                        .filter(UnusedAddressRefusal.NO_CHAIN_SOURCE::equals)
                        .isPresent();
                // No request runs any more, so the screen says how to get an address
                model.getAddressStatus().set(noChainSource
                        ? Res.get("wallet.receive.noChainSource")
                        : Res.get("wallet.receive.noAddress"));
                model.getAddressStatusIsError().set(true);
                // A transient failure, such as a restart of the daemon during a long scan, can pass. Without a chain
                // source no request gives an address
                model.getCanTryAgain().set(!noChainSource);
                log.warn("No unused receive address", throwable);
            }
        }));
    }

    private void cancelRequest() {
        requestGeneration++;
        unusedAddressRequest.ifPresent(request -> request.cancel(false));
        unusedAddressRequest = Optional.empty();
    }

    private void updateIsNewAddress(boolean isNewAddress) {
        model.getIsNewAddress().set(isNewAddress);
        model.getAddressTextFieldDescription().set(isNewAddress
                ? Res.get("wallet.receive.newUnusedAddress")
                : Res.get("wallet.receive.unusedAddress"));
        boolean hasNote = model.getReceiveAddressNote().get() != null;
        model.getIsAddressNoteEditable().set(isNewAddress && !hasNote);
        model.getShouldShowAddressNote().set(hasNote);
    }
}
