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

package bisq.wallet.musigd;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

// The cookie format of bisq-musig rpc/src/auth.rs (ADR-0009 D2): every key once, no other key, version 1
class MusigdCookieTest {
    static final String INSTANCE_ID = "00112233445566778899aabbccddeeff";
    static final String TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    static final String VALID = "version=1\npid=4242\nport=50123\ninstance-id=" + INSTANCE_ID + "\ntoken=" + TOKEN + "\n";

    @TempDir
    Path dir;

    @Test
    void aValidCookieIsParsed() throws MusigdCookieException {
        MusigdCookie cookie = MusigdCookie.parse(VALID);

        assertThat(cookie.getPid()).isEqualTo(4242);
        assertThat(cookie.getPort()).isEqualTo(50123);
        assertThat(cookie.getInstanceIdHex()).isEqualTo(INSTANCE_ID);
        assertThat(cookie.bearerHeaderValue()).isEqualTo("Bearer " + TOKEN);
    }

    @Test
    void upperCaseHexIsSentAsTheLowerCaseTokenMusigdAccepts() throws MusigdCookieException {
        MusigdCookie cookie = MusigdCookie.parse(VALID.replace(TOKEN, TOKEN.toUpperCase()));

        assertThat(cookie.bearerHeaderValue()).isEqualTo("Bearer " + TOKEN);
    }

    @Test
    void theTokenIsNotInTheTextForm() throws MusigdCookieException {
        assertThat(MusigdCookie.parse(VALID).toString()).doesNotContain(TOKEN).contains("50123");
    }

    @Test
    void malformedCookiesAreRefusedWithoutEchoingTheirContent() {
        String[] malformed = {
                "",
                VALID.replace("version=1", "version=2"),
                VALID.replace("pid=4242\n", ""),
                VALID.replace("port=50123", "port=0"),
                VALID.replace("port=50123", "port=65536"),
                VALID.replace("port=50123", "port=+5"),
                VALID.replace("pid=4242", "pid=-1"),
                VALID.replace(INSTANCE_ID, INSTANCE_ID.substring(2)),
                VALID.replace(TOKEN, TOKEN.substring(1) + "g"),
                VALID.replace(TOKEN, TOKEN + "00"),
                VALID + "extra=1\n",
                VALID + "port=50124\n",
                VALID.replace("\n", "\r\n"),
                VALID.replace("token=", "token ="),
                "\n" + VALID,
        };
        for (String text : malformed) {
            assertThatThrownBy(() -> MusigdCookie.parse(text))
                    .as(text)
                    .isInstanceOf(MusigdCookieException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(TOKEN.substring(0, 16)));
        }
    }

    @Test
    void aCookieWithoutTheFinalNewlineIsAccepted() throws MusigdCookieException {
        assertThat(MusigdCookie.parse(VALID.substring(0, VALID.length() - 1)).getPort()).isEqualTo(50123);
    }

    @Test
    void anOwnerOnlyCookieFileIsRead() throws Exception {
        Path file = writeCookie("rw-------");

        assertThat(MusigdCookie.read(file).getPort()).isEqualTo(50123);
    }

    @Test
    void aCookieOthersCanReadOrWriteIsRefused() throws Exception {
        for (String mode : new String[]{"rw-r-----", "rw----r--", "rw--w----", "rw-----w-"}) {
            Path file = writeCookie(mode);

            assertThatThrownBy(() -> MusigdCookie.read(file))
                    .as(mode)
                    .isInstanceOfSatisfying(MusigdCookieException.class,
                            e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.INSECURE_PERMISSIONS));
        }
    }

    // The owner-only mode alone would admit a 0600 cookie of another user (readable by root or a shared account)
    @Test
    void aCookieOfAnotherUserIsRefused() throws Exception {
        Path file = writeCookie("rw-------");
        UserPrincipal someoneElse = () -> "someone-else";

        assertThatThrownBy(() -> MusigdCookie.read(file, () -> someoneElse))
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.WRONG_OWNER));
        assertThat(MusigdCookie.read(file, () -> Files.getOwner(file)).getPort()).isEqualTo(50123);
    }

    @Test
    void twoCookiesOfOneRunAreEqualWhateverTheirToken() throws MusigdCookieException {
        MusigdCookie a = MusigdCookie.parse(VALID);
        MusigdCookie b = MusigdCookie.parse(VALID.replace(TOKEN, "c".repeat(64)));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
    }

    @Test
    void aLinkToACookieIsRefused() throws Exception {
        Path target = writeCookie("rw-------");
        Path link = Files.createSymbolicLink(dir.resolve("link.cookie"), target);

        assertThatThrownBy(() -> MusigdCookie.read(link))
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.NOT_A_REGULAR_FILE));
    }

    @Test
    void aMissingCookieIsReportedAsMissing() {
        assertThatThrownBy(() -> MusigdCookie.read(dir.resolve("musigd.cookie")))
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.MISSING));
    }

    @Test
    void anOversizedCookieIsRefused() throws Exception {
        Path file = writeCookie("rw-------");
        Files.writeString(file, VALID + "x".repeat(MusigdCookie.MAX_SIZE), StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> MusigdCookie.read(file))
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.MALFORMED));
    }

    @Test
    void theDefaultCookieIsInTheMusigdDataDirectoryOfTheApp() {
        assertThat(MusigdCookie.defaultFile(dir)).isEqualTo(dir.resolve("musigd").resolve("data").resolve("musigd.cookie"));
    }

    // The owner-only rule exists only where the file system has POSIX permissions (MusigdCookie.read)
    private Path writeCookie(String mode) throws IOException {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"), "POSIX permissions");
        Path file = dir.resolve("musigd-" + mode.replace('-', '_') + ".cookie");
        Files.writeString(file, VALID, StandardCharsets.US_ASCII);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode));
        return file;
    }
}
