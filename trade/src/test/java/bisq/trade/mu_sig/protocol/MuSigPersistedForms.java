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

package bisq.trade.mu_sig.protocol;

import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.account.payment_method.cbdc.CbdcPaymentRail;
import bisq.account.payment_method.crypto.CryptoPaymentRail;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.account.payment_method.stable_coin.StableCoinPaymentRail;
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.network.TransportType;
import bisq.offer.Direction;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.OneofDescriptor;
import com.google.protobuf.Message;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

/**
 * The pinned persisted forms of the MuSig trade: the order of the state names, the transition table of each role and
 * golden stored trades. The pinned files are test resources under {@value #RESOURCES}; the tests compare the current
 * code with them and never derive them from the current code. {@link #writeCurrentForms} writes the forms of the
 * current code to the directory {@value #CURRENT_FORMS_DIR} in the build directory of the module for a regeneration.
 */
public final class MuSigPersistedForms {
    public static final String RESOURCES = "mu_sig/compatibility/";
    public static final String CURRENT_FORMS_DIR = "golden-trades/";
    public static final String ANY = "ANY";
    public static final String NO_TARGET = "-";
    public static final String NO_ONEOF = "-";
    private static final String RESERVED = "reserved";
    // MuSigDaemonProblem; the state names are pinned with their order in trade-states.txt
    private static final List<Class<? extends Enum<?>>> OWN_ENUMS_STORED_BY_NAME = List.of(
            MusigdReason.class, MusigdOutcome.class, MuSigStepDecision.class);
    // The key of an address in AddressByTransportTypeMap and the rail name of a PaymentMethod. An unknown transport type
    // fails the read of the trade. An unknown rail of a fiat method is read as a custom one and written unchanged
    private static final List<Class<? extends Enum<?>>> ENUMS_OF_OTHER_MODULES_STORED_BY_NAME = List.of(
            TransportType.class, FiatPaymentRail.class, BitcoinPaymentRail.class, CryptoPaymentRail.class,
            StableCoinPaymentRail.class, CbdcPaymentRail.class);
    public static final String REGENERATION = "If the change is intended, copy the files from trade/build/"
            + CURRENT_FORMS_DIR + " (written by MuSigPersistedCompatibilityTest) to trade/src/test/resources/"
            + RESOURCES + " and state the reason in the commit message. Once a release contains MuSig trades, a "
            + "stored trade of that release must still load: renaming, removing or reordering a state, renumbering, "
            + "retyping or removing a field of a message which the stored trade holds (trade.proto, the copy of the "
            + "musigd rpc.proto and the protos they import), taking a reserved number, renaming or removing a "
            + "constant of an enum stored by name or of a Java enum which is mapped to a protobuf enum, or renaming or "
            + "moving an event class then needs a migration, not a regeneration";

    // The state of each role whose golden trade also holds a queued trade message and the processed event types
    public static final MuSigTradeState STATE_WITH_QUEUE = MuSigTradeState.DEPOSIT_TX_CONFIRMED;
    private static final long OFFER_DATE = 1_699_999_000_000L;
    private static final String OFFER_APP_VERSION = "2.1.15";

    // Fields which no MuSig trade sets, with the reason
    public static final Map<String, String> NOT_COVERED = Map.of(
            "trade.Trade.bisqEasyTrade", "the case of a Bisq Easy trade of the oneof of a stored trade",
            "trade.TradeParty.bisqEasyTradeParty", "the case of a Bisq Easy trade of the oneof of a trade party");
    // Messages whose fields need no golden record, with the reason; the field which holds them still does
    public static final Map<String, String> NOT_DESCENDED = Map.of(
            "trade.TradeMessage", "a queued message is stored in the network form of the message, which the "
                    + "schema pin and the tests of the message cover");

    private MuSigPersistedForms() {
    }

    public enum Role {
        MuSigBuyerAsMakerProtocol(Direction.BUY, true, MuSigBuyerAsMakerProtocol::new),
        MuSigBuyerAsTakerProtocol(Direction.SELL, false, MuSigBuyerAsTakerProtocol::new),
        MuSigSellerAsMakerProtocol(Direction.SELL, true, MuSigSellerAsMakerProtocol::new),
        MuSigSellerAsTakerProtocol(Direction.BUY, false, MuSigSellerAsTakerProtocol::new);

        private final Direction makersDirection;
        private final boolean isMaker;
        private final BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> factory;

        Role(Direction makersDirection,
             boolean isMaker,
             BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> factory) {
            this.makersDirection = makersDirection;
            this.isMaker = isMaker;
            this.factory = factory;
        }

        public MuSigProtocol protocol(MuSigTrade trade) {
            return factory.apply(mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade);
        }

        public MuSigTrade newTrade() {
            return MuSigTestTrades.createTradeWithFixedKeys(makersDirection, isMaker);
        }

        public MuSigProtocol currentProtocol() {
            return protocol(newTrade());
        }
    }

    /**
     * One flattened transition: one source, the event class by its full name, the target or {@value #NO_TARGET}, and
     * whether it keeps the state. A source of any state is written {@value #ANY}.
     */
    public record Row(String source, String eventClassName, String target, boolean internal) {
        public static Row parse(String line) {
            String[] parts = line.split("\\|", -1);
            if (parts.length != 4) {
                throw new IllegalArgumentException("A row has four parts: " + line);
            }
            return new Row(parts[0], parts[1], parts[2], Boolean.parseBoolean(parts[3]));
        }

        public String line() {
            return source + "|" + eventClassName + "|" + target + "|" + internal;
        }
    }

    public static List<String> currentStateNames() {
        return Arrays.stream(MuSigTradeState.values()).map(Enum::name).toList();
    }

    public static List<String> currentTable(Role role) {
        TreeSet<String> lines = new TreeSet<>();
        for (Transition transition : role.currentProtocol().getTransitions()) {
            String target = transition.getTargetState().map(State::name).orElse(NO_TARGET);
            for (State source : transition.getSourceStates()) {
                String sourceName = source == State.FsmState.ANY ? ANY : source.name();
                lines.add(new Row(sourceName, transition.getEventClass().getName(), target, transition.isInternal())
                        .line());
            }
        }
        return List.copyOf(lines);
    }

    public static List<String> pinnedStateNames() {
        return readLines(RESOURCES + "trade-states.txt");
    }

    public static List<Row> pinnedTable(Role role) {
        return readLines(tablePath(role)).stream().map(Row::parse).toList();
    }

    public static List<String> pinnedTableLines(Role role) {
        return readLines(tablePath(role));
    }

    /**
     * The stored form of every protobuf message and enum which the trade store reaches: the messages of trade.proto,
     * of the copy of the musigd rpc.proto and of the protos they import. One line per field,
     * {@code message|number|name|label|type|oneof}, and one per enum value, {@code enum|number|name}, sorted. The type
     * is the wire type of a scalar (SINT64 and INT64 differ) or the full name of a message or an enum. A reserved number
     * or range of a message is a line {@code message|reserved|first-last}, a reserved name {@code message|reserved|name}:
     * a field which takes the number of a removed one would read its stored bytes. A Java enum which the store holds by
     * the names of its constants, in a string field, has a line {@code class|name} per constant.
     */
    public static List<String> currentSchema() {
        TreeSet<String> lines = new TreeSet<>();
        for (Descriptor message : storedMessages()) {
            message.toProto().getReservedRangeList().forEach(range -> lines.add(String.join("|", message.getFullName(),
                    RESERVED, range.getStart() + "-" + (range.getEnd() - 1))));
            message.toProto().getReservedNameList().forEach(name -> lines.add(String.join("|", message.getFullName(),
                    RESERVED, name)));
            for (FieldDescriptor field : message.getFields()) {
                OneofDescriptor oneof = field.getRealContainingOneof();
                lines.add(String.join("|", message.getFullName(), String.valueOf(field.getNumber()), field.getName(),
                        label(field), typeName(field), oneof == null ? NO_ONEOF : oneof.getName()));
            }
        }
        storedProtobufEnums().forEach((name, protobufEnum) -> protobufEnum.getValues().forEach(value ->
                lines.add(String.join("|", name, String.valueOf(value.getNumber()), value.getName()))));
        Stream.concat(OWN_ENUMS_STORED_BY_NAME.stream(), ENUMS_OF_OTHER_MODULES_STORED_BY_NAME.stream())
                .flatMap(enumClass -> Arrays.stream(enumClass.getEnumConstants())
                        .map(constant -> enumClass.getName() + "|" + constant.name()))
                .forEach(lines::add);
        return List.copyOf(lines);
    }

    // The type of each enum field of the stored messages by its full name
    static Map<String, EnumDescriptor> storedProtobufEnums() {
        Map<String, EnumDescriptor> enums = new TreeMap<>();
        for (Descriptor message : storedMessages()) {
            message.getFields().stream()
                    .filter(field -> field.getJavaType() == FieldDescriptor.JavaType.ENUM)
                    .forEach(field -> enums.put(field.getEnumType().getFullName(), field.getEnumType()));
        }
        return enums;
    }

    private static List<Descriptor> storedMessages() {
        Map<String, Descriptor> reached = new LinkedHashMap<>();
        Deque<Descriptor> open = new ArrayDeque<>(List.of(bisq.trade.protobuf.MuSigTradeStore.getDescriptor()));
        while (!open.isEmpty()) {
            Descriptor message = open.pop();
            if (reached.putIfAbsent(message.getFullName(), message) != null) {
                continue;
            }
            message.getFields().stream()
                    .filter(field -> field.getJavaType() == FieldDescriptor.JavaType.MESSAGE)
                    .forEach(field -> open.push(field.getMessageType()));
        }
        return List.copyOf(reached.values());
    }

    // The lines of the messages and enums of trade.proto and of the rpc.proto copy and of the enums which a daemon problem
    // stores by name. The other lines belong to other modules, whose additive changes need no edit of the pin
    public static List<String> ownSchemaLines(List<String> schema) {
        return schema.stream()
                .filter(line -> line.startsWith("trade.") || line.startsWith("musigrpc.")
                        || OWN_ENUMS_STORED_BY_NAME.stream().anyMatch(type -> line.startsWith(type.getName() + "|")))
                .toList();
    }

    public static List<String> pinnedSchema() {
        return readLines(RESOURCES + "schema.txt");
    }

    /**
     * The open states of the role which its pinned table reaches from INIT: each source of a row which a reached state
     * or {@value #ANY} starts. A final state is the source of no row, so it has no golden trade.
     */
    public static Set<String> sourceStatesReachableFromInit(List<Row> rows) {
        Map<String, List<Row>> rowsBySource = new HashMap<>();
        rows.forEach(row -> rowsBySource.computeIfAbsent(row.source(), key -> new ArrayList<>()).add(row));
        Set<String> reached = new LinkedHashSet<>();
        Deque<String> open = new ArrayDeque<>(List.of(MuSigTradeState.INIT.name()));
        while (!open.isEmpty()) {
            String state = open.pop();
            if (!reached.add(state)) {
                continue;
            }
            List<Row> outgoing = new ArrayList<>(rowsBySource.getOrDefault(state, List.of()));
            outgoing.addAll(rowsBySource.getOrDefault(ANY, List.of()));
            outgoing.stream()
                    .filter(row -> !row.internal())
                    .map(Row::target)
                    .forEach(open::push);
        }
        reached.retainAll(rowsBySource.keySet());
        return new TreeSet<>(reached);
    }

    // The golden trades by role and state name, as the index lists them
    public static Map<Role, Set<String>> pinnedFixtureIndex() {
        Map<Role, Set<String>> index = new HashMap<>();
        for (String line : readLines(RESOURCES + "trades/index.txt")) {
            String[] parts = line.split(" ");
            index.computeIfAbsent(Role.valueOf(parts[0]), key -> new TreeSet<>()).add(parts[1]);
        }
        return index;
    }

    public static bisq.trade.protobuf.Trade readFixture(Role role, String state) throws IOException {
        return bisq.trade.protobuf.Trade.parseFrom(readBase64(fixturePath(role, state)));
    }

    public static bisq.trade.protobuf.Trade readFullFixture(Role role) throws IOException {
        return bisq.trade.protobuf.Trade.parseFrom(readBase64(RESOURCES + "full-trades/" + role.name() + ".b64"));
    }

    public static bisq.trade.protobuf.Trade readMarkerFixture(Role role) throws IOException {
        return bisq.trade.protobuf.Trade.parseFrom(readBase64(RESOURCES + "marker-trades/" + role.name() + ".b64"));
    }

    public static bisq.trade.protobuf.Trade readWriteAheadFixture(Role role) throws IOException {
        return bisq.trade.protobuf.Trade.parseFrom(readBase64(RESOURCES + "write-ahead-trades/" + role.name() + ".b64"));
    }

    public static bisq.trade.protobuf.MuSigClosedTrade readClosedFixture(String name) throws IOException {
        return bisq.trade.protobuf.MuSigClosedTrade.parseFrom(readBase64(RESOURCES + "closed-trades/" + name + ".b64"));
    }

    // Every golden record: the trades per state, the full, the marker and the write-ahead trades and the closed trades
    public static List<Message> allGoldenRecords() throws IOException {
        List<Message> records = new ArrayList<>();
        for (Map.Entry<Role, Set<String>> entry : pinnedFixtureIndex().entrySet()) {
            for (String state : entry.getValue()) {
                records.add(readFixture(entry.getKey(), state));
            }
        }
        for (Role role : Role.values()) {
            records.add(readFullFixture(role));
        }
        for (Role role : MuSigFullGoldenTrades.markerRoles()) {
            records.add(readMarkerFixture(role));
            records.add(readWriteAheadFixture(role));
        }
        for (String name : MuSigFullGoldenTrades.CLOSED_TRADES) {
            records.add(readClosedFixture(name));
        }
        return records;
    }

    /**
     * The fields which some golden record must set: each field of the messages of trade.proto and of the copy of
     * rpc.proto which a stored trade or a closed trade reaches, without {@link #NOT_COVERED} and without the fields of
     * {@link #NOT_DESCENDED}. The messages of the other protos are pinned by the schema only.
     */
    public static Set<String> fieldsToCover() {
        Set<String> fields = new TreeSet<>();
        Set<String> visited = new HashSet<>();
        Deque<Descriptor> open = new ArrayDeque<>(List.of(bisq.trade.protobuf.Trade.getDescriptor(),
                bisq.trade.protobuf.MuSigClosedTrade.getDescriptor()));
        while (!open.isEmpty()) {
            Descriptor message = open.pop();
            if (!visited.add(message.getFullName()) || NOT_DESCENDED.containsKey(message.getFullName())
                    || !isMuSigMessage(message)) {
                continue;
            }
            for (FieldDescriptor field : message.getFields()) {
                if (NOT_COVERED.containsKey(field.getFullName())) {
                    continue;
                }
                fields.add(field.getFullName());
                if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
                    open.push(field.getMessageType());
                }
            }
        }
        return fields;
    }

    // The full names of the fields which the message and its nested messages set (a proto3 field without presence
    // counts only with a value other than its default)
    public static void collectSetFields(Message message, Set<String> fields) {
        for (Map.Entry<FieldDescriptor, Object> field : message.getAllFields().entrySet()) {
            fields.add(field.getKey().getFullName());
            if (field.getKey().getJavaType() != FieldDescriptor.JavaType.MESSAGE) {
                continue;
            }
            if (field.getKey().isRepeated()) {
                ((List<?>) field.getValue()).forEach(value -> collectSetFields((Message) value, fields));
            } else {
                collectSetFields((Message) field.getValue(), fields);
            }
        }
    }

    /**
     * The singular fields of one message which hold the same value, in the message and its nested messages of trade.proto
     * and of the copy of rpc.proto. A read which exchanges two such fields would write the stored form again unchanged. A
     * boolean and an enum have too few values to differ, so they are left out.
     */
    public static Set<String> fieldsWithTheSameValue(Message message) {
        Set<String> found = new TreeSet<>();
        collectFieldsWithTheSameValue(message, found);
        return found;
    }

    private static void collectFieldsWithTheSameValue(Message message, Set<String> found) {
        Descriptor descriptor = message.getDescriptorForType();
        if (NOT_DESCENDED.containsKey(descriptor.getFullName()) || !isMuSigMessage(descriptor)) {
            return;
        }
        Map<Object, String> nameByValue = new HashMap<>();
        for (Map.Entry<FieldDescriptor, Object> entry : message.getAllFields().entrySet()) {
            FieldDescriptor field = entry.getKey();
            boolean isMessage = field.getJavaType() == FieldDescriptor.JavaType.MESSAGE;
            if (field.isRepeated()) {
                if (isMessage) {
                    ((List<?>) entry.getValue()).forEach(value -> collectFieldsWithTheSameValue((Message) value, found));
                }
                continue;
            }
            if (field.getJavaType() == FieldDescriptor.JavaType.BOOLEAN
                    || field.getJavaType() == FieldDescriptor.JavaType.ENUM) {
                continue;
            }
            String other = nameByValue.putIfAbsent(entry.getValue(), field.getName());
            if (other != null) {
                found.add(descriptor.getFullName() + " " + other + " " + field.getName());
            }
            if (isMessage) {
                collectFieldsWithTheSameValue((Message) entry.getValue(), found);
            }
        }
    }

    static boolean isMuSigMessage(Descriptor message) {
        return Set.of("trade", "musigrpc").contains(message.getFile().getPackage());
    }

    // The fields of the message and its nested messages which the current protos do not know, by their path
    public static List<String> unknownFields(Message message) {
        List<String> unknown = new ArrayList<>();
        collectUnknownFields(message, message.getDescriptorForType().getName(), unknown);
        return unknown;
    }

    private static void collectUnknownFields(Message message, String path, List<String> unknown) {
        if (!message.getUnknownFields().asMap().isEmpty()) {
            unknown.add(path + " " + message.getUnknownFields().asMap().keySet());
        }
        for (Map.Entry<FieldDescriptor, Object> field : message.getAllFields().entrySet()) {
            if (field.getKey().getJavaType() != FieldDescriptor.JavaType.MESSAGE) {
                continue;
            }
            String fieldPath = path + "." + field.getKey().getName();
            if (field.getKey().isRepeated()) {
                List<?> values = (List<?>) field.getValue();
                for (int i = 0; i < values.size(); i++) {
                    collectUnknownFields((Message) values.get(i), fieldPath + "[" + i + "]", unknown);
                }
            } else {
                collectUnknownFields((Message) field.getValue(), fieldPath, unknown);
            }
        }
    }

    /**
     * The stored form of the golden trade of the role in the state, built with the current code. The trade of
     * {@link #STATE_WITH_QUEUE} also holds the peer's custom payout PSBT in its event queue, which has no transition
     * on the Warning path, and the processed event types of the events which led to the state.
     */
    public static bisq.trade.protobuf.Trade currentFixture(Role role, String state) {
        MuSigTrade trade = role.newTrade();
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder().setState(state);
        fixOfferOfThisRun(builder);
        if (state.equals(STATE_WITH_QUEUE.name())) {
            MuSigCustomPayoutPsbtMessage message = new MuSigCustomPayoutPsbtMessage("golden-psbt", trade.getId(),
                    MuSigProtocol.VERSION, trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    new byte[20], MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbtOfOtherSigner());
            builder.addQueuedTradeMessages(message.toValueProto(false))
                    .addAllProcessedEventTypes(eventTypesOnTheWayTo(currentRows(role), state));
            builder.getMuSigTradeBuilder()
                    .setDepositTxId(MuSigTestPsbts.TX_ID)
                    .setDepositSigningStartedDate(1_700_000_100_000L)
                    .setAgreedDepositTxFeeRate(MuSigFullGoldenTrades.DEPOSIT_TX_FEE_RATE)
                    .setAgreedPreparedTxFeeRate(MuSigFullGoldenTrades.PREPARED_TX_FEE_RATE);
        }
        try {
            // The stored form is the one the current code writes for the trade it reads
            return MuSigTrade.fromProto(builder.build()).toProto(false);
        } catch (Exception e) {
            throw new IllegalStateException("The golden trade " + role + " " + state + " cannot be read", e);
        }
    }

    // The offer takes the time of its creation and the version of the app. Fixed values keep a golden trade the same in
    // every run and after a change of the app version
    static void fixOfferOfThisRun(bisq.trade.protobuf.Trade.Builder builder) {
        builder.getContractBuilder().getOfferBuilder().setDate(OFFER_DATE).setAppVersion(OFFER_APP_VERSION);
    }

    /**
     * Writes the forms of the current code to {@value #CURRENT_FORMS_DIR} in the build directory, in the layout of the
     * pinned resources, and returns that directory. It removes an earlier output first, so that a copy carries no file
     * of a state which the current code no longer reaches.
     */
    public static Path writeCurrentForms() throws IOException {
        Path dir = buildDir().resolve(CURRENT_FORMS_DIR);
        deleteRecursively(dir);
        write(dir.resolve("trade-states.txt"), currentStateNames());
        write(dir.resolve("schema.txt"), currentSchema());
        List<String> index = new ArrayList<>();
        for (Role role : Role.values()) {
            write(dir.resolve("transitions/" + role.name() + ".txt"), currentTable(role));
            for (String state : sourceStatesReachableFromInit(currentRows(role))) {
                index.add(role.name() + " " + state);
                writeBase64(dir.resolve("trades/" + role.name() + "/" + state + ".b64"),
                        currentFixture(role, state).toByteArray());
            }
        }
        write(dir.resolve("trades/index.txt"), index);
        for (Role role : Role.values()) {
            writeBase64(dir.resolve("full-trades/" + role.name() + ".b64"),
                    MuSigFullGoldenTrades.fullTrade(role).toByteArray());
        }
        for (Role role : MuSigFullGoldenTrades.markerRoles()) {
            writeBase64(dir.resolve("marker-trades/" + role.name() + ".b64"),
                    MuSigFullGoldenTrades.markerTrade(role).toByteArray());
            writeBase64(dir.resolve("write-ahead-trades/" + role.name() + ".b64"),
                    MuSigFullGoldenTrades.writeAheadTrade(role).toByteArray());
        }
        for (String name : MuSigFullGoldenTrades.CLOSED_TRADES) {
            writeBase64(dir.resolve("closed-trades/" + name + ".b64"),
                    MuSigFullGoldenTrades.closedTrade(name).toByteArray());
        }
        return dir;
    }

    // The paths of the golden records which the tests read, below the pinned resources
    public static Set<String> readGoldenFiles() {
        Set<String> files = new TreeSet<>();
        pinnedFixtureIndex().forEach((role, states) ->
                states.forEach(state -> files.add("trades/" + role.name() + "/" + state + ".b64")));
        for (Role role : Role.values()) {
            files.add("full-trades/" + role.name() + ".b64");
        }
        for (Role role : MuSigFullGoldenTrades.markerRoles()) {
            files.add("marker-trades/" + role.name() + ".b64");
            files.add("write-ahead-trades/" + role.name() + ".b64");
        }
        for (String name : MuSigFullGoldenTrades.CLOSED_TRADES) {
            files.add("closed-trades/" + name + ".b64");
        }
        return files;
    }

    // The same as found on disk
    public static Set<String> goldenFilesOnDisk() throws IOException {
        Path resources;
        try {
            resources = Path.of(Objects.requireNonNull(MuSigPersistedForms.class.getClassLoader()
                    .getResource(RESOURCES), "Missing pinned resources " + RESOURCES).toURI());
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        try (Stream<Path> paths = Files.walk(resources)) {
            return paths.filter(path -> path.toString().endsWith(".b64"))
                    .map(path -> resources.relativize(path).toString().replace('\\', '/'))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    // The build directory of the module: under Gradle the test classes are in build/classes/java/test of the module,
    // so the output does not depend on the working directory of the test run. A build into another directory, for
    // example of an IDE, writes next to its classes, also in a checkout below a directory named build
    private static Path buildDir() throws IOException {
        Path classes;
        try {
            classes = Path.of(MuSigPersistedForms.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        for (Path path = classes; path != null; path = path.getParent()) {
            if (path.endsWith("build/classes")) {
                return path.getParent();
            }
        }
        return classes;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static String label(FieldDescriptor field) {
        if (field.isRepeated()) {
            return "repeated";
        }
        return field.toProto().getProto3Optional() ? "optional" : "singular";
    }

    private static String typeName(FieldDescriptor field) {
        return switch (field.getJavaType()) {
            case MESSAGE -> field.getMessageType().getFullName();
            case ENUM -> field.getEnumType().getFullName();
            default -> field.getType().name();
        };
    }

    static List<Row> currentRows(Role role) {
        return currentTable(role).stream().map(Row::parse).toList();
    }

    // The event types of the shortest way from INIT to the state over the transitions which change the state. The
    // maker's confirmation before the taker's message is left out: the usual way of a maker goes through the message,
    // and the trades built here hold the taker's data, so their history names the message as before. So no generated
    // form, settlement case or full trade is a maker which moved on by its confirmation: MuSigTradeServiceTest stores
    // and reads that shape back, and MuSigAccountPayloadExchangeTest closes it after the taker's late message
    static List<String> eventTypesOnTheWayTo(List<Row> rows, String target) {
        Map<String, Optional<Row>> reachedBy = new HashMap<>();
        reachedBy.put(MuSigTradeState.INIT.name(), Optional.empty());
        Deque<String> open = new ArrayDeque<>(List.of(MuSigTradeState.INIT.name()));
        while (!open.isEmpty() && !reachedBy.containsKey(target)) {
            String state = open.removeFirst();
            for (Row row : rows) {
                if (row.source().equals(state) && !row.internal() && !isMakersConfirmationBeforeTheTakersMessage(row)
                        && !reachedBy.containsKey(row.target())) {
                    reachedBy.put(row.target(), Optional.of(row));
                    open.addLast(row.target());
                }
            }
        }
        List<String> types = new ArrayList<>();
        for (Optional<Row> row = reachedBy.get(target); row != null && row.isPresent();
             row = reachedBy.get(row.get().source())) {
            types.add(0, row.get().eventClassName());
        }
        if (types.isEmpty()) {
            throw new IllegalStateException("No way from INIT to " + target);
        }
        return types;
    }

    private static boolean isMakersConfirmationBeforeTheTakersMessage(Row row) {
        return row.source().equals(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name())
                && row.eventClassName().equals(DepositTxConfirmedEvent.class.getName());
    }

    private static String tablePath(Role role) {
        return RESOURCES + "transitions/" + role.name() + ".txt";
    }

    private static String fixturePath(Role role, String state) {
        return RESOURCES + "trades/" + role.name() + "/" + state + ".b64";
    }

    // Lines of a pinned file without the comments, which start with #
    private static List<String> readLines(String path) {
        try {
            return new String(readResource(path), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] readResource(String path) throws IOException {
        try (InputStream stream = MuSigPersistedForms.class.getClassLoader().getResourceAsStream(path)) {
            if (stream == null) {
                throw new IOException("Missing pinned resource " + path + ". " + REGENERATION);
            }
            return stream.readAllBytes();
        }
    }

    private static byte[] readBase64(String path) throws IOException {
        return Base64.getMimeDecoder().decode(readResource(path));
    }

    private static void writeBase64(Path file, byte[] bytes) throws IOException {
        byte[] encoded = Base64.getMimeEncoder(76, "\n".getBytes(StandardCharsets.US_ASCII)).encode(bytes);
        Files.createDirectories(file.getParent());
        Files.write(file, (new String(encoded, StandardCharsets.US_ASCII) + "\n").getBytes(StandardCharsets.US_ASCII));
    }

    private static void write(Path file, List<String> lines) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
