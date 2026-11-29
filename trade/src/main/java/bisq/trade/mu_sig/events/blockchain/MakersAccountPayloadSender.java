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

package bisq.trade.mu_sig.events.blockchain;

import bisq.account.accounts.AccountPayload;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.protocol.handler.TradeMessageSender;
import bisq.user.banned.BannedUserService;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;

/**
 * Sends the maker's account data to the taker: at the maker's confirmation of the DepositTx
 * ({@link MakersDepositTxConfirmedEventHandler}) and once more per run of the app, at a resume, a confirmed snapshot or
 * the store of the taker's late message (MuSigProtocol.resendMakersAccountPayload), deposit-confirmation.md rule 8a.
 * The taker keeps the first data which matches the contract and ignores a copy. A maker without its own data, which
 * only a damaged store can cause, a maker while trading is restricted and a maker while its own profile or the taker's
 * is banned send nothing and keep the state, so that the trade keeps its other steps.
 */
@Slf4j
public final class MakersAccountPayloadSender implements TradeMessageSender<MuSigTrade> {
    private final ServiceProvider serviceProvider;
    private final MuSigTrade trade;

    public MakersAccountPayloadSender(ServiceProvider serviceProvider, MuSigTrade trade) {
        this.serviceProvider = serviceProvider;
        this.trade = trade;
    }

    /**
     * Returns whether the data was handed to the network. A send which fails later is logged; the network layer
     * resends a message which it could not deliver.
     */
    public boolean send() {
        checkState(trade.isMaker(), "Only the maker sends its account data at the confirmation");
        // The confirmation is a chain fact and moves the trade also while trading is restricted, but this send is a
        // trade message like the others which a restriction holds back. The resume at the lift, or the next confirmed
        // snapshot, sends it (rule 8a)
        if (serviceProvider.getMuSigTradeService().isTradeRestricted()) {
            log.info("Trading is restricted, so the account data of trade {} goes to the taker once the restriction "
                    + "is lifted and the DepositTx is confirmed.", trade.getShortId());
            return false;
        }
        // TradeMessageSender fails such a send at once. Reporting it as handed to the network would use the one copy of
        // this run, so the taker would get no data before the maker's next run; the first confirmed snapshot after the
        // end of the ban sends it (rule 8a)
        BannedUserService bannedUserService = serviceProvider.getUserService().getBannedUserService();
        if (bannedUserService.isUserProfileBanned(trade.getMyIdentity().getNetworkId())
                || bannedUserService.isUserProfileBanned(trade.getPeer().getNetworkId())) {
            log.info("A profile of trade {} is banned, so the account data goes to the taker once the ban has ended "
                    + "and the DepositTx is confirmed.", trade.getShortId());
            return false;
        }
        Optional<AccountPayload<?>> myAccountPayload = trade.getMyself().getAccountPayload();
        if (myAccountPayload.isEmpty()) {
            log.error("The own account data of trade {} is missing, so the taker does not get the maker's account "
                    + "data.", trade.getId());
            return false;
        }
        sendMessage(new SendAccountPayloadMessage(StringUtils.createUid(),
                        trade.getId(),
                        trade.getProtocolVersion(),
                        trade.getMyIdentity().getNetworkId(),
                        trade.getPeer().getNetworkId(),
                        myAccountPayload.get()),
                serviceProvider,
                trade)
                .whenComplete((result, throwable) -> {
                    if (throwable != null) {
                        log.warn("The send of the account data of trade {} to the taker failed: {}",
                                trade.getShortId(), throwable.toString());
                    }
                });
        return true;
    }
}
