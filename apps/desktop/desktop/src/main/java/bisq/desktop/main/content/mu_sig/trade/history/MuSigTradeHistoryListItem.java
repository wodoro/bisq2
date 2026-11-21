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

import bisq.common.market.Market;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.components.table.DateTableItem;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.DateFormatter;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeFormatter;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Locale;

@Getter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class MuSigTradeHistoryListItem implements DateTableItem {
    @EqualsAndHashCode.Include
    private final String tradeId;
    private final String shortTradeId, dateString, timeString, directionalTitle, peersUserName, myUserName,
            btcAmountString, nonBtcAmountString, priceString, paymentMethodString, myRole, outcome, outcomeDetails;
    private final long date, btcAmount, nonBtcAmount, price;
    private final Market market;
    private final UserProfile myUserProfile, peersUserProfile;

    public MuSigTradeHistoryListItem(MuSigClosedTrade closedTrade) {
        MuSigContract contract = closedTrade.getContract();
        tradeId = closedTrade.getTradeId();
        shortTradeId = closedTrade.getShortTradeId();
        market = closedTrade.getMarket();
        // A trade which did not complete has no completed date; its take offer date orders it
        date = closedTrade.getTradeCompletedDate().orElse(closedTrade.getTakeOfferDate());
        dateString = DateFormatter.formatDate(date);
        timeString = DateFormatter.formatTime(date);
        myUserProfile = closedTrade.getMyUserProfile();
        myUserName = myUserProfile.getUserName();
        peersUserProfile = closedTrade.getPeerUserProfile();
        peersUserName = peersUserProfile.getUserName();
        directionalTitle = MuSigTradeFormatter.getDirectionalTitle(closedTrade.getDisplayOfferDirection());
        btcAmount = MuSigTradeUtils.getBtcSideMonetary(contract).getValue();
        btcAmountString = MuSigTradeFormatter.formatBtcSideAmount(contract);
        nonBtcAmount = MuSigTradeUtils.getNonBtcSideMonetary(contract).getValue();
        nonBtcAmountString = AmountFormatter.formatAmountWithCode(MuSigTradeUtils.getNonBtcSideMonetary(contract), true);
        price = MuSigTradeUtils.getPriceQuote(contract).getValue();
        priceString = MuSigTradeFormatter.formatPriceWithCode(contract);
        paymentMethodString = contract.getNonBtcSidePaymentMethodSpec().getShortDisplayString();
        myRole = MuSigTradeFormatter.getMakerTakerRole(closedTrade.isMaker());
        outcome = outcomeOf(closedTrade.getTradeState());
        outcomeDetails = outcomeDetailsOf(closedTrade.getTradeState());
    }

    // Only a trade in a final state is closed, and each final state is completed or failed. "Closed" is the fallback for
    // a final state which a later build adds (rule 14 of docs/specifications/trade/mu-sig/closed-trades.md)
    static String outcomeOf(MuSigTradeState state) {
        // The closures of the Warning path say how the funds left the trade (warning-path.md)
        if (state.isWarningPathClosure()) {
            return Res.get("muSig.trade.history.outcome." + state.name());
        }
        if (MuSigTrade.isCompleted(state)) {
            return Res.get("muSig.trade.history.outcome.completed");
        }
        return state == MuSigTradeState.FAILED || state == MuSigTradeState.FAILED_AT_PEER
                ? Res.get("muSig.trade.history.outcome.failed")
                : Res.get("muSig.trade.history.outcome.closed");
    }

    // The history has no closed trade screen, so the tooltip of a Warning path closure gives that screen's sentence:
    // where the funds went and what to do next
    static String outcomeDetailsOf(MuSigTradeState state) {
        return state.isWarningPathClosure()
                ? Res.get("muSig.trade.state.phase4.warningPath." + state.name())
                : outcomeOf(state);
    }

    boolean matches(String searchText) {
        return searchText.isEmpty()
                || contains(myUserName, searchText)
                || contains(peersUserName, searchText)
                || contains(tradeId, searchText)
                || contains(dateString, searchText)
                || contains(market.getMarketCodes(), searchText)
                || contains(btcAmountString, searchText)
                || contains(nonBtcAmountString, searchText)
                || contains(priceString, searchText)
                || contains(paymentMethodString, searchText)
                || contains(myRole, searchText)
                || contains(outcome, searchText);
    }

    private static boolean contains(String value, String searchText) {
        return value.toLowerCase(Locale.ROOT).contains(searchText);
    }
}
