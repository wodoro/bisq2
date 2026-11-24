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

package bisq.desktop_ui_harness_app;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountOrigin;
import bisq.account.accounts.crypto.MoneroAccount;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.accounts.fiat.HalCashAccount;
import bisq.account.accounts.fiat.HalCashAccountPayload;
import bisq.account.accounts.fiat.MercadoPagoAccount;
import bisq.account.accounts.fiat.MercadoPagoAccountPayload;
import bisq.account.accounts.fiat.SepaAccount;
import bisq.account.accounts.fiat.SepaAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.timestamp.KeyType;
import bisq.common.util.StringUtils;
import bisq.security.keys.KeyGeneration;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Adds made-up payment accounts of the user, as the payment account screens make them, so that a scenario does not walk
 * through their forms. A second start with the same data directory finds them by their names.
 */
@Slf4j
final class PaymentAccountFixture {
    // One or more AccountChoice names, separated by commas
    static final String ACCOUNTS_PROPERTY = "bisq.desktopUiHarness.fixture.accounts";

    enum AccountChoice {
        HAL_CASH("Harness HalCash"),
        SEPA("Harness SEPA"),
        // For BTC/ARS, a market with a street price notice
        MERCADO_PAGO("Harness Mercado Pago"),
        // For XMR/BTC, a market with Bitcoin as the quote currency
        MONERO("Harness Monero");

        final String accountName;

        AccountChoice(String accountName) {
            this.accountName = accountName;
        }
    }

    private PaymentAccountFixture() {
    }

    static List<AccountChoice> fromProperties(Function<String, String> propertyReader) {
        String value = propertyReader.apply(ACCOUNTS_PROPERTY);
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            return Arrays.stream(value.split(",")).map(name -> AccountChoice.valueOf(name.trim())).distinct().toList();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + ACCOUNTS_PROPERTY, e);
        }
    }

    static void addAccounts(AccountService accountService, List<AccountChoice> choices) {
        choices.stream()
                .filter(choice -> accountService.findAccount(choice.accountName).isEmpty())
                .forEach(choice -> {
                    accountService.addPaymentAccount(createAccount(choice));
                    log.info("Harness fixture: payment account {} added", choice.accountName);
                });
    }

    static Account<? extends PaymentMethod<?>, ?> createAccount(AccountChoice choice) {
        String payloadId = StringUtils.createUid();
        return switch (choice) {
            case HAL_CASH -> new HalCashAccount(StringUtils.createUid(),
                    System.currentTimeMillis(),
                    choice.accountName,
                    new HalCashAccountPayload(payloadId, "+34600000000"),
                    KeyGeneration.generateDefaultEcKeyPair(),
                    KeyType.EC,
                    AccountOrigin.BISQ2_NEW);
            case SEPA -> new SepaAccount(StringUtils.createUid(),
                    System.currentTimeMillis(),
                    choice.accountName,
                    new SepaAccountPayload(payloadId, "Harness User", "DE89370400440532013000", "DEUTDEFF", "DE",
                            List.of("DE", "ES")),
                    KeyGeneration.generateDefaultEcKeyPair(),
                    KeyType.EC,
                    AccountOrigin.BISQ2_NEW);
            case MERCADO_PAGO -> new MercadoPagoAccount(StringUtils.createUid(),
                    System.currentTimeMillis(),
                    choice.accountName,
                    new MercadoPagoAccountPayload(payloadId, "Harness User", "harness-user"),
                    KeyGeneration.generateDefaultEcKeyPair(),
                    KeyType.EC,
                    AccountOrigin.BISQ2_NEW);
            case MONERO -> new MoneroAccount(StringUtils.createUid(),
                    System.currentTimeMillis(),
                    choice.accountName,
                    new MoneroAccountPayload(payloadId, "harness-monero-address", false, Optional.empty(), Optional.empty(),
                            Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.empty(),
                            Optional.empty(), Optional.empty(), Optional.empty()),
                    KeyGeneration.generateDefaultEcKeyPair(),
                    KeyType.EC,
                    AccountOrigin.BISQ2_NEW);
        };
    }
}
