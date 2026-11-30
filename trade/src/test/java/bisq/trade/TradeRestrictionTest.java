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

package bisq.trade;

import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.offer.Offer;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.util.AbstractCollection;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TradeRestrictionTest {
    @Test
    void noAlertRestrictsNothing() {
        TradeRestriction restriction = TradeRestriction.of(List.of(), AppType.DESKTOP);

        assertThat(restriction).isEqualTo(TradeRestriction.NONE);
        assertThat(restriction.isRestricted()).isFalse();
        assertThat(restriction.findViolation()).isEmpty();
    }

    @Test
    void aHaltOfTradingRestricts() {
        TradeRestriction restriction = TradeRestriction.of(List.of(alert(true, Optional.empty())), AppType.DESKTOP);

        assertThat(restriction.isRestricted()).isTrue();
        assertThat(restriction.findViolation()).hasValueSatisfying(violation ->
                assertThat(violation.getRestriction()).isEqualTo(TradeRestrictedException.Restriction.HALT_TRADING));
        assertThatThrownBy(restriction::verifyTradingAllowed).isInstanceOf(TradeRestrictedException.class);
    }

    @Test
    void aMinimumVersionAboveTheRunningVersionRestricts() {
        TradeRestriction restriction = TradeRestriction.of(List.of(alert(false, Optional.of("99.0.0"))),
                AppType.DESKTOP);

        assertThat(restriction.isRestricted()).isTrue();
        assertThat(restriction.findViolation()).hasValueSatisfying(violation ->
                assertThat(violation.getMinRequiredVersion()).isEqualTo("99.0.0"));
    }

    @Test
    void aMinimumVersionWhichTheRunningVersionReachesRestrictsNothing() {
        TradeRestriction restriction = TradeRestriction.of(List.of(alert(false, Optional.of("0.0.1"))),
                AppType.DESKTOP);

        assertThat(restriction.isRestricted()).isFalse();
        assertThat(restriction.findViolation()).isEmpty();
        assertThat(restriction.minRequiredVersion()).contains("0.0.1");
    }

    // A collection which shows its content to its first iteration only stands for a change between two reads
    @Test
    void allValuesComeFromOneReadOfTheAlerts() {
        List<AuthorizedAlertData> content = List.of(alert(true, Optional.empty()),
                alert(false, Optional.of("99.0.0")));
        AtomicInteger iterations = new AtomicInteger();
        Collection<AuthorizedAlertData> changing = new AbstractCollection<>() {
            @Override
            public Iterator<AuthorizedAlertData> iterator() {
                return iterations.getAndIncrement() == 0
                        ? content.iterator()
                        : List.<AuthorizedAlertData>of().iterator();
            }

            @Override
            public int size() {
                return iterations.get() == 0 ? content.size() : 0;
            }
        };

        TradeRestriction restriction = TradeRestriction.of(changing, AppType.DESKTOP);

        assertThat(restriction).isEqualTo(new TradeRestriction(true, Optional.of("99.0.0"), Optional.of("99.0.0")));
    }

    // The taker does not know the app type of the maker, so an alert for another app type which makes offers applies to
    // the maker, while it does not restrict this node
    @Test
    void aMinimumVersionForAnotherMakerAppTypeAppliesToTheMakerOnly() {
        TradeRestriction restriction = TradeRestriction.of(
                List.of(alert(false, Optional.of("99.0.0"), AppType.MOBILE_NODE)), AppType.DESKTOP);

        assertThat(restriction.isRestricted()).isFalse();
        assertThat(restriction.minRequiredVersion()).isEmpty();
        assertThat(restriction.minRequiredVersionOfMaker()).contains("99.0.0");
        assertThatThrownBy(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.13"), Optional.empty()))
                .isInstanceOf(TradeRestrictedException.class);
    }

    private static AuthorizedAlertData alert(boolean haltTrading, Optional<String> minVersion) {
        return alert(haltTrading, minVersion, AppType.DESKTOP);
    }

    private static AuthorizedAlertData alert(boolean haltTrading, Optional<String> minVersion, AppType appType) {
        return new AuthorizedAlertData(haltTrading ? "haltAlertId" : "minVersionAlertId",
                System.currentTimeMillis(),
                AlertType.EMERGENCY,
                Optional.empty(),
                Optional.of("Alert"),
                haltTrading,
                minVersion.isPresent(),
                minVersion,
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.empty(),
                appType);
    }

    // A null minimum version would fail only later, in the first restriction check
    @Test
    void aMissingMinimumVersionIsRejectedAtTheConstruction() {
        assertThatThrownBy(() -> new TradeRestriction(true, null, Optional.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TradeRestriction(true, Optional.empty(), null))
                .isInstanceOf(NullPointerException.class);
    }

    // The version of the maker is the higher of the version of its profile and the version which created the offer
    @Test
    void aMakerBelowTheMinimumVersionIsRefused() {
        TradeRestriction restriction = new TradeRestriction(false, Optional.empty(), Optional.of("2.1.14"));

        assertThatThrownBy(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.13"),
                Optional.of(profileOfVersion("2.1.13"))))
                .isInstanceOfSatisfying(TradeRestrictedException.class, e -> {
                    assertThat(e.getRestriction())
                            .isEqualTo(TradeRestrictedException.Restriction.MAKER_VERSION_BELOW_MIN_REQUIRED);
                    assertThat(e.findMinRequiredVersion()).contains("2.1.14");
                });
        assertThatThrownBy(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.13"), Optional.empty()))
                .isInstanceOf(TradeRestrictedException.class);
        assertThatThrownBy(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("x"),
                Optional.of(profileOfVersion(""))))
                .isInstanceOf(TradeRestrictedException.class);
    }

    @Test
    void aMakerWhoseProfileOrOfferHasTheMinimumVersionIsAccepted() {
        TradeRestriction restriction = new TradeRestriction(false, Optional.empty(), Optional.of("2.1.14"));

        assertThatCode(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.13"),
                Optional.of(profileOfVersion("2.1.14")))).doesNotThrowAnyException();
        assertThatCode(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.14"),
                Optional.of(profileOfVersion("2.1.13")))).doesNotThrowAnyException();
        assertThatCode(() -> restriction.verifyMakerMeetsMinVersion(offerOfVersion("2.1.14"), Optional.empty()))
                .doesNotThrowAnyException();
    }

    @Test
    void withoutAMinimumVersionTheMakerIsNotChecked() {
        assertThatCode(() -> TradeRestriction.NONE.verifyMakerMeetsMinVersion(offerOfVersion(""), Optional.empty()))
                .doesNotThrowAnyException();
    }

    private static Offer<?, ?> offerOfVersion(String appVersion) {
        Offer<?, ?> offer = mock(Offer.class);
        when(offer.getAppVersion()).thenReturn(appVersion);
        return offer;
    }

    private static UserProfile profileOfVersion(String version) {
        UserProfile profile = mock(UserProfile.class);
        when(profile.getApplicationVersion()).thenReturn(version);
        return profile;
    }
}
