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


package bisq.common.fsm;

/**
 * What an {@link Fsm} does with an event whose handling threw (see {@link Fsm#decideFailedEvent}).
 */
public enum FailedEventHandling {
    // The error transition: the Fsm fires the FsmErrorEvent and throws the FsmException to the caller
    FAIL,
    // The state stays and the event waits in the event queue for a later handleQueuedEvents
    KEEP,
    // The state stays and the event is discarded, for example a refused message whose sender can send a valid one
    DROP
}
