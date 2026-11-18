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
package bisq.trade.mu_sig.events;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigReportErrorMessageHandlerTest {
    // A peer could otherwise write lines into our log that look like our own
    @Test
    void thePeersTextsReachTheLogOnOneLine() {
        String logged = MuSigReportErrorMessageHandler.forLog("boom\n2026-11-18 INFO fake line\r\u2028\u0007end");

        assertThat(logged).doesNotContain("\n", "\r", "\u2028", "\u0007");
        assertThat(logged).isEqualTo("boom\\n2026-11-18 INFO fake line???end");
    }
}
