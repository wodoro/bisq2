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

package bisq.desktop_ui_harness_app;

import bisq.application.State;
import bisq.common.application.DevMode;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.platform.PlatformUtils;
import bisq.desktop.common.view.ViewLifecycleObservers;
import bisq.desktop_app.DesktopApplicationService;
import bisq.desktop_automation.DesktopAutomationServer;
import javafx.application.Platform;
import javafx.stage.Stage;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

@Slf4j
public class DesktopUiHarnessApp {
    private final AtomicReference<DesktopAutomationServer> desktopAutomationServer = new AtomicReference<>();
    private final AtomicReference<AutoCloseable> automationViewObserverRegistration = new AtomicReference<>();
    private final DesktopAutomationWindowObserver automationWindowObserver = new DesktopAutomationWindowObserver();
    private final CountDownLatch shutdownLatch = new CountDownLatch(1);

    public static void main(String[] args) {
        Thread.currentThread().setName("DesktopUiHarnessApp.main");
        try {
            new DesktopUiHarnessApp().run(args);
        } catch (Throwable throwable) {
            log.error("Desktop UI harness startup failed", throwable);
            System.exit(PlatformUtils.EXIT_FAILURE);
        }
    }

    private void run(String[] args) throws Exception {
        DesktopUiHarnessConfig config = DesktopUiHarnessConfig.fromSystemProperties();
        Runtime.getRuntime().addShutdownHook(new Thread(this::onShutdown));
        automationViewObserverRegistration.set(ViewLifecycleObservers.register(new DesktopAutomationViewObserver()));

        // As DesktopApp.main, which hides the executable that the fixtures need
        System.setProperty("javafx.sg.warn", "false");
        // The executable reads the stores when it is created
        MuSigClosedTradeFixture.fromProperties(System::getProperty).ifPresent(count ->
                writeClosedTradesInDevModeOnly(args, count));
        HarnessDesktopExecutable executable = new HarnessDesktopExecutable(args);
        MuSigOfferFixture.fromProperties(System::getProperty).ifPresent(request ->
                injectWhenInitialized(executable.applicationService(), request));

        Stage stage = new DesktopUiHarnessStageLocator(config.stageTimeoutMs(), config.fxTimeoutMs()).awaitStage();
        // Popups are no views; they are bound when their window shows
        Platform.runLater(automationWindowObserver::start);
        desktopAutomationServer.set(DesktopAutomationServer.start(stage, config.toAutomationConfig()));
        log.info("Desktop UI harness attached on {}:{}", config.bindHost(), config.bindPort());
        keepRunning();
    }

    private static void injectWhenInitialized(DesktopApplicationService applicationService,
                                              MuSigOfferFixture.Request request) {
        runOnceWhenInitialized(applicationService.getState(), () -> injectInDevModeOnly(DevMode::isDevMode,
                () -> MuSigOfferFixture.inject(applicationService.getServiceProvider(), request)));
    }

    // DevMode is set by the application service, which does not exist yet; the scenarios set the system property
    private static void writeClosedTradesInDevModeOnly(String[] args, int count) {
        if (!Boolean.parseBoolean(System.getProperty("application.devMode"))) {
            log.warn("Harness fixture: closed MuSig trades need -Dapplication.devMode=true and are not written");
            return;
        }
        Optional<Path> appDataDir = MuSigClosedTradeFixture.findAppDataDir(args);
        if (appDataDir.isEmpty()) {
            log.warn("Harness fixture: closed MuSig trades need --data-dir and are not written");
            return;
        }
        try {
            MuSigClosedTradeFixture.writeStoreIfAbsent(appDataDir.get(), count, System.currentTimeMillis());
        } catch (IOException | RuntimeException e) {
            log.error("Harness fixture: the closed MuSig trades could not be written", e);
        }
    }

    // The made-up maker and offer are for dev-mode scenarios only, as all fixture scenarios run in dev mode
    static void injectInDevModeOnly(BooleanSupplier isDevMode, Runnable inject) {
        if (!isDevMode.getAsBoolean()) {
            log.warn("Harness fixture: the MuSig offer needs application.devMode=true and is not added");
            return;
        }
        try {
            inject.run();
        } catch (RuntimeException e) {
            log.error("Harness fixture: the MuSig offer could not be added", e);
        }
    }

    // The observer runs at once with the current state, and the state can be set to APP_INITIALIZED again
    static void runOnceWhenInitialized(ReadOnlyObservable<State> applicationState, Runnable task) {
        AtomicBoolean done = new AtomicBoolean();
        applicationState.addObserver(state -> {
            if (state == State.APP_INITIALIZED && done.compareAndSet(false, true)) {
                task.run();
            }
        });
    }

    private void onShutdown() {
        log.info("Desktop UI harness shutting down");
        stopAutomationServer();
        shutdownLatch.countDown();
    }

    private void stopAutomationServer() {
        DesktopAutomationServer server = desktopAutomationServer.getAndSet(null);
        if (server != null) {
            server.stop();
        }
        Platform.runLater(automationWindowObserver::stop);
        AutoCloseable registration = automationViewObserverRegistration.getAndSet(null);
        if (registration != null) {
            try {
                registration.close();
            } catch (Exception e) {
                log.warn("Failed to unregister desktop automation view observer", e);
            }
        }
    }

    private void keepRunning() {
        log.info("Desktop UI harness main thread waiting for JVM shutdown");
        boolean interrupted = false;
        while (true) {
            try {
                shutdownLatch.await();
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                return;
            } catch (InterruptedException e) {
                interrupted = true;
                log.warn("Desktop UI harness main thread interrupted; keeping harness alive until JVM shutdown");
            }
        }
    }
}
