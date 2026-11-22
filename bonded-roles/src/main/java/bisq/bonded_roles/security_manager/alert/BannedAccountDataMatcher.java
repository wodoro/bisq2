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

package bisq.bonded_roles.security_manager.alert;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Matches account data against the banned account data of the security manager. A ban lists the accounts of a user
 * separated by {@code |}, each with comma separated attributes such as a name or an account number. The account data
 * is banned when it contains any attribute, ignoring case. A short attribute also matches longer data which contains
 * it. A null set or null account data throws: a caller without data must not read the result as "not banned".
 */
public final class BannedAccountDataMatcher {
    private BannedAccountDataMatcher() {
    }

    public static boolean matches(Set<String> bannedAccountDataSet, String accountData) {
        return matchesAnyOf(bannedAccountDataSet.stream(), accountData);
    }

    static boolean matchesAnyOf(Stream<String> bannedAccountData, String accountData) {
        String lowerCaseAccountData = accountData.toLowerCase(Locale.ROOT);
        return bannedAccountData
                .flatMap(data -> Stream.of(data.split("\\|")))
                .flatMap(account -> Stream.of(account.split(",")))
                .map(attribute -> attribute.trim().toLowerCase(Locale.ROOT))
                .filter(attribute -> !attribute.isEmpty())
                .anyMatch(lowerCaseAccountData::contains);
    }
}
