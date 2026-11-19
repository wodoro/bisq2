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

package bisq.settings;

import bisq.common.market.Market;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-26 (#4408): the settings drop a write within one second of the previous one, and before the trailing write they
// wrote the dropped state only with the next change or at shutdown, which a kill or a crash skips. A market selection
// changes two settings in one event, so the second one was lost after such an end. These tests use the production
// rate limit; each waits for the trailing write, about one rate period.
class SettingsServiceTrailingWriteTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market LTC_BTC = new Market("LTC", "BTC", "Litecoin", "Bitcoin");
    private static final Market XMR_BTC = new Market("XMR", "BTC", "Monero", "Bitcoin");
    private static final long WAIT_MS = 10_000;

    @Test
    void aChangeWithinTheRatePeriodOfTheLastWriteIsWrittenAfterThePeriod() {
        Persistence<SettingsStore> persistence = persistence();
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        SettingsService settingsService = initializedSettingsService(persistence);

        settingsService.setSelectedMuSigMarket(BTC_EUR);
        settingsService.setMuSigLastSelectedOtherMarket(LTC_BTC);

        SettingsStore lastWrite = lastWriteOf(persistence, 2);
        assertThat(lastWrite.selectedMuSigMarket.get()).isEqualTo(BTC_EUR);
        assertThat(lastWrite.muSigLastSelectedOtherMarket.get()).isEqualTo(LTC_BTC);
        assertThat(settingsService.isDropped()).isFalse();
    }

    // A write which still runs at the end of the rate period moves the trailing write by another period
    @Test
    void aChangeDuringAWriteWhichRunsLongerThanTheRatePeriodIsWrittenAfterThatWrite() {
        Persistence<SettingsStore> persistence = persistence();
        CompletableFuture<Void> slowWrite = new CompletableFuture<>();
        when(persistence.persistAsync(any()))
                .thenReturn(slowWrite)
                .thenReturn(CompletableFuture.completedFuture(null));
        SettingsService settingsService = initializedSettingsService(persistence);

        settingsService.setSelectedMuSigMarket(BTC_EUR);
        settingsService.setMuSigLastSelectedOtherMarket(LTC_BTC);
        verify(persistence, after(1500).times(1)).persistAsync(any());
        slowWrite.complete(null);

        SettingsStore lastWrite = lastWriteOf(persistence, 2);
        assertThat(lastWrite.muSigLastSelectedOtherMarket.get()).isEqualTo(LTC_BTC);
    }

    // After the shutdown of the service the dropped state is left to the shutdown hook of the persistence client
    @Test
    void noTrailingWriteRunsAfterTheShutdown() {
        Persistence<SettingsStore> persistence = persistence();
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        SettingsService settingsService = initializedSettingsService(persistence);

        settingsService.setSelectedMuSigMarket(BTC_EUR);
        settingsService.setMuSigLastSelectedOtherMarket(LTC_BTC);
        settingsService.shutdown().join();

        verify(persistence, after(1500).times(1)).persistAsync(any());
        assertThat(settingsService.isDropped()).isTrue();
    }

    // The stopped trailing write must not block the trailing writes of a later start of the same service
    @Test
    void aServiceWhichIsStartedAgainAfterItsShutdownWritesASkippedChangeLater() {
        Persistence<SettingsStore> persistence = persistence();
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        SettingsService settingsService = initializedSettingsService(persistence);
        settingsService.setSelectedMuSigMarket(BTC_EUR);
        settingsService.setMuSigLastSelectedOtherMarket(LTC_BTC);
        settingsService.shutdown().join();
        settingsService.initialize().join();

        settingsService.setMuSigLastSelectedOtherMarket(XMR_BTC);

        SettingsStore lastWrite = lastWriteOf(persistence, 2);
        assertThat(lastWrite.muSigLastSelectedOtherMarket.get()).isEqualTo(XMR_BTC);
    }

    private static SettingsStore lastWriteOf(Persistence<SettingsStore> persistence, int expectedWrites) {
        ArgumentCaptor<SettingsStore> written = ArgumentCaptor.forClass(SettingsStore.class);
        verify(persistence, timeout(WAIT_MS).times(expectedWrites)).persistAsync(written.capture());
        List<SettingsStore> writes = written.getAllValues();
        return writes.get(writes.size() - 1);
    }

    @SuppressWarnings("unchecked")
    private static Persistence<SettingsStore> persistence() {
        return mock(Persistence.class);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static SettingsService initializedSettingsService(Persistence<SettingsStore> persistence) {
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.SETTINGS), any(PersistableStore.class)))
                .thenReturn((Persistence) persistence);
        SettingsService settingsService = new SettingsService(persistenceService);
        settingsService.initialize().join();
        return settingsService;
    }
}
