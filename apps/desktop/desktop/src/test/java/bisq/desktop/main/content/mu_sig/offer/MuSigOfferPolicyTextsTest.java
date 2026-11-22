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

import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigOfferPolicy.Rejection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MuSigOfferPolicyTextsTest {
    @BeforeAll
    static void loadEnglishBundles() {
        Res.setAndApplyLanguageTag("en");
    }

    // The create and the take flow show the same text for a rejection, so every rejection needs its own resolved text
    @Test
    void everyRejectionHasItsOwnResolvedText() {
        for (Rejection rejection : Rejection.values()) {
            String text = MuSigOfferPolicyTexts.get(rejection);
            assertFalse(text.isBlank(), rejection.name());
            assertFalse(text.startsWith("MISSING") || text.startsWith("["), rejection + ": " + text);
        }
        long distinctTexts = Arrays.stream(Rejection.values()).map(MuSigOfferPolicyTexts::get).distinct().count();
        assertEquals(Rejection.values().length, distinctTexts);
    }
}
