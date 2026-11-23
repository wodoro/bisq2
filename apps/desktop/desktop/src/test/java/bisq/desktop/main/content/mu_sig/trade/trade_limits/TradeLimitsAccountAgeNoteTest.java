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


package bisq.desktop.main.content.mu_sig.trade.trade_limits;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.trade.trade_limits.algorithm.MuSigTradeLimitsAlgorithmController;
import bisq.desktop.main.content.mu_sig.trade.trade_limits.overview.TradeLimitsOverviewController;
import bisq.desktop.main.content.mu_sig.trade.trade_limits.simulation.MuSigTradeLimitsSimulationController;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigTradeAmountLimitsPolicy;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BU-22: the trade limits pages describe the planned account age tiers and trade rate limit. While
 * {@link MuSigTradeAmountLimitsPolicy#ACCOUNT_AGE_TIERS_ACTIVE} is false, each page shows a note that they do not apply
 * in this release.
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class TradeLimitsAccountAgeNoteTest {
    private static final String NOTE_KEY = "muSig.trade.limits.accountAgeNotActive.note";
    private static final double OVERLAY_PAGE_WIDTH = 830;

    @BeforeAll
    static void useEnglish() {
        Res.setAndApplyLanguageTag("en");
    }

    // The simulation page animates its text fields
    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        WaitForAsyncUtils.waitForFxEvents();
        Transitions.setSettingsService(null);
    }

    @Test
    void theNoteSaysThatThePagesShowThePlannedDesignWithoutNumbers() {
        String note = Res.get(NOTE_KEY);

        assertThat(note).contains("planned design").contains("rate limit");
        // "Bisq 1" is a product name, not a number of the limit design
        assertThat(note.replace("Bisq 1", "Bisq")).doesNotContainPattern("[0-9]");
    }

    @Test
    void theHelperGivesNoNoteOnceTheTiersAreActive() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(TradeLimitsViewUtils.findAccountAgeNotActiveNote(true)).isEmpty();
            assertThat(TradeLimitsViewUtils.findAccountAgeNotActiveNote(false)
                    .flatMap(TradeLimitsAccountAgeNoteTest::findNote)
                    .map(Label::getText))
                    .contains(Res.get(NOTE_KEY));
        });
    }

    // An information note, grey like the street price and amount limit notes, not a yellow warning
    @Test
    void theNoteIconIsGrey() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            HBox note = TradeLimitsViewUtils.findAccountAgeNotActiveNote(false).orElseThrow();
            assertThat(note.getChildren().get(0).getStyleClass())
                    .contains("text-fill-grey-dimmed")
                    .doesNotContain("bisq-text-yellow");
        });
    }

    @Test
    void theOverviewAlgorithmAndSimulationPagesShowTheNote() {
        assertThat(MuSigTradeAmountLimitsPolicy.ACCOUNT_AGE_TIERS_ACTIVE).isFalse();
        List<Function<ServiceProvider, Parent>> pages = List.of(
                serviceProvider -> new TradeLimitsOverviewController(serviceProvider).getView().getRoot(),
                serviceProvider -> new MuSigTradeLimitsAlgorithmController(serviceProvider).getView().getRoot(),
                serviceProvider -> new MuSigTradeLimitsSimulationController(serviceProvider).getView().getRoot());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            for (Function<ServiceProvider, Parent> page : pages) {
                Parent root = page.apply(mock(ServiceProvider.class, RETURNS_DEEP_STUBS));
                assertThat(findNote(root)).isPresent();
            }
        });
    }

    // The note wraps and is shown in full on the algorithm page at a narrow width
    @Test
    void theNoteIsShownInFullOnTheAlgorithmPageAtANarrowWidth() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Region root = new MuSigTradeLimitsAlgorithmController(mock(ServiceProvider.class, RETURNS_DEEP_STUBS))
                    .getView().getRoot();
            Stage stage = ViewSnapshots.show(root, "bisq-content-bg", 700, 600);
            try {
                Label note = findNote(root).orElseThrow();
                ViewSnapshots.writeIfRequested(stage.getScene(), "trade-limits-algorithm-note-700");
                assertThat(ViewSnapshots.isShownInFull(note)).isTrue();
                assertThat(ViewSnapshots.isInside(note, stage.getScene())).isTrue();
            } finally {
                stage.close();
            }
        });
    }

    // In the trade limits overlay (980 x 690) the page is 830 px wide. A third line of the note pushed the Back and Next
    // buttons of the algorithm page below the visible part of the page when it opens, so the note takes two lines
    @Test
    void theNoteTakesAtMostTwoLinesAtTheWidthOfTheOverlay() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Region root = new MuSigTradeLimitsAlgorithmController(mock(ServiceProvider.class, RETURNS_DEEP_STUBS))
                    .getView().getRoot();
            Stage stage = ViewSnapshots.show(root, "bisq-content-bg", OVERLAY_PAGE_WIDTH, 600);
            try {
                Label note = findNote(root).orElseThrow();
                double noteHeight = note.getHeight();
                note.setText("Note");
                ViewSnapshots.layout(stage.getScene());
                double oneLineHeight = note.getHeight();

                assertThat(noteHeight).isGreaterThan(oneLineHeight).isLessThan(2.5 * oneLineHeight);
            } finally {
                stage.close();
            }
        });
    }

    private static Optional<Label> findNote(Parent parent) {
        List<Label> result = new ArrayList<>();
        collect(parent, result);
        return result.stream().filter(label -> Res.get(NOTE_KEY).equals(label.getText())).findFirst();
    }

    private static void collect(Parent parent, List<Label> result) {
        for (Node child : parent.getChildrenUnmodifiable()) {
            if (child instanceof Label label) {
                result.add(label);
            }
            if (child instanceof Parent childParent) {
                collect(childParent, result);
            }
        }
    }
}
