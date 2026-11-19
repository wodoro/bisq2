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

import bisq.account.AccountService;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.TradeTermsOption;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BU-34: the offer list showed a fixed "15%" deposit and threw for an offer whose maker profile was not known yet
class MuSigOfferListItemTest {
    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void theDepositIsTheOneOfTheOffer() {
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new CollateralOption(0.25, 0.25)))).isEqualTo("25%");
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new CollateralOption(0.3, 0.15)))).isEqualTo("30% / 15%");
        assertThat(MuSigOfferListItem.formatDeposit(List.of(new TradeTermsOption("terms"))))
                .isEqualTo(Res.get("data.na"));
    }

    @Test
    void aKnownMakerGivesAnItemWithTheDepositOfTheOffer() {
        MuSigOffer offer = MuSigDesktopTestTrades.takersTrade("list-item-offer").getOffer();
        UserProfile maker = mock(UserProfile.class);
        when(maker.getUserName()).thenReturn("maker");
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile(offer.getMakersUserProfileId())).thenReturn(Optional.of(maker));

        Optional<MuSigOfferListItem> item = MuSigOfferListItem.create(offer,
                mock(MarketPriceService.class, RETURNS_DEEP_STUBS),
                userProfileService,
                mock(IdentityService.class, RETURNS_DEEP_STUBS),
                mock(ReputationService.class, RETURNS_DEEP_STUBS),
                mock(AccountService.class, RETURNS_DEEP_STUBS));

        assertThat(item).isPresent();
        assertThat(item.get().getDeposit()).isEqualTo("25%");
        assertThat(item.get().getMakerUserProfile()).isSameAs(maker);
        assertThat(item.get().getMaker()).isEqualTo("maker");
        item.get().dispose();
    }

    @Test
    void anOfferOfAnUnknownMakerIsNotListedYet() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMakersUserProfileId()).thenReturn("unknown-maker");
        when(offer.getShortId()).thenReturn("abc");
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.findUserProfile("unknown-maker")).thenReturn(Optional.empty());

        assertThat(MuSigOfferListItem.create(offer,
                mock(MarketPriceService.class),
                userProfileService,
                mock(IdentityService.class),
                mock(ReputationService.class),
                mock(AccountService.class))).isEmpty();
    }
}
