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

import com.google.common.annotations.VisibleForTesting;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The cookie musigd writes into its data directory after it bound its port (ADR-0009 D2, bisq-musig rpc/src/auth.rs):
 * one {@code key=value} line each for version, pid, port, instance-id and token. The token authenticates every call
 * and is new on every start, so a client reads the cookie again when a call is refused or finds no daemon.
 */
@Getter
@EqualsAndHashCode
public final class MusigdCookie {
    public static final String FILE_NAME = "musigd.cookie";
    static final int MAX_SIZE = 512;
    private static final Set<String> KEYS = Set.of("version", "pid", "port", "instance-id", "token");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]{1,10}");
    private static final Pattern HEX_16_BYTES = Pattern.compile("[0-9a-fA-F]{32}");
    private static final Pattern HEX_32_BYTES = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Set<PosixFilePermission> OWNER_ONLY = EnumSet.of(PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);

    private final long pid;
    private final int port;
    private final String instanceIdHex;
    // A Java String cannot be cleared; the token is valid only for one run of the daemon, which removes the cookie.
    // The instance id identifies the run, so equality never needs the secret.
    @Getter(lombok.AccessLevel.NONE)
    @EqualsAndHashCode.Exclude
    private final String tokenHex;

    private MusigdCookie(long pid, int port, String instanceIdHex, String tokenHex) {
        this.pid = pid;
        this.port = port;
        this.instanceIdHex = instanceIdHex;
        this.tokenHex = tokenHex;
    }

    /**
     * The cookie of the musigd that bisq2 runs for this app: musigd's data directory is {@code musigd/data} in the
     * app data directory. A developer who starts musigd by hand passes that directory as {@code --data-dir}.
     */
    public static Path defaultFile(Path appDataDir) {
        return defaultDataDir(appDataDir).resolve(FILE_NAME);
    }

    // The musigd data directory of this app, which MusigdLauncher passes as --data-dir
    public static Path defaultDataDir(Path appDataDir) {
        return appDataDir.resolve("musigd").resolve("data");
    }

    public byte[] getInstanceId() {
        return HexFormat.of().parseHex(instanceIdHex);
    }

    public String bearerHeaderValue() {
        return "Bearer " + tokenHex;
    }

    @FunctionalInterface
    interface OwnerSource {
        UserPrincipal get() throws IOException;
    }

    /**
     * Reads the cookie without following a link. Where the file system has POSIX permissions, the file must belong to
     * the user of this process and must not be readable or writable by others, as musigd creates it (0600). On other
     * file systems (Windows) musigd applies no owner-only mode either, so only the link and file type checks apply.
     */
    public static MusigdCookie read(Path file) throws MusigdCookieException {
        return read(file, ProcessOwner::get);
    }

    @VisibleForTesting
    static MusigdCookie read(Path file, OwnerSource processOwner) throws MusigdCookieException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.MISSING, "No musigd cookie at " + file);
        } catch (IOException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.UNREADABLE, "Cannot read " + file, e);
        }
        if (!attributes.isRegularFile()) {
            throw new MusigdCookieException(MusigdCookieException.Reason.NOT_A_REGULAR_FILE,
                    file + " is a link or not a regular file");
        }
        if (attributes.size() > MAX_SIZE) {
            throw new MusigdCookieException(MusigdCookieException.Reason.MALFORMED, file + " is too large for a cookie");
        }
        checkOwnerOnly(file, processOwner);
        byte[] content;
        // NOFOLLOW_LINKS also refuses a link which replaced the file after the check above
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(file, options)) {
            ByteBuffer buffer = ByteBuffer.allocate(MAX_SIZE + 1);
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                // read until the end of the file or one byte past the limit
            }
            if (buffer.position() > MAX_SIZE) {
                throw new MusigdCookieException(MusigdCookieException.Reason.MALFORMED, file + " is too large for a cookie");
            }
            content = new byte[buffer.position()];
            buffer.flip().get(content);
        } catch (NoSuchFileException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.MISSING, "No musigd cookie at " + file);
        } catch (IOException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.UNREADABLE, "Cannot read " + file, e);
        }
        return parse(new String(content, StandardCharsets.US_ASCII));
    }

    private static void checkOwnerOnly(Path file, OwnerSource processOwner) throws MusigdCookieException {
        if (!file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        try {
            PosixFileAttributes posix = Files.readAttributes(file, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!OWNER_ONLY.containsAll(posix.permissions())) {
                throw new MusigdCookieException(MusigdCookieException.Reason.INSECURE_PERMISSIONS,
                        file + " can be read or written by other users");
            }
            if (!posix.owner().equals(processOwner.get())) {
                throw new MusigdCookieException(MusigdCookieException.Reason.WRONG_OWNER,
                        file + " belongs to another user");
            }
        } catch (IOException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.UNREADABLE,
                    "Cannot check the owner and the permissions of " + file, e);
        }
    }

    // The user this process runs as: the owner of a file it has just created. A lookup by the user.name property would
    // fail or name another user where a wrapper, sudo or a container sets that property differently.
    private static final class ProcessOwner {
        @Nullable
        private static volatile UserPrincipal owner;

        private static UserPrincipal get() throws IOException {
            UserPrincipal result = owner;
            if (result == null) {
                Path probe = Files.createTempFile("musigd-owner", ".probe");
                try {
                    result = Files.getOwner(probe, LinkOption.NOFOLLOW_LINKS);
                } finally {
                    Files.deleteIfExists(probe);
                }
                owner = result;
            }
            return result;
        }
    }

    public static MusigdCookie parse(String text) throws MusigdCookieException {
        String body = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        Map<String, String> values = new HashMap<>();
        for (String line : body.split("\n", -1)) {
            int separator = line.indexOf('=');
            if (separator < 0) {
                throw malformed("a line without '='");
            }
            String key = line.substring(0, separator);
            if (!KEYS.contains(key)) {
                throw malformed("an unknown key");
            }
            if (values.put(key, line.substring(separator + 1)) != null) {
                throw malformed("the key " + key + " twice");
            }
        }
        for (String key : KEYS) {
            if (!values.containsKey(key)) {
                throw malformed("no " + key);
            }
        }
        if (!values.get("version").equals("1")) {
            throw malformed("an unsupported version");
        }
        long pid = decimal(values.get("pid"), "pid");
        long port = decimal(values.get("port"), "port");
        if (pid < 1 || port < 1 || port > 65535) {
            throw malformed("a pid or a port out of range");
        }
        String instanceId = values.get("instance-id");
        if (!HEX_16_BYTES.matcher(instanceId).matches()) {
            throw malformed("an instance-id which is not 16 bytes of hex");
        }
        String token = values.get("token");
        if (!HEX_32_BYTES.matcher(token).matches()) {
            throw malformed("a token which is not 32 bytes of hex");
        }
        // musigd compares the header with its lower case hex encoding
        return new MusigdCookie(pid, (int) port, instanceId.toLowerCase(Locale.ROOT), token.toLowerCase(Locale.ROOT));
    }

    private static long decimal(String value, String key) throws MusigdCookieException {
        if (!DECIMAL.matcher(value).matches()) {
            throw malformed("a " + key + " which is not a decimal number");
        }
        return Long.parseLong(value);
    }

    private static MusigdCookieException malformed(String what) {
        return new MusigdCookieException(MusigdCookieException.Reason.MALFORMED, "The musigd cookie has " + what);
    }

    @Override
    public String toString() {
        return "MusigdCookie{pid=" + pid + ", port=" + port + ", instanceId=" + instanceIdHex + ", token=<redacted>}";
    }
}
