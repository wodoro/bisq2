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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.common.locale.LocaleRepository;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeHistoryListItemTest {
    private static Locale localeRepositoryDefaultLocale;

    // The item reads its texts from Res and formats its amounts with the locale of LocaleRepository. Both are static,
    // so the test sets them itself instead of relying on a test which ran before in the same JVM.
    @BeforeAll
    static void loadTextsAndLocale() {
        Res.setAndApplyLanguageTag("en");
        localeRepositoryDefaultLocale = LocaleRepository.getDefaultLocale();
        LocaleRepository.setDefaultLocale(Locale.US);
    }

    @AfterAll
    static void restoreLocale() {
        LocaleRepository.setDefaultLocale(localeRepositoryDefaultLocale);
    }

    @Test
    void aCompletedTradeShowsItsCompletedDateAndTheTradeData() throws Exception {
        MuSigTradeHistoryListItem item = new MuSigTradeHistoryListItem(MuSigHistoryTestTrades.closedTrade("offer-1",
                MuSigTradeState.BUYER_CLOSED_TRADE, Optional.of(1_800_000_000_000L), "alice"));

        assertThat(item.getDate()).isEqualTo(1_800_000_000_000L);
        assertThat(item.getOutcome()).isEqualTo(Res.get("muSig.trade.history.outcome.completed"));
        assertThat(item.getPeersUserName()).startsWith("alice");
        assertThat(item.getMarket().getQuoteCurrencyCode()).isEqualTo("EUR");
        assertThat(item.getBtcAmountString()).contains("0.01");
        assertThat(item.getNonBtcAmountString()).contains("350").contains("EUR");
        assertThat(item.getMyRole()).isEqualTo(Res.get("bisqEasy.openTrades.table.makerTakerRole.taker"));
        assertThat(item.matches("eur")).isTrue();
        assertThat(item.matches("bob")).isFalse();
    }

    // A failed trade has no completed date, so the take offer date orders it
    @Test
    void aTradeWithoutCompletedDateIsDatedByTheTakeOffer() throws Exception {
        MuSigTradeHistoryListItem item = new MuSigTradeHistoryListItem(MuSigHistoryTestTrades.closedTrade("offer-1",
                MuSigTradeState.FAILED, Optional.empty(), "alice"));

        assertThat(item.getDate()).isEqualTo(MuSigHistoryTestTrades.TAKE_OFFER_DATE);
        assertThat(item.getOutcome()).isEqualTo(Res.get("muSig.trade.history.outcome.failed"));
    }

    @Test
    void everyStateHasAnOutcome() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            String expected = state.isWarningPathClosure() ? "muSig.trade.history.outcome." + state.name()
                    : MuSigTrade.isCompleted(state) ? "muSig.trade.history.outcome.completed"
                    : state == MuSigTradeState.FAILED || state == MuSigTradeState.FAILED_AT_PEER
                    ? "muSig.trade.history.outcome.failed"
                    : "muSig.trade.history.outcome.closed";
            assertThat(MuSigTradeHistoryListItem.outcomeOf(state)).as("Outcome of %s", state)
                    .isEqualTo(Res.get(expected));
        }
    }

    // warning-path.md rule 18: a closure of the Warning path says how the funds left the trade, in a word or two which
    // fit the outcome column
    @Test
    void aWarningPathClosureSaysHowTheFundsLeftTheTrade() {
        assertThat(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE))
                .isEqualTo("Redirected");
        assertThat(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE))
                .isEqualTo("Redirected");
        assertThat(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.OWN_CLAIM_CLOSED_TRADE))
                .isEqualTo("Own claim");
        assertThat(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE))
                .isEqualTo("Peer claim");
        assertThat(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.PENALTY_CLOSED_TRADE))
                .isEqualTo("Penalty");
    }

    // The history keeps no closed trade screen, so the tooltip says whose penalty or claim it was and what to do next
    @Test
    void theOutcomeDetailsOfAWarningPathClosureAreTheSentenceOfTheClosedScreen() {
        assertThat(MuSigTradeHistoryListItem.outcomeDetailsOf(MuSigTradeState.PENALTY_CLOSED_TRADE))
                .isEqualTo(Res.get("muSig.trade.state.phase4.warningPath.PENALTY_CLOSED_TRADE"))
                .contains("your Bisq wallet took the funds");
        assertThat(MuSigTradeHistoryListItem.outcomeDetailsOf(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE))
                .isEqualTo(Res.get("muSig.trade.state.phase4.warningPath.PEERS_CLAIM_CLOSED_TRADE"));
        assertThat(MuSigTradeHistoryListItem.outcomeDetailsOf(MuSigTradeState.BUYER_CLOSED_TRADE))
                .isEqualTo(MuSigTradeHistoryListItem.outcomeOf(MuSigTradeState.BUYER_CLOSED_TRADE));
    }
}
