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

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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

    private boolean isBelowMinRequiredVersion() {
        return minRequiredVersion
                .filter(version -> !ApplicationVersion.getVersion().aboveOrEqual(new Version(version)))
                .isPresent();
    }
}
