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

package bisq.wallet;

import java.util.List;

/**
 * The question to ask before a send of a payment for which a settled send needs a confirmation: the send to confirm,
 * the other settled sends to the same address, and the last id given to a settled send. WalletService reads all three
 * under the lock which gives the ids, so every send up to that id is named or was not settled then. The confirmation
 * passes {@link #toConfirm()}'s id and {@link #lastSendId()} to WalletService.sendToAddressAfterConfirmation, which
 * refuses the send if a named payment changed after the question.
 */
public record SendQuestion(UnknownOutcomeSend toConfirm, List<UnknownOutcomeSend> others, long lastSendId) {
    public SendQuestion {
        others = List.copyOf(others);
    }
}
