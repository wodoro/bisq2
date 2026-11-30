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

package bisq.support.dispute.mu_sig;

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.ZelleAccountPayload;
import bisq.support.dispute.SerializedSizeExceededException;
import org.junit.jupiter.api.Test;

import static bisq.support.dispute.ChatMessagePruning.MAX_SERIALIZED_SIZE;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// DR-13: the payment details of a trader are bounded like the dispute requests. The fields of the account payloads
// have bounds of their own; this bound holds for any payload type, also one whose fields are not bounded.
class MuSigDisputeCasePaymentDetailsResponseTest {
    @Test
    void aResponseOverTheBoundOfTheDisputeMessagesIsRefused() {
        AccountPayload<?> small = payloadOfSize(1_000);
        AccountPayload<?> large = payloadOfSize(MAX_SERIALIZED_SIZE);

        assertThatCode(() -> new MuSigDisputeCasePaymentDetailsResponse("trade-details",
                createUserProfile("trader").getNetworkId(), small, small)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new MuSigDisputeCasePaymentDetailsResponse("trade-details",
                createUserProfile("trader").getNetworkId(), small, large))
                .isInstanceOf(SerializedSizeExceededException.class);
    }

    // Log statements and exceptions can print the message; it holds the payment account data of both traders
    @Test
    void theAccountDataOfBothTradersIsNotPrinted() {
        MuSigDisputeCasePaymentDetailsResponse response = new MuSigDisputeCasePaymentDetailsResponse("trade-details",
                createUserProfile("trader").getNetworkId(),
                new ZelleAccountPayload("taker-account", "Private Taker Name", "private.taker@example.com"),
                new ZelleAccountPayload("maker-account", "Private Maker Name", "private.maker@example.com"));

        assertThat(response.toString())
                .contains("trade-details")
                .doesNotContain("Private Taker Name")
                .doesNotContain("private.taker@example.com")
                .doesNotContain("Private Maker Name")
                .doesNotContain("private.maker@example.com");
    }

    private static AccountPayload<?> payloadOfSize(int idLength) {
        AccountPayload<?> payload = mock(AccountPayload.class);
        when(payload.toProto(anyBoolean())).thenReturn(bisq.account.protobuf.AccountPayload.newBuilder()
                .setId("x".repeat(idLength))
                .build());
        return payload;
    }
}
