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

package bisq.trade.bisq_easy.protocol.events;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The event queue and an exception of the state machine can print an event. Its toString leaves out the payment
 * account data, the Bitcoin address or invoice of the user and the payment proof.
 */
class BisqEasyTradeEventToStringTest {
    private static final String PRIVATE_VALUE = "private-sentinel-value";

    @Test
    void thePaymentAccountDataIsNotPrinted() {
        BisqEasyAccountDataEvent event = new BisqEasyAccountDataEvent(PRIVATE_VALUE);

        assertThat(event.toString()).doesNotContain(PRIVATE_VALUE).contains("BisqEasyAccountDataEvent");
    }

    @Test
    void theBitcoinPaymentDataIsNotPrinted() {
        BisqEasySendBtcAddressEvent event = new BisqEasySendBtcAddressEvent(PRIVATE_VALUE);

        assertThat(event.toString()).doesNotContain(PRIVATE_VALUE).contains("BisqEasySendBtcAddressEvent");
    }

    @Test
    void thePaymentProofIsNotPrinted() {
        BisqEasyConfirmBtcSentEvent event = new BisqEasyConfirmBtcSentEvent(Optional.of(PRIVATE_VALUE));

        assertThat(event.toString()).doesNotContain(PRIVATE_VALUE).contains("BisqEasyConfirmBtcSentEvent");
    }
}
