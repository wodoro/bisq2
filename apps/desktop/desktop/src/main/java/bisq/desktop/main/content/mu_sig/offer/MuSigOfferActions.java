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

package bisq.desktop.main.content.mu_sig.offer;

/**
 * Copy and edit of an own MuSig offer are not built (bisq2#4833, #4133; maintainer scope ruling of 2026-03-22 on
 * bisq2#4351). My offers and the Offerbook add their copy and edit icons only while the constant is true, so that no
 * icon without an action shows. The rules a copy and an edit must follow are in create-offer.md, section "Copy and
 * edit (not implemented)".
 */
public final class MuSigOfferActions {
    public static final boolean COPY_OFFER_AVAILABLE = false;
    public static final boolean EDIT_OFFER_AVAILABLE = false;

    private MuSigOfferActions() {
    }
}
