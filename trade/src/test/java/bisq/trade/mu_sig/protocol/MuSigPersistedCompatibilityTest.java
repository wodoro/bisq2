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

import bisq.common.fsm.Event;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms.Role;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms.Row;
import bisq.trade.protobuf.CustomCloseTradeRequest;
import com.google.protobuf.ByteString;
import com.google.protobuf.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A trade is stored by the names of its state and its processed event types and by the field numbers of trade.proto,
 * and the state machine orders states by the position of their constants. A stored trade must load and go on after an
 * update, so these tests compare the current code with pinned forms which they never derive from it: the order of the
 * state names, the transition table of each role, and one golden stored trade per open state of each pinned table.
 */
class MuSigPersistedCompatibilityTest {
    // The events which a golden trade takes without a daemon answer, in the order of preference: before the commit
    // point the peer's error report fails the trade, past it the peer's confirmed Warning Tx moves it to the Warning
    // path, and in that state the Redirect Tx closes it
    private static final List<String> DELIVERED_EVENTS = List.of(
            "MuSigReportErrorMessage|FAILED_AT_PEER",
            "PeersWarningTxSeenEvent|PEERS_WARNING_TX_SEEN",
            "PeersRedirectClosedEvent|PEERS_REDIRECT_CLOSED_TRADE");

    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void theTransitionTableOfEachRoleIsThePinnedOne(Role role) {
        assertThat(MuSigPersistedForms.currentTable(role))
                .as("The transition table of %s differs from the pinned one. The table decides which stored "
                        + "states and event types a stored trade can take. %s", role, MuSigPersistedForms.REGENERATION)
                .containsExactlyElementsOf(MuSigPersistedForms.pinnedTableLines(role));
    }

    // A stored trade embeds messages of every proto which trade.proto imports, among them the copy of the musigd
    // rpc.proto, and a golden trade shows a renumbered field only if it sets the field. So the schema itself is pinned:
    // a pinned field which the current descriptors no longer have with its number, name, label and type was renumbered,
    // retyped, renamed or removed, a pinned enum value was renumbered, renamed or removed, and a missing reserved line
    // frees the number of a removed field
    @Test
    void theStoredSchemaKeepsEveryPinnedFieldAndEnumValue() {
        List<String> pinned = MuSigPersistedForms.pinnedSchema();

        assertThat(pinned).anyMatch(line -> line.startsWith("trade.MuSigTradeStore|"))
                .anyMatch(line -> line.startsWith("musigrpc."))
                .contains("trade.Trade|reserved|32-32", "trade.Trade|reserved|submarineTrade");
        assertThat(MuSigPersistedForms.currentSchema())
                .as("The stored schema lacks pinned fields, enum values, names or reserved numbers (shown below as not "
                        + "found). A renamed field keeps the stored form; a renumbered, retyped or removed one loses "
                        + "stored data. %s", MuSigPersistedForms.REGENERATION)
                .containsAll(pinned);
    }

    // A new field or constant is compatible, but as long as it is not pinned, a later change of it is not seen
    @Test
    void everyFieldAndEnumValueOfTheMuSigMessagesIsPinned() {
        assertThat(MuSigPersistedForms.ownSchemaLines(MuSigPersistedForms.currentSchema()))
                .as("The schema of trade.proto and of the rpc.proto copy, and the enums which a daemon problem stores "
                        + "by name, have lines which are not pinned. If only lines were added, add them to schema.txt. "
                        + "A new field also needs a value in a golden record, see the README of the resources")
                .containsExactlyElementsOf(MuSigPersistedForms.ownSchemaLines(MuSigPersistedForms.pinnedSchema()));
    }

    // The enums come from the schema of the store, so an enum of a new field fails until its Java enum is named
    @Test
    void theJavaEnumOfEachStoredProtobufEnumIsCompared() throws Exception {
        assertThat(MuSigStoredProtobufEnums.javaEnumsByProtobufEnum())
                .as("The Java enums of the protobuf enums which the trade store reaches. Change JAVA_ENUMS of "
                        + "MuSigStoredProtobufEnums")
                .containsOnlyKeys(MuSigPersistedForms.storedProtobufEnums().keySet());
    }

    static Set<String> storedProtobufEnums() {
        return MuSigPersistedForms.storedProtobufEnums().keySet();
    }

    // A golden trade sets one or a few values of each enum, and schema.txt pins the protobuf side only
    @ParameterizedTest(name = "{0}")
    @MethodSource("storedProtobufEnums")
    void everyStoredValueOfAProtobufEnumIsReadAsTheJavaConstantOfItsName(String protobufEnum) throws Exception {
        Map<String, String> readNames = MuSigStoredProtobufEnums.readNames(
                MuSigStoredProtobufEnums.javaEnumsByProtobufEnum().get(protobufEnum));

        assertThat(readNames).isNotEmpty().allSatisfy((stored, read) -> assertThat(read)
                .as("The Java constant which is read for the stored value %s. A renamed constant needs a migration, as "
                        + "the stored value is read as the fallback", stored)
                .isEqualTo(stored));
    }

    // Class.forName of the pinned names, not the classes of the current protocols, which would always resolve
    @Test
    void everyEventTypeOfThePinnedTablesLoadsAsAnEvent() {
        Set<String> names = new TreeSet<>();
        for (Role role : Role.values()) {
            MuSigPersistedForms.pinnedTable(role).forEach(row -> names.add(row.eventClassName()));
        }
        assertThat(names).isNotEmpty();
        names.forEach(MuSigPersistedCompatibilityTest::assertLoadsAsEvent);
    }

    @Test
    void theGoldenTradesAreTheOpenStatesWhichThePinnedTablesReachFromInit() {
        Map<Role, Set<String>> index = MuSigPersistedForms.pinnedFixtureIndex();
        for (Role role : Role.values()) {
            assertThat(index.get(role))
                    .as("The golden trades of %s. %s", role, MuSigPersistedForms.REGENERATION)
                    .containsExactlyInAnyOrderElementsOf(
                            MuSigPersistedForms.sourceStatesReachableFromInit(MuSigPersistedForms.pinnedTable(role)));
            assertThat(index.get(role)).contains(MuSigPersistedForms.STATE_WITH_QUEUE.name());
        }
    }

    static Stream<Arguments> goldenTrades() {
        List<Arguments> arguments = new ArrayList<>();
        MuSigPersistedForms.pinnedFixtureIndex().forEach((role, states) ->
                states.forEach(state -> arguments.add(Arguments.of(role, state))));
        return arguments.stream();
    }

    // The stored trade holds no field which the current trade.proto does not know, reads with its state and event
    // types, writes the same form again and takes the event of its pinned row
    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("goldenTrades")
    void aGoldenTradeLoadsUnchangedAndTakesItsPinnedEvent(Role role, String state) throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigPersistedForms.readFixture(role, state);
        MuSigTrade trade = loadUnchanged(stored, role + " " + state);
        assertThat(trade.getTradeState().name()).as("The state of the golden trade %s %s", role, state)
                .isEqualTo(state);

        Row row = deliveredRow(role, state);
        Class<? extends Event> eventClass = assertLoadsAsEvent(row.eventClassName());
        MuSigProtocol protocol = role.protocol(trade);
        protocol.handle(newEvent(eventClass, trade));

        assertThat(trade.getTradeState().name())
                .as("The golden trade %s %s after the event of the pinned row %s. %s", role, state, row.line(),
                        MuSigPersistedForms.REGENERATION)
                .isEqualTo(row.target());
        // The peer's PSBT has no transition on the Warning path, so it stays queued
        assertThat(trade.getEventQueue()).hasSize(stored.getQueuedTradeMessagesCount());
    }

    // The trade with all the data of a signed custom payout reads and writes every field unchanged and takes the
    // peer's Warning Tx, which needs no daemon answer
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aFullGoldenTradeLoadsUnchangedAndTakesItsPinnedEvent(Role role) throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigPersistedForms.readFullFixture(role);
        MuSigTrade trade = loadUnchanged(stored, role + " full");
        assertThat(trade.getTradeState()).isEqualTo(MuSigFullGoldenTrades.FULL_STATE);
        Row row = deliveredRow(role, MuSigFullGoldenTrades.FULL_STATE.name());

        role.protocol(trade).handle(newEvent(assertLoadsAsEvent(row.eventClassName()), trade));

        assertThat(trade.getTradeState().name()).as("The full golden trade %s after %s", role, row.line())
                .isEqualTo(row.target());
    }

    // The full golden trade also takes its next normal step against a daemon stub: continueTrade, which a restart calls,
    // finalizes the custom payout from the two stored PSBTs, sends the daemon the one of the peer and ends the stored
    // problem of the kept step
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aFullGoldenTradeFinalizesItsCustomPayoutFromTheStoredPsbts(Role role) throws Exception {
        MuSigTrade trade = loadUnchanged(MuSigPersistedForms.readFullFixture(role), role + " full");
        assertThat(trade.findDaemonProblem()).isPresent();
        MuSigSettlementDriver driver = new MuSigSettlementDriver();

        driver.protocol(MuSigSettlementDriver.Role.ofProtocol(role.name()), trade).continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
        assertThat(driver.daemonRequests("customCloseTrade")).containsExactly(CustomCloseTradeRequest.newBuilder()
                .setTradeId(trade.getId())
                .setPeersCustomPayoutPsbt(ByteString.copyFrom(MuSigTestPsbts.psbtOfOtherSigner()))
                .build());
        assertThat(trade.getMyself().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .map(CustomCloseTradeResponse::getCustomPayoutTx)).contains(MuSigTestPsbts.signedTx());
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // A maker restored after it wrote the write-ahead marker and before the answer of its SignDepositTx call may have
    // signed the DepositTx, which the taker can still publish. So the peer's error report must not end it (bisq-musig
    // ADR-0009 R1)
    @ParameterizedTest(name = "{0}")
    @MethodSource("markerRoles")
    void aStoredMakerWithTheMarkerKeepsItsStateAtTheErrorReportOfThePeer(Role role) throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigPersistedForms.readMarkerFixture(role);
        MuSigTrade trade = loadUnchanged(stored, role + " marker");
        assertThat(trade.getTradeState()).isEqualTo(MuSigFullGoldenTrades.MARKER_STATE);
        assertThat(trade.getCommitPosition()).isEqualTo(MuSigCommitPosition.MARKER_WRITTEN);

        role.protocol(trade).handle(newEvent(MuSigReportErrorMessage.class, trade));

        assertThat(trade.getTradeState()).isEqualTo(MuSigFullGoldenTrades.MARKER_STATE);
        // A report which failed in its handler would keep the state as well, in the queue and with an alert
        assertThat(trade.hasPeersErrorReport()).isTrue();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // The store of the completed marker write holds what a restart needs to run the step again: message C in the queue
    // and the own partial signatures with the contractual txids. The replay itself is in MuSigWriteAheadOfMessageCTest
    @ParameterizedTest(name = "{0}")
    @MethodSource("markerRoles")
    void aStoredMakerWithTheWriteAheadLoadsUnchangedAndKeepsIt(Role role) throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigPersistedForms.readWriteAheadFixture(role);
        MuSigTrade trade = loadUnchanged(stored, role + " write-ahead");
        assertThat(trade.getTradeState()).isEqualTo(MuSigFullGoldenTrades.MARKER_STATE);
        assertThat(trade.getCommitPosition()).isEqualTo(MuSigCommitPosition.MARKER_WRITTEN);
        assertThat(trade.findOwnWarningTxId()).isPresent();
        assertThat(trade.getEventQueue()).hasSize(1).allMatch(SetupTradeMessage_C.class::isInstance);

        role.protocol(trade).handle(newEvent(MuSigReportErrorMessage.class, trade));

        assertThat(trade.getTradeState()).isEqualTo(MuSigFullGoldenTrades.MARKER_STATE);
        assertThat(trade.hasPeersErrorReport()).isTrue();
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    static Stream<Role> markerRoles() {
        return MuSigFullGoldenTrades.markerRoles().stream();
    }

    // The schema pin shows a renumbered field; a field which the current code loses or reads into another field shows only
    // in the round trip of a stored value. So every field of the MuSig messages has a value in some golden record, and a
    // new field fails here until a golden record sets it
    @Test
    void everyFieldOfTheStoredMuSigMessagesIsSetInAGoldenRecord() throws Exception {
        Set<String> set = new TreeSet<>();
        MuSigPersistedForms.allGoldenRecords().forEach(record -> MuSigPersistedForms.collectSetFields(record, set));

        Set<String> missing = new TreeSet<>(MuSigPersistedForms.fieldsToCover());
        missing.removeAll(set);

        assertThat(missing)
                .as("Fields of the stored MuSig messages which no golden record sets. Set them in "
                        + "MuSigFullGoldenTrades. %s", MuSigPersistedForms.REGENERATION)
                .isEmpty();
    }

    // The round trip shows an exchanged pair of fields only if their values differ. A class which reads many fields of one
    // type by a positional constructor exchanges two of them easily
    @Test
    void noTwoFieldsOfAMuSigMessageHoldTheSameValueInAGoldenRecord() throws Exception {
        Set<String> sameValue = new TreeSet<>();
        MuSigPersistedForms.allGoldenRecords()
                .forEach(record -> sameValue.addAll(MuSigPersistedForms.fieldsWithTheSameValue(record)));

        assertThat(sameValue)
                .as("Fields of a stored MuSig message with the same value in a golden record. Give each field a value "
                        + "of its own in MuSigFullGoldenTrades. %s", MuSigPersistedForms.REGENERATION)
                .isEmpty();
    }

    // The round trip does not show two fields which both toProto and fromProto exchange: the stored trade is written again
    // unchanged, but the trade has the values in the members of each other. So the member of each set field must have the
    // stored value. The names of the fields of the same messages are pinned by schema.txt
    @Test
    void theMemberOfEachStoredFieldOfAMuSigMessageHasTheStoredValue() throws Exception {
        Set<String> compared = new TreeSet<>();
        Set<String> differences = new TreeSet<>();
        MuSigStoredFieldValues values = new MuSigStoredFieldValues(compared, differences);
        for (Message record : MuSigPersistedForms.allGoldenRecords()) {
            values.compare(record, record instanceof bisq.trade.protobuf.MuSigClosedTrade closed
                    ? MuSigClosedTrade.fromProto(closed)
                    : MuSigTrade.fromProto((bisq.trade.protobuf.Trade) record));
        }

        assertThat(differences).as("Fields of the golden records which the current code reads into another member")
                .isEmpty();
        assertThat(compared).containsAll(MuSigPersistedForms.fieldsToCover());
    }

    // A daemon problem names its step by the simple name of the event class, and the custom payout eligibility and the
    // Warning path compare it with class names. A renamed event class leaves a stored problem without its step. Both
    // sides are pinned files, so this sees golden records which were not regenerated with the tables of a renamed event,
    // as those of a release never are
    @Test
    void everyStoredDaemonProblemNamesAnEventOfThePinnedTables() throws Exception {
        Set<String> eventNames = new TreeSet<>();
        for (Role role : Role.values()) {
            MuSigPersistedForms.pinnedTable(role).forEach(row -> eventNames.add(
                    row.eventClassName().substring(row.eventClassName().lastIndexOf('.') + 1)));
        }
        List<String> steps = new ArrayList<>();
        for (Message record : MuSigPersistedForms.allGoldenRecords()) {
            bisq.trade.protobuf.Trade trade = record instanceof bisq.trade.protobuf.MuSigClosedTrade closed
                    ? closed.getTrade()
                    : (bisq.trade.protobuf.Trade) record;
            if (trade.getMuSigTrade().hasDaemonProblem()) {
                steps.add(trade.getMuSigTrade().getDaemonProblem().getStep());
            }
        }

        assertThat(steps).isNotEmpty();
        assertThat(eventNames).as("The event names of the pinned tables. %s", MuSigPersistedForms.REGENERATION)
                .containsAll(steps);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void eachRoleHasAGoldenTradeWithAQueuedMessageAndProcessedEventTypes(Role role) throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigPersistedForms.readFixture(role,
                MuSigPersistedForms.STATE_WITH_QUEUE.name());

        assertThat(stored.getQueuedTradeMessagesCount()).isEqualTo(1);
        assertThat(stored.getProcessedEventTypesList()).isNotEmpty();
        MuSigTrade trade = MuSigTrade.fromProto(stored);
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // A file which no test reads is never checked, and a regeneration copy can carry one of a removed state or role
    @Test
    void everyGoldenTradeFileIsReadByATest() throws Exception {
        assertThat(MuSigPersistedForms.goldenFilesOnDisk())
                .as("The golden trade files of the resources. %s", MuSigPersistedForms.REGENERATION)
                .isEqualTo(MuSigPersistedForms.readGoldenFiles());
    }

    // Always writes the forms of the current code, so that a regeneration copies them. It is no guard: it checks only
    // that two builds of a golden trade in this JVM are equal (no random key or date). That two runs write the same
    // files is checked by comparing the directories of two runs before a copy
    @Test
    void theFormsOfTheCurrentCodeAreWrittenForARegeneration() throws Exception {
        Path dir = MuSigPersistedForms.writeCurrentForms();

        assertThat(dir.resolve("trades/index.txt")).exists();
        for (Role role : Role.values()) {
            assertThat(MuSigPersistedForms.currentFixture(role, MuSigPersistedForms.STATE_WITH_QUEUE.name()))
                    .isEqualTo(MuSigPersistedForms.currentFixture(role, MuSigPersistedForms.STATE_WITH_QUEUE.name()));
        }
    }

    // The stored trade holds no field which the current protos do not know, its processed event types load, and it
    // reads and writes the same form again
    private static MuSigTrade loadUnchanged(bisq.trade.protobuf.Trade stored, String name) throws Exception {
        assertThat(MuSigPersistedForms.unknownFields(stored))
                .as("Fields of the golden trade %s which the current protos do not know: a field was renumbered or "
                        + "removed. %s", name, MuSigPersistedForms.REGENERATION)
                .isEmpty();
        stored.getProcessedEventTypesList().forEach(MuSigPersistedCompatibilityTest::assertLoadsAsEvent);
        MuSigTrade trade = MuSigTrade.fromProto(stored);
        assertThat(trade.toProto(false)).as("The form which the current code writes for the golden trade %s. %s",
                name, MuSigPersistedForms.REGENERATION).isEqualTo(stored);
        return trade;
    }

    private static Row deliveredRow(Role role, String state) {
        List<Row> rows = MuSigPersistedForms.pinnedTable(role);
        for (String delivered : DELIVERED_EVENTS) {
            String[] parts = delivered.split("\\|");
            for (Row row : rows) {
                if (row.source().equals(state) && !row.internal() && row.target().equals(parts[1])
                        && row.eventClassName().endsWith("." + parts[0])) {
                    return row;
                }
            }
        }
        throw new AssertionError("The pinned table of " + role + " has no row for " + state + " with one of "
                + DELIVERED_EVENTS);
    }

    private static Event newEvent(Class<? extends Event> eventClass, MuSigTrade trade) throws Exception {
        if (eventClass == MuSigReportErrorMessage.class) {
            return new MuSigReportErrorMessage("golden-error", trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), "error", "",
                    TradeProtocolFailure.UNKNOWN);
        }
        return eventClass.getDeclaredConstructor().newInstance();
    }

    private static Class<? extends Event> assertLoadsAsEvent(String className) {
        Class<?> loaded;
        try {
            loaded = Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("The stored event type " + className + " does not load. A stored trade names "
                    + "its processed event types by class name, so a renamed or moved event class breaks it. "
                    + MuSigPersistedForms.REGENERATION, e);
        }
        assertThat(Event.class.isAssignableFrom(loaded)).as(className).isTrue();
        return loaded.asSubclass(Event.class);
    }
}
