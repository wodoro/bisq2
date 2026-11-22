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

package bisq.desktop.main.content.wallet.setup_wallet_wizard;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// VerticalCard puts the step image into an ImageView without a fit size, so JavaFX draws it at the natural size of
// the file inside a card of a fixed 200x270. An asset of another size breaks the card layout of the setup wizard.
class WalletWizardImageAssetsTest {
    private static final List<String> STEP_IMAGE_IDS = List.of("wallet-password", "wallet-seeds", "wallet-verify");
    private static final int SIZE = 140;
    private static final int HI_DPI_SIZE = 2 * SIZE;

    @Test
    void eachStepImageAndItsHiDpiFileHaveTheSizeOfTheCard() {
        Map<String, String> urlsById = imageUrlsById(readResource("/css/images.css"), STEP_IMAGE_IDS);

        assertThat(urlsById).containsOnlyKeys(STEP_IMAGE_IDS);
        urlsById.values().forEach(url -> {
            assertImageSize(url, SIZE);
            assertImageSize(url.replaceFirst("\\.png$", "@2x.png"), HI_DPI_SIZE);
        });
    }

    @Test
    void anIdMissingFromTheStylesheetIsNamed() {
        String renamed = readResource("/css/images.css").replace("#wallet-seeds", "#wallet-seed-words");

        assertThatThrownBy(() -> imageUrlsById(renamed, STEP_IMAGE_IDS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("wallet-seeds");
    }

    static Map<String, String> imageUrlsById(String css, List<String> ids) {
        Map<String, String> urlsById = new LinkedHashMap<>();
        for (String id : ids) {
            Matcher matcher = Pattern.compile("#" + Pattern.quote(id)
                            + "\\s*\\{[^}]*-fx-image:\\s*url\\(\"([^\"]+)\"\\)")
                    .matcher(css);
            if (!matcher.find()) {
                throw new IllegalStateException("No -fx-image url for #" + id + " in images.css");
            }
            urlsById.put(id, matcher.group(1));
        }
        return urlsById;
    }

    private static void assertImageSize(String path, int expectedSize) {
        BufferedImage image = readImage(path);
        assertThat(image.getWidth() + "x" + image.getHeight())
                .as("size of %s", path)
                .isEqualTo(expectedSize + "x" + expectedSize);
    }

    private static BufferedImage readImage(String path) {
        try (InputStream inputStream = WalletWizardImageAssetsTest.class.getResourceAsStream(path)) {
            assertThat(inputStream).as("resource %s", path).isNotNull();
            BufferedImage image = ImageIO.read(inputStream);
            assertThat(image).as("PNG %s", path).isNotNull();
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String readResource(String path) {
        try (InputStream inputStream = WalletWizardImageAssetsTest.class.getResourceAsStream(path)) {
            assertThat(inputStream).as("resource %s", path).isNotNull();
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
