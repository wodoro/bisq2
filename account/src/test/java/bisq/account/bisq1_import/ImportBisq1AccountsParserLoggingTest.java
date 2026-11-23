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

package bisq.account.bisq1_import;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The Bisq 1 export holds account data such as the Monero private view key, so an account which fails to parse must
// not end up in the log with its data, also not at debug level
class ImportBisq1AccountsParserLoggingTest {
    private static final String PRIVATE_VIEW_KEY = "f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06";
    private static final String MAIN_ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";

    private final Logger logger = (Logger) LoggerFactory.getLogger(ImportBisq1AccountsParser.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level previousLevel;

    @BeforeEach
    void captureLog() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }

    @Test
    void aMoneroAccountWhichFailsToParseIsLoggedWithoutItsData() throws Exception {
        // XmrSubAddress is missing, so the parser fails after it has read the private view key
        String extraData = "{\"UseXMmrSubAddresses\": \"1\", \"XmrMainAddress\": \"" + MAIN_ADDRESS + "\", " +
                "\"XmrPrivateViewKey\": \"" + PRIVATE_VIEW_KEY + "\", \"XmrAccountIndex\": \"0\", " +
                "\"XmrSubAddressIndex\": \"1\"}";

        assertThat(ImportBisq1AccountsParser.parseAccounts(export(extraData))).isEmpty();

        assertNoAccountDataLogged();
        assertThat(messages()).anyMatch(message -> message.contains("accountId=xmr-account-id")
                && message.contains("paymentMethodId=BLOCK_CHAINS")
                && message.contains("Missing field: XmrSubAddress"));
    }

    // A message of a JDK exception can carry the value it failed on
    @Test
    void theValueInAnExceptionMessageIsNotLogged() throws Exception {
        String extraData = "{\"UseXMmrSubAddresses\": \"1\", \"XmrMainAddress\": \"" + MAIN_ADDRESS + "\", " +
                "\"XmrPrivateViewKey\": \"" + PRIVATE_VIEW_KEY + "\", \"XmrSubAddress\": \"" + MAIN_ADDRESS + "\", " +
                "\"XmrAccountIndex\": \"" + PRIVATE_VIEW_KEY + "\", \"XmrSubAddressIndex\": \"1\"}";

        assertThat(ImportBisq1AccountsParser.parseAccounts(export(extraData))).isEmpty();

        assertNoAccountDataLogged();
        assertThat(messages()).anyMatch(message -> message.contains("NumberFormatException"));
    }

    // A parse failure of the whole file: Jackson quotes the token around the error in the exception message
    @Test
    void aFileWhichFailsToParseIsLoggedAndThrownWithoutItsContent() {
        String json = "{\"accounts\": [{\"XmrPrivateViewKey\": \"" + PRIVATE_VIEW_KEY + "\" " + PRIVATE_VIEW_KEY + "}]}";

        assertThatThrownBy(() -> ImportBisq1AccountsParser.parseAccounts(json))
                .isInstanceOf(RuntimeException.class)
                .hasNoCause()
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(PRIVATE_VIEW_KEY));

        assertNoAccountDataLogged();
        assertThat(messages()).anyMatch(message -> message.contains("importBisq1AccountData failed")
                && message.contains("JsonParseException at line 1, column"));
        assertThat(appender.list).allSatisfy(event -> {
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getArgumentArray()).allSatisfy(argument ->
                    assertThat(String.valueOf(argument)).doesNotContain(PRIVATE_VIEW_KEY));
        });
    }

    private void assertNoAccountDataLogged() {
        List<ILoggingEvent> events = appender.list;
        assertThat(events).isNotEmpty();
        for (ILoggingEvent event : events) {
            assertThat(event.getFormattedMessage()).doesNotContain(PRIVATE_VIEW_KEY).doesNotContain(MAIN_ADDRESS);
            if (event.getThrowableProxy() != null) {
                assertThat(ThrowableProxyUtil.asString(event.getThrowableProxy()))
                        .doesNotContain(PRIVATE_VIEW_KEY)
                        .doesNotContain(MAIN_ADDRESS);
            }
        }
    }

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String export(String extraData) throws Exception {
        KeyPair dsaKeyPair = KeyPairGenerator.getInstance("DSA").generateKeyPair();
        Base64.Encoder base64 = Base64.getEncoder();
        return "{\"privateDsaSignatureKeyAsBase64\": \"" + base64.encodeToString(dsaKeyPair.getPrivate().getEncoded()) + "\", " +
                "\"publicDsaSignatureKeyAsBase64\": \"" + base64.encodeToString(dsaKeyPair.getPublic().getEncoded()) + "\", " +
                "\"accounts\": [{\"id\": \"xmr-account-id\", \"accountName\": \"XMR\", \"creationDate\": 1700000000000, " +
                "\"paymentMethod\": {\"id\": \"BLOCK_CHAINS\"}, " +
                "\"selectedTradeCurrency\": {\"code\": \"XMR\"}, " +
                "\"paymentAccountPayload\": {\"id\": \"xmr-account-id\", \"address\": \"" + MAIN_ADDRESS + "\", " +
                "\"excludeFromJsonDataMap\": {\"salt\": \"00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff\"}}, " +
                "\"extraData\": " + extraData + "}]}";
    }
}
