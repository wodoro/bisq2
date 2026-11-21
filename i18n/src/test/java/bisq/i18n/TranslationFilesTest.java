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

package bisq.i18n;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

import static bisq.i18n.TranslationFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class TranslationFilesTest {
    @Test
    public void mutationSkipsCommentsAndContinuedValues(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "# c=Comment {0} \\", "a=First {0} \\", "b=continued {0}", "c=Send {0}");

        Optional<String> key = TranslationFiles.mutateFirstValue(dir.resolve("a.properties"),
                (candidate, value) -> value.contains("{0}") ? Optional.of(value.replace("{0}", "")) : Optional.empty());

        assertEquals(Optional.of("c"), key);
        TranslationFiles.Bundle bundle = TranslationFiles.scan(dir).bundles().get(0);
        assertEquals("First {0} b=continued {0}", bundle.values().getProperty("a"));
        assertEquals("Send ", bundle.values().getProperty("c"));
    }

    @Test
    public void mutationWhichChangesAnotherKeyFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "a=Send {0}");

        assertThrows(IllegalStateException.class, () -> TranslationFiles.mutateFirstValue(dir.resolve("a.properties"),
                (candidate, value) -> Optional.of(value + "\nb=added")));
    }
}
