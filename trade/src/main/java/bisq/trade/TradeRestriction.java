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
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertDataUtils;
import bisq.common.application.ApplicationVersion;
import bisq.common.platform.Version;
import bisq.offer.Offer;
import bisq.user.profile.UserProfile;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A halt of trading and the minimum version for trading of the applicable emergency alerts, and the minimum version
 * which a maker needs. A trade service keeps it as one value in one field, so that a reader never combines the values
 * of one recompute with those of another (docs/specifications/trade/trade-restrictions.md).
 *
 * @param minRequiredVersion        The minimum version for trading of the app type of this node
 * @param minRequiredVersionOfMaker The highest minimum version for trading of the app types which make offers
 */
public record TradeRestriction(boolean haltTrading,
                               Optional<String> minRequiredVersion,
                               Optional<String> minRequiredVersionOfMaker) {
    public static final TradeRestriction NONE = new TradeRestriction(false, Optional.empty(), Optional.empty());

    public TradeRestriction {
        Objects.requireNonNull(minRequiredVersion, "minRequiredVersion");
        Objects.requireNonNull(minRequiredVersionOfMaker, "minRequiredVersionOfMaker");
    }

    /**
     * All values come from one copy of the alerts, so a change of the set between the reads cannot combine the
     * halt of one set with the minimum version of another.
     */
    public static TradeRestriction of(Collection<AuthorizedAlertData> alerts, AppType appType) {
        List<AuthorizedAlertData> snapshot = List.copyOf(alerts);
        return new TradeRestriction(AuthorizedAlertDataUtils.isTradingHalted(snapshot.stream(), appType),
                AuthorizedAlertDataUtils.findMinRequiredVersionForTrading(snapshot.stream(), appType),
                AuthorizedAlertDataUtils.findMinRequiredVersionForTradingOfAnyMaker(snapshot));
    }

    public boolean isRestricted() {
        return haltTrading || isBelowMinRequiredVersion();
    }

    public Optional<TradeRestrictedException> findViolation() {
        if (haltTrading) {
            return Optional.of(TradeRestrictedException.haltTrading());
        }
        return isBelowMinRequiredVersion()
                ? minRequiredVersion.map(TradeRestrictedException::minVersionRequired)
                : Optional.empty();
    }

    public void verifyTradingAllowed() {
        Optional<TradeRestrictedException> violation = findViolation();
        if (violation.isPresent()) {
            throw violation.get();
        }
    }

    /**
     * A node of a version which the alert restricts acknowledges a take offer request and drops it, so the take would
     * hang without an error. The node of the taker refuses the take instead. The version of the maker is the higher of
     * the version of its user profile, which the maker signed when it published the profile, and the version which
     * created the offer. Before the cutoff date of signature V1, a relay can change the version of an offer without
     * signature V2. A maker without a readable version is refused. The app type of the maker is unknown, so the
     * highest minimum version of any app type which makes offers applies, independent of the app type of this node
     * (see docs/specifications/trade/trade-restrictions.md).
     *
     * @param makerProfile The user profile of the maker, if the node knows it
     */
    public void verifyMakerMeetsMinVersion(Offer<?, ?> offer, Optional<UserProfile> makerProfile) {
        if (minRequiredVersionOfMaker.isPresent()
                && !isMakerVersionAtLeast(offer, makerProfile, new Version(minRequiredVersionOfMaker.get()))) {
            throw TradeRestrictedException.makerVersionBelowMinRequired(minRequiredVersionOfMaker.get());
        }
    }

    private static boolean isMakerVersionAtLeast(Offer<?, ?> offer,
                                                 Optional<UserProfile> makerProfile,
                                                 Version requiredVersion) {
        Stream<String> versionOfProfile = makerProfile.map(UserProfile::getApplicationVersion).stream();
        return Stream.concat(versionOfProfile, Stream.of(offer.getAppVersion()))
                .anyMatch(version -> isAtLeast(version, requiredVersion));
    }

    private static boolean isAtLeast(String version, Version requiredVersion) {
        try {
            return new Version(version).aboveOrEqual(requiredVersion);
        } catch (RuntimeException e) {
            // An empty or malformed version, or a part which does not fit into an int
            return false;
        }
    }

    private boolean isBelowMinRequiredVersion() {
        return minRequiredVersion
                .filter(version -> !ApplicationVersion.getVersion().aboveOrEqual(new Version(version)))
                .isPresent();
    }
}
