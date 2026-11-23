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

package bisq.desktop.main.content.components;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import static bisq.desktop.main.content.components.MarketImageComposition.CRYPTO_MARKET_LOGO_CODES;
import static bisq.desktop.main.content.components.MarketImageComposition.CRYPTO_MENU_LOGO_CODES;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A crypto logo needs three things which agree: its code in the code list, a CSS rule for its id and the image files.
 * A code without a rule shows a blank image view, a rule without a file shows nothing and logs only. The static tests
 * resolve each file through the url of its rule, the scene tests check that the image is loaded in the app's styles.
 */
@ExtendWith(JavaFxToolkitExtension.class)
class MarketImageCompositionIconsTest {
    private static final List<String> STYLE_SHEETS = List.of("/css/markets.css", "/css/images.css");
    private static final String CRYPTO_LOGOS_DIR = "/images/markets/crypto-logos/";
    private static final String CRYPTO_MENUS_DIR = "/images/markets/crypto-menus/";
    private static final int MARKET_LOGO_SIZE = 32;
    private static final int MENU_LOGO_SIZE = 22;
    // market-bsq is older than the 32 px market size. It needs new artwork; a scaled copy would look blurred.
    private static final String BSQ = "bsq";
    private static final int BSQ_MARKET_LOGO_SIZE = 17;
    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^{}]*)}");
    private static final Pattern ID_SELECTOR = Pattern.compile("#([A-Za-z0-9_-]+)");
    private static final Pattern IMAGE_URL = Pattern.compile("-fx-image\\s*:\\s*url\\(\\s*\"?([^\")]+?)\"?\\s*\\)");
    private static final Pattern MARKET_LOGO_ID = Pattern.compile("market-(.+)");
    private static final Pattern MENU_LOGO_ID = Pattern.compile("(.+)-menu");
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    private static final int IHDR_LENGTH = 13;
    // Bit depth 8, color type 6 (RGBA), compression, filter and interlace method 0
    private static final byte[] PLAIN_RGBA_FORMAT = {8, 6, 0, 0, 0};
    private static final int RGBA_BYTES_PER_PIXEL = 4;
    private static final long MAX_IMAGE_DATA_SIZE = 1 << 24;
    private static final Set<String> PNG_CHUNK_TYPES = Set.of("IHDR", "gAMA", "pHYs", "sRGB", "IDAT", "IEND");
    // Data length of each allowed chunk type except IDAT, so that no such chunk can carry extra bytes
    private static final Map<String, Integer> PNG_CHUNK_LENGTHS = Map.of(
            "IHDR", IHDR_LENGTH, "gAMA", 4, "pHYs", 9, "sRGB", 1, "IEND", 0);
    // The older btc and xmr files carry text and XMP metadata of their image editor. The exemption holds for these
    // reviewed bytes only, so a changed file must drop its text chunks or be pinned here again.
    private static final Set<String> PNG_TEXT_CHUNK_TYPES = Set.of("tEXt", "iTXt");
    private static final Map<String, String> SHA256_OF_FILES_WITH_TEXT_CHUNKS = Map.of(
            CRYPTO_LOGOS_DIR + "market-btc.png", "0d0d1d19b53c2e3bcf4eb9bb1040ef545a46563696dba1c5953b2d23eb5b8b32",
            CRYPTO_LOGOS_DIR + "market-btc@2x.png", "047f20116ce430ce00fab75e030ca087b9a07b1e2cc73ff7e3395b8bca76504c",
            CRYPTO_MENUS_DIR + "btc-menu.png", "f0b87b2bd2fdcb2c30cad23fef47715356f9c5c229a4238f4a43d39f02460145",
            CRYPTO_MENUS_DIR + "btc-menu@2x.png", "9b638771dce9ee416cd324deb6b371c9ada34d0c7feddc7793866b44a1d2436c",
            CRYPTO_MENUS_DIR + "xmr-menu.png", "1dc039cf67c33fe0ec64234ea415b864ae48562c6a7e63b76c288350180de742",
            CRYPTO_MENUS_DIR + "xmr-menu@2x.png", "c8db526f2d8343204ce0649f167f6e3bb10f71285f1205820d6759f789420b11");

    @Test
    void everyCodeOfTheMarketListHasOneRuleWhoseImagesHaveTheMarketSize() {
        Map<String, List<String>> imageUrlsById = imageUrlsById();
        SoftAssertions softly = new SoftAssertions();
        for (String code : CRYPTO_MARKET_LOGO_CODES) {
            int size = code.equals(BSQ) ? BSQ_MARKET_LOGO_SIZE : MARKET_LOGO_SIZE;
            assertImages(softly, imageUrlsById, "market-" + code, size);
        }
        softly.assertAll();
    }

    @Test
    void everyCodeOfTheMenuListHasOneRuleWhoseImagesHaveTheMenuSize() {
        Map<String, List<String>> imageUrlsById = imageUrlsById();
        SoftAssertions softly = new SoftAssertions();
        for (String code : CRYPTO_MENU_LOGO_CODES) {
            assertImages(softly, imageUrlsById, code + "-menu", MENU_LOGO_SIZE);
        }
        softly.assertAll();
    }

    // The exemption is pinned, so a new market-bsq file must also update this test
    @Test
    void theBsqMarketLogoKeepsItsOlderSize() {
        List<String> urls = imageUrlsById().getOrDefault("market-" + BSQ, List.of());
        assertThat(urls).as("rules for #market-%s with -fx-image in %s", BSQ, STYLE_SHEETS).hasSize(1);
        String url = urls.get(0);
        assertThat(pngSize(url)).isEqualTo(new int[]{BSQ_MARKET_LOGO_SIZE, BSQ_MARKET_LOGO_SIZE});
        assertThat(pngSize(twoTimesUrl(url))).isEqualTo(new int[]{2 * BSQ_MARKET_LOGO_SIZE, 2 * BSQ_MARKET_LOGO_SIZE});
        assertThat(CRYPTO_MENU_LOGO_CODES).doesNotContain(BSQ);
    }

    // Other ids may reuse a file (for example the payment method id #XMR), so only the logo id forms are checked
    @Test
    void everyLogoRuleIntoTheCryptoFoldersHasItsCodeInTheMatchingList() {
        SoftAssertions softly = new SoftAssertions();
        imageUrlsById().forEach((id, urls) -> urls.forEach(url -> {
            Matcher market = MARKET_LOGO_ID.matcher(id);
            if (url.startsWith(CRYPTO_LOGOS_DIR) && market.matches()) {
                softly.assertThat(CRYPTO_MARKET_LOGO_CODES).as("code of #%s", id).contains(market.group(1));
            }
            Matcher menu = MENU_LOGO_ID.matcher(id);
            if (url.startsWith(CRYPTO_MENUS_DIR) && menu.matches()) {
                softly.assertThat(CRYPTO_MENU_LOGO_CODES).as("code of #%s", id).contains(menu.group(1));
            }
        }));
        softly.assertAll();
    }

    @Test
    void everyFileInTheCryptoFoldersIsUsedByARule() {
        List<String> referencedUrls = imageUrlsById().values().stream().flatMap(List::stream).toList();
        SoftAssertions softly = new SoftAssertions();
        for (String dir : List.of(CRYPTO_LOGOS_DIR, CRYPTO_MENUS_DIR)) {
            for (String fileName : fileNames(dir)) {
                softly.assertThat(fileName).as("file in %s", dir).endsWith(".png");
                // No rule names a @2x file; JavaFX loads it in place of its 1x sibling on a high density screen
                String url = dir + fileName.replace("@2x.png", ".png");
                softly.assertThat(referencedUrls.contains(url)).as("%s%s is used by a rule", dir, fileName).isTrue();
            }
        }
        softly.assertAll();
    }

    // Logo files come from outside contributors and a binary diff shows nothing of their content, so the bytes that
    // can carry hidden data are limited: known chunks of their fixed length, each once except IDAT, image data that
    // inflates to exactly the pixel rows, black under every fully transparent pixel, nothing after IEND.
    // Not checked: the visible pixel values and the deflate encoding (block layout and code tables are free). The
    // six files pinned by hash keep their older export, whose invisible pixels have colour; the pin fixes their bytes.
    // 8 bit RGBA without interlace is the format of every logo, not a decoder need: it fixes the row size the image
    // data is checked against, so a palette or RGB file written by an optimiser must be saved as RGBA again.
    @Test
    void everyFileInTheCryptoFoldersIsAPlainRgbaPng() {
        SoftAssertions softly = new SoftAssertions();
        for (String dir : List.of(CRYPTO_LOGOS_DIR, CRYPTO_MENUS_DIR)) {
            for (String fileName : fileNames(dir)) {
                String path = dir + fileName;
                byte[] bytes = readBytes(path);
                Set<String> allowedChunkTypes = new HashSet<>(PNG_CHUNK_TYPES);
                boolean pinned = sha256(bytes).equals(SHA256_OF_FILES_WITH_TEXT_CHUNKS.get(path));
                if (pinned) {
                    allowedChunkTypes.addAll(PNG_TEXT_CHUNK_TYPES);
                }
                assertPlainRgbaPng(softly, path, bytes, allowedChunkTypes, !pinned);
            }
        }
        softly.assertAll();
    }

    @Test
    void everyListedCodeShowsItsImageAtTheLogoSize() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            List<Node> marketLogos = CRYPTO_MARKET_LOGO_CODES.stream()
                    .map(code -> MarketImageComposition.createMarketLogo(code.toUpperCase(Locale.ROOT)))
                    .toList();
            List<Node> menuLogos = CRYPTO_MENU_LOGO_CODES.stream()
                    .map(code -> MarketImageComposition.createMarketMenuLogo(code.toUpperCase(Locale.ROOT)))
                    .toList();
            Stage stage = ViewSnapshots.show(new VBox(new HBox(marketLogos.toArray(Node[]::new)),
                    new HBox(menuLogos.toArray(Node[]::new))), "bisq-content-bg", 900, 200);
            try {
                SoftAssertions softly = new SoftAssertions();
                for (int i = 0; i < marketLogos.size(); i++) {
                    String code = CRYPTO_MARKET_LOGO_CODES.get(i);
                    int size = code.equals(BSQ) ? BSQ_MARKET_LOGO_SIZE : MARKET_LOGO_SIZE;
                    assertLoadedImage(softly, marketLogos.get(i), "market-" + code, size);
                }
                for (int i = 0; i < menuLogos.size(); i++) {
                    assertLoadedImage(softly, menuLogos.get(i), CRYPTO_MENU_LOGO_CODES.get(i) + "-menu", MENU_LOGO_SIZE);
                }
                softly.assertAll();
            } finally {
                stage.hide();
            }
        });
    }

    // A code without a logo gets the placeholder with its code, never a blank image view
    @Test
    void aCodeWithoutALogoShowsThePlaceholderWithItsCode() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(MarketImageComposition.createMarketMenuLogo(BSQ)).isInstanceOfSatisfying(Label.class,
                    label -> assertThat(label.getText()).isEqualTo("BSQ"));
            assertThat(MarketImageComposition.createMarketLogo("ZEN")).isInstanceOfSatisfying(Label.class,
                    label -> assertThat(label.getText()).isEqualTo("ZEN"));
            assertThat(MarketImageComposition.createMarketMenuLogo("ZEN")).isInstanceOfSatisfying(Label.class,
                    label -> assertThat(label.getText()).isEqualTo("ZEN"));
            assertThat(MarketImageComposition.createMarketLogo("FOO")).isInstanceOfSatisfying(Label.class,
                    label -> assertThat(label.getText()).isEqualTo("FOO"));
        });
    }

    @Test
    void fiatCodesKeepTheirImageViews() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(MarketImageComposition.createMarketLogo("usd")).isInstanceOfSatisfying(ImageView.class,
                    view -> assertThat(view.getId()).isEqualTo("market-usd"));
            assertThat(MarketImageComposition.createMarketMenuLogo("usd")).isInstanceOfSatisfying(ImageView.class,
                    view -> assertThat(view.getId()).isEqualTo("usd-menu"));
        });
    }

    // Crypto markets are coin/BTC: the coin is on the left and BTC in the quote circle. The sheet also shows every
    // logo next to its code, as the market lists do; with BISQ_VIEW_SNAPSHOT_DIR set it is written as a PNG.
    @Test
    void theCoinBtcPairsShowBothLogos() {
        List<String> coins = List.of("xmr", "eth", "etc", "ltc", "doge", "zec");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            GridPane sheet = new GridPane();
            sheet.setHgap(16);
            sheet.setVgap(8);
            sheet.setPadding(new Insets(16));
            List<String> sheetCodes = new ArrayList<>(CRYPTO_MARKET_LOGO_CODES);
            sheetCodes.addAll(List.of("zen", "foo"));
            for (int i = 0; i < sheetCodes.size(); i++) {
                String code = sheetCodes.get(i);
                Label codeLabel = new Label(code.toUpperCase(Locale.ROOT));
                codeLabel.getStyleClass().add("bisq-text-1");
                sheet.addRow(i, codeLabel, MarketImageComposition.createMarketLogo(code),
                        MarketImageComposition.createMarketMenuLogo(code));
            }
            List<Parent> pairs = new ArrayList<>();
            List<Parent> menuPairs = new ArrayList<>();
            for (int i = 0; i < coins.size(); i++) {
                String coin = coins.get(i);
                Parent pair = MarketImageComposition.getMarketPairIcons(coin, "btc");
                Parent menuPair = MarketImageComposition.getMarketMenuPairIcons(coin, "btc");
                pairs.add(pair);
                menuPairs.add(menuPair);
                Label pairLabel = new Label(coin.toUpperCase(Locale.ROOT) + "/BTC");
                pairLabel.getStyleClass().add("bisq-text-1");
                sheet.add(pairLabel, 4, i);
                sheet.add(pair, 5, i);
                sheet.add(menuPair, 6, i);
            }
            // Not markets of the app (the registry has no BTC/coin market and no stable coin market), shown for review
            int row = coins.size();
            for (String coin : List.of("eth", "usdt")) {
                Label syntheticLabel = new Label("BTC/" + coin.toUpperCase(Locale.ROOT) + " (synthetic)");
                syntheticLabel.getStyleClass().add("bisq-text-1");
                sheet.add(syntheticLabel, 4, row);
                sheet.add(MarketImageComposition.getMarketPairIcons("btc", coin), 5, row);
                sheet.add(MarketImageComposition.getMarketMenuPairIcons("btc", coin), 6, row);
                row++;
            }
            Stage stage = ViewSnapshots.show(sheet, "bisq-content-bg", 640, 760);
            try {
                ViewSnapshots.writeIfRequested(stage.getScene(), "crypto-logos-dark");
                SoftAssertions softly = new SoftAssertions();
                for (int i = 0; i < coins.size(); i++) {
                    String coin = coins.get(i);
                    softly.assertThat(loadedImageIds(pairs.get(i))).as("%s/BTC", coin)
                            .containsExactly("market-" + coin, "market-btc");
                    softly.assertThat(loadedImageIds(menuPairs.get(i))).as("%s/BTC menu", coin)
                            .containsExactly(coin + "-menu", "btc-menu");
                }
                softly.assertAll();
            } finally {
                stage.hide();
            }
        });
    }

    // A high density screen shows the @2x file in place of its 1x file, so each one must load at twice the logo size.
    // With BISQ_VIEW_SNAPSHOT_DIR set, the sheet shows them at their natural size beside the 1x logos for review.
    @Test
    void everyTwoTimesFileLoadsAtTwiceTheLogoSize() {
        Map<String, List<String>> imageUrlsById = imageUrlsById();
        // Codes of both lists, so a code with a menu logo only also gets its row and its @2x decode
        List<String> codes = Stream.concat(CRYPTO_MARKET_LOGO_CODES.stream(), CRYPTO_MENU_LOGO_CODES.stream())
                .distinct()
                .toList();
        List<String> headings = List.of("market 1x", "market @2x", "menu 1x", "menu @2x");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            GridPane sheet = new GridPane();
            sheet.setHgap(16);
            sheet.setVgap(8);
            sheet.setPadding(new Insets(16));
            SoftAssertions softly = new SoftAssertions();
            int blocks = 2;
            int columnsPerBlock = 1 + headings.size();
            int rowsPerBlock = (codes.size() + blocks - 1) / blocks;
            List<Label> headingLabels = new ArrayList<>();
            for (int block = 0; block < blocks; block++) {
                for (int i = 0; i < headings.size(); i++) {
                    Label heading = new Label(headings.get(i));
                    heading.getStyleClass().add("bisq-text-3");
                    headingLabels.add(heading);
                    sheet.add(heading, block * columnsPerBlock + 1 + i, 0);
                }
            }
            for (int i = 0; i < codes.size(); i++) {
                String code = codes.get(i);
                int column = (i / rowsPerBlock) * columnsPerBlock;
                int row = 1 + i % rowsPerBlock;
                Label codeLabel = new Label(code.toUpperCase(Locale.ROOT));
                codeLabel.getStyleClass().add("bisq-text-1");
                sheet.add(codeLabel, column, row);
                if (CRYPTO_MARKET_LOGO_CODES.contains(code)) {
                    int marketSize = code.equals(BSQ) ? BSQ_MARKET_LOGO_SIZE : MARKET_LOGO_SIZE;
                    sheet.add(MarketImageComposition.createMarketLogo(code), column + 1, row);
                    ImageView twoTimes = twoTimesImageView(softly, imageUrlsById, "market-" + code, marketSize);
                    sheet.add(twoTimes, column + 2, row);
                }
                if (CRYPTO_MENU_LOGO_CODES.contains(code)) {
                    sheet.add(MarketImageComposition.createMarketMenuLogo(code), column + 3, row);
                    ImageView twoTimes = twoTimesImageView(softly, imageUrlsById, code + "-menu", MENU_LOGO_SIZE);
                    sheet.add(twoTimes, column + 4, row);
                }
            }
            Stage stage = ViewSnapshots.show(sheet, "bisq-content-bg", 900, 720);
            try {
                ViewSnapshots.writeIfRequested(stage.getScene(), "crypto-logos-2x-dark");
                softly.assertThat(ViewSnapshots.isInside(sheet, stage.getScene())).as("sheet inside the window")
                        .isTrue();
                headingLabels.forEach(heading -> softly.assertThat(ViewSnapshots.isShownInFull(heading))
                        .as("heading %s shown in full", heading.getText()).isTrue());
                softly.assertAll();
            } finally {
                stage.hide();
            }
        });
    }

    private static ImageView twoTimesImageView(SoftAssertions softly, Map<String, List<String>> imageUrlsById,
                                               String id, int size) {
        ImageView imageView = new ImageView();
        List<String> urls = imageUrlsById.getOrDefault(id, List.of());
        if (urls.size() != 1) {
            softly.fail("#%s has %d rules with -fx-image, expected 1", id, urls.size());
            return imageView;
        }
        String url = twoTimesUrl(urls.get(0));
        URL resource = resource(url);
        if (resource == null) {
            softly.fail("Resource %s of #%s is missing", url, id);
            return imageView;
        }
        Image image = new Image(resource.toExternalForm());
        softly.assertThat(image.isError()).as("%s fails to load", url).isFalse();
        softly.assertThat(image.getWidth()).as("width of %s", url).isEqualTo(2 * size);
        softly.assertThat(image.getHeight()).as("height of %s", url).isEqualTo(2 * size);
        imageView.setImage(image);
        return imageView;
    }

    private static void assertImages(SoftAssertions softly, Map<String, List<String>> imageUrlsById, String id, int size) {
        List<String> urls = imageUrlsById.getOrDefault(id, List.of());
        softly.assertThat(urls).as("rules for #%s with -fx-image in %s", id, STYLE_SHEETS).hasSize(1);
        if (urls.size() != 1) {
            return;
        }
        String url = urls.get(0);
        // Two logos of the same size could swap their files unnoticed, so each rule must name the file of its id
        softly.assertThat(url).as("url of #%s", id).endsWith("/" + id + ".png");
        for (String fileUrl : List.of(url, twoTimesUrl(url))) {
            int expected = fileUrl.equals(url) ? size : 2 * size;
            if (resource(fileUrl) == null) {
                softly.fail("Resource %s of #%s is missing", fileUrl, id);
            } else {
                softly.assertThat(pngSize(fileUrl)).as("pixel size of %s", fileUrl).isEqualTo(new int[]{expected, expected});
            }
        }
    }

    private static void assertLoadedImage(SoftAssertions softly, Node node, String id, int size) {
        if (!(node instanceof ImageView imageView)) {
            softly.fail("#%s is a %s, not an image view", id, node.getClass().getSimpleName());
            return;
        }
        softly.assertThat(imageView.getId()).isEqualTo(id);
        Image image = imageView.getImage();
        if (image == null || image.isError()) {
            softly.fail("#%s has no loaded image", id);
            return;
        }
        // The file the cascade of all app style sheets picked, also through a rule the static index does not parse
        softly.assertThat(image.getUrl()).as("image url of #%s", id).endsWith("/" + id + ".png");
        softly.assertThat(image.getWidth()).as("width of #%s", id).isEqualTo(size);
        softly.assertThat(image.getHeight()).as("height of #%s", id).isEqualTo(size);
    }

    private static List<String> loadedImageIds(Node node) {
        List<String> ids = new ArrayList<>();
        if (node instanceof ImageView imageView && imageView.getImage() != null && !imageView.getImage().isError()) {
            ids.add(imageView.getId());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> ids.addAll(loadedImageIds(child)));
        }
        return ids;
    }

    private static Map<String, List<String>> imageUrlsById() {
        Map<String, List<String>> imageUrlsById = new HashMap<>();
        for (String styleSheet : STYLE_SHEETS) {
            String css = COMMENT.matcher(read(styleSheet)).replaceAll("");
            Matcher rule = RULE.matcher(css);
            while (rule.find()) {
                Matcher url = IMAGE_URL.matcher(rule.group(2));
                if (!url.find()) {
                    continue;
                }
                for (String selector : rule.group(1).split(",")) {
                    Matcher id = ID_SELECTOR.matcher(selector.trim());
                    if (id.matches()) {
                        imageUrlsById.computeIfAbsent(id.group(1), k -> new ArrayList<>()).add(url.group(1));
                    }
                }
            }
        }
        return imageUrlsById;
    }

    private static String twoTimesUrl(String url) {
        return url.replaceFirst("\\.png$", "@2x.png");
    }

    private static URL resource(String path) {
        return MarketImageCompositionIconsTest.class.getResource(path);
    }

    private static String read(String path) {
        return new String(readBytes(path), StandardCharsets.UTF_8);
    }

    private static void assertPlainRgbaPng(SoftAssertions softly, String path, byte[] bytes,
                                           Set<String> allowedChunkTypes, boolean checkTransparentPixels) {
        int signatureLength = PNG_SIGNATURE.length;
        if (bytes.length < signatureLength
                || !Arrays.equals(bytes, 0, signatureLength, PNG_SIGNATURE, 0, signatureLength)) {
            softly.fail("%s does not start with the PNG signature", path);
            return;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        buffer.position(signatureLength);
        List<String> chunkTypes = new ArrayList<>();
        ByteArrayOutputStream imageData = new ByteArrayOutputStream();
        long imageDataSize = -1;
        long width = 0;
        long height = 0;
        while (buffer.remaining() >= 12 && !chunkTypes.contains("IEND")) {
            int length = buffer.getInt();
            if (length < 0 || length > buffer.remaining() - 8) {
                softly.fail("Chunk length %d in %s exceeds the file", length, path);
                return;
            }
            int typeStart = buffer.position();
            int dataStart = typeStart + 4;
            String chunkType = new String(bytes, typeStart, 4, StandardCharsets.US_ASCII);
            if (chunkTypes.isEmpty()) {
                if (!chunkType.equals("IHDR") || length != IHDR_LENGTH) {
                    softly.fail("%s starts with chunk %s of %d bytes, expected IHDR of %d", path, chunkType, length,
                            IHDR_LENGTH);
                    return;
                }
                ByteBuffer header = ByteBuffer.wrap(bytes, dataStart, IHDR_LENGTH);
                width = Integer.toUnsignedLong(header.getInt());
                height = Integer.toUnsignedLong(header.getInt());
                byte[] format = new byte[PLAIN_RGBA_FORMAT.length];
                header.get(format);
                softly.assertThat(format).as("bit depth, color type, compression, filter and interlace of %s", path)
                        .containsExactly(PLAIN_RGBA_FORMAT);
                // Each row is one filter type byte followed by the pixels
                imageDataSize = height * (width * RGBA_BYTES_PER_PIXEL + 1);
            }
            Integer fixedLength = PNG_CHUNK_LENGTHS.get(chunkType);
            if (fixedLength != null) {
                softly.assertThat(length).as("length of chunk %s in %s", chunkType, path).isEqualTo(fixedLength);
            }
            if (chunkType.equals("IDAT")) {
                imageData.write(bytes, dataStart, length);
            }
            chunkTypes.add(chunkType);
            CRC32 crc = new CRC32();
            crc.update(bytes, typeStart, 4 + length);
            buffer.position(dataStart + length);
            softly.assertThat(buffer.getInt()).as("CRC of chunk %s in %s", chunkType, path).isEqualTo((int) crc.getValue());
        }
        softly.assertThat(chunkTypes).as("chunk types of %s (text chunks only in the pinned btc and xmr files)", path)
                .isSubsetOf(allowedChunkTypes).contains("IDAT").endsWith("IEND");
        softly.assertThat(chunkTypes.stream().filter(PNG_CHUNK_LENGTHS::containsKey).toList())
                .as("chunks of %s with a fixed length", path).doesNotHaveDuplicates();
        softly.assertThat(buffer.remaining()).as("bytes after IEND in %s", path).isZero();
        if (imageDataSize >= 0) {
            assertImageData(softly, path, imageData.toByteArray(), (int) width, (int) height, imageDataSize,
                    checkTransparentPixels);
        }
    }

    // Stops one buffer after the expected size, so a crafted stream cannot make the test inflate without end
    private static void assertImageData(SoftAssertions softly, String path, byte[] imageData, int width, int height,
                                        long expectedSize, boolean checkTransparentPixels) {
        if (expectedSize > MAX_IMAGE_DATA_SIZE) {
            softly.fail("Image data of %s would be %d bytes, more than the %d the test inflates", path,
                    expectedSize, MAX_IMAGE_DATA_SIZE);
            return;
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(imageData);
            ByteArrayOutputStream inflatedData = new ByteArrayOutputStream();
            byte[] out = new byte[8192];
            long size = 0;
            int inflated;
            while (size <= expectedSize && (inflated = inflater.inflate(out)) > 0) {
                size += inflated;
                inflatedData.write(out, 0, inflated);
            }
            softly.assertThat(size).as("inflated image data of %s", path).isEqualTo(expectedSize);
            softly.assertThat(inflater.finished()).as("end of the zlib stream in %s", path).isTrue();
            softly.assertThat(inflater.getRemaining()).as("bytes after the zlib stream in %s", path).isZero();
            if (checkTransparentPixels && size == expectedSize) {
                assertBlackUnderTransparentPixels(softly, path, inflatedData.toByteArray(), width, height);
            }
        } catch (DataFormatException e) {
            softly.fail("Image data of %s is not a zlib stream: %s", path, e.getMessage());
        } finally {
            inflater.end();
        }
    }

    // Colour values under alpha 0 are invisible, so they could carry data; the logos keep them at 0
    private static void assertBlackUnderTransparentPixels(SoftAssertions softly, String path, byte[] rows,
                                                          int width, int height) {
        int stride = width * RGBA_BYTES_PER_PIXEL;
        byte[] previous = new byte[stride];
        byte[] current = new byte[stride];
        int hidden = 0;
        for (int y = 0; y < height; y++) {
            int rowStart = y * (stride + 1);
            int filter = rows[rowStart];
            for (int i = 0; i < stride; i++) {
                int raw = rows[rowStart + 1 + i] & 0xFF;
                int left = i >= RGBA_BYTES_PER_PIXEL ? current[i - RGBA_BYTES_PER_PIXEL] & 0xFF : 0;
                int up = previous[i] & 0xFF;
                int upLeft = i >= RGBA_BYTES_PER_PIXEL ? previous[i - RGBA_BYTES_PER_PIXEL] & 0xFF : 0;
                int predictor;
                switch (filter) {
                    case 0 -> predictor = 0;
                    case 1 -> predictor = left;
                    case 2 -> predictor = up;
                    case 3 -> predictor = (left + up) / 2;
                    case 4 -> predictor = paeth(left, up, upLeft);
                    default -> {
                        softly.fail("Row %d of %s has the unknown filter type %d", y, path, filter);
                        return;
                    }
                }
                current[i] = (byte) (raw + predictor);
            }
            for (int x = 0; x < width; x++) {
                int p = x * RGBA_BYTES_PER_PIXEL;
                if (current[p + 3] == 0 && (current[p] != 0 || current[p + 1] != 0 || current[p + 2] != 0)) {
                    hidden++;
                }
            }
            byte[] swap = previous;
            previous = current;
            current = swap;
        }
        softly.assertThat(hidden).as("fully transparent pixels of %s with a colour other than black", path).isZero();
    }

    private static int paeth(int left, int up, int upLeft) {
        int estimate = left + up - upLeft;
        int distanceLeft = Math.abs(estimate - left);
        int distanceUp = Math.abs(estimate - up);
        int distanceUpLeft = Math.abs(estimate - upLeft);
        if (distanceLeft <= distanceUp && distanceLeft <= distanceUpLeft) {
            return left;
        }
        return distanceUp <= distanceUpLeft ? up : upLeft;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] readBytes(String path) {
        try (InputStream in = Objects.requireNonNull(MarketImageCompositionIconsTest.class.getResourceAsStream(path), path)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Width and height from the IHDR chunk, which follows the 8 byte signature and the chunk's length and type.
    // A short or foreign file gives {-1, -1}, so the size assertion fails for it and the other codes are still reported
    private static int[] pngSize(String path) {
        byte[] bytes = readBytes(path);
        if (bytes.length < 24 || !"IHDR".equals(new String(bytes, 12, 4, StandardCharsets.US_ASCII))) {
            return new int[]{-1, -1};
        }
        ByteBuffer size = ByteBuffer.wrap(bytes, 16, 8);
        return new int[]{size.getInt(), size.getInt()};
    }

    // Lists the built main resources, so after a local edit they reflect src only once processResources ran again
    private static List<String> fileNames(String dir) {
        URL url = Objects.requireNonNull(resource(dir), dir);
        assertThat(url.getProtocol()).as("%s must be a directory on the class path, not in a jar: %s", dir, url)
                .isEqualTo("file");
        try (Stream<Path> files = Files.list(Path.of(url.toURI()))) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
