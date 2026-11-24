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

package bisq.desktop.main.content.authorized_role;

import java.util.function.BooleanSupplier;

/**
 * The result of a MuSig mediation or arbitration case as the close form had it when the agent asked for the close. The
 * confirmation names it, and it is sent as it is, also when the agent edits the form while the confirmation shows.
 *
 * @param text    Names the result
 * @param current Whether the case still has the state and the result which it had when the agent asked for the close
 * @param send    Closes the case with the result. Whether the case is closed afterwards.
 */
public record DisputeCaseDecision(String text, BooleanSupplier current, BooleanSupplier send) {
    public boolean isCurrent() {
        return current.getAsBoolean();
    }
}
