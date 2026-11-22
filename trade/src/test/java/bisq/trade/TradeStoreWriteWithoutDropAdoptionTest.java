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

package bisq.trade;

import bisq.persistence.WriteWithoutDropPersistenceClient;
import bisq.trade.bisq_easy.BisqEasyTradeService;
import bisq.trade.mu_sig.MuSigTradeService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The store tests of the client without drop drive a test client, not the trade services. These tests fail when a
 * trade service writes its store with another client again, for example the rate limited one, which drops the write of
 * a state change during a running write (docs/specifications/persistence/store-write-results.md, "Trade stores").
 */
class TradeStoreWriteWithoutDropAdoptionTest {
    @Test
    void theMuSigTradeServiceWritesItsStoreWithoutDrop() {
        assertThat(WriteWithoutDropPersistenceClient.class.isAssignableFrom(MuSigTradeService.class)).isTrue();
    }

    // Belongs to the separate commit in which the Bisq Easy trade service adopts the client
    @Test
    void theBisqEasyTradeServiceWritesItsStoreWithoutDrop() {
        assertThat(WriteWithoutDropPersistenceClient.class.isAssignableFrom(BisqEasyTradeService.class)).isTrue();
    }
}
