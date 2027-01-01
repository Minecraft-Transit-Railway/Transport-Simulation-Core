package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.operation.DeleteDataRequest;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.core.operation.UpdateDataResponse;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.simulation.SimulatorTestSupport;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class SignalColorEditTest {
	@TempDir Path world;

	private Simulator line() {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		for (int i = 0; i < 3; i++) connect(sim, node(i * 80, 0), node((i + 1) * 80, 0));
		connect(sim, node(0, 80), node(80, 80));
		return sim;
	}

	private static Rail rail(Simulator sim, int start) {
		return Data.tryGet(sim.positionsToRail, node(start, 0), node(start + 80, 0));
	}

	private static void send(Simulator sim, ClientData client, UpdateDataRequest request) throws IOException {
		try (final var packet = MessagePack.newDefaultBufferPacker(); final var reply = MessagePack.newDefaultBufferPacker()) {
			request.encodeNetwork(packet);
			try (final var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(packet.toByteArray())) {
				UpdateDataRequest.decodeNetwork(in).update(sim).encodeNetwork(reply);
				MessagePackReadChecks.requireEnd(in);
			}
			try (final var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(reply.toByteArray())) {
				UpdateDataResponse.decodeNetwork(in, client).write();
				MessagePackReadChecks.requireEnd(in);
			}
		}
	}

	@Test void onlyRejectedEditsHaveAPlayerMessage() {
		final var sim = line();
		final var rail = rail(sim, 0);
		final var add = new UpdateDataRequest().addSignalModification(colorEdit(rail, 7, true));
		assertNull(add.update(sim).getRejection());
		assertFalse(rail.isBlocked(17, Rail.BlockReservation.PRE_RESERVE));
		assertNull(add.update(sim).getRejection()); // Same color, even while busy.
		final var remove = new UpdateDataRequest().addSignalModification(colorEdit(rail, 7, false));
		final var busy = remove.update(sim).getRejection();
		assertEquals("signal_group_busy", busy.getKey());
		assertTrue(busy.getParameters().isEmpty());
		assertTrue(rail.hasSignalColors());
		final var missing = new SignalModification(node(300, 0), node(350, 0), true);
		assertEquals("rail_not_found_action", new UpdateDataRequest().addSignalModification(missing).update(sim).getRejection().getKey());
	}

	@Test void queryIsAdvisoryAndFailedBatchCannotPartiallyReachTheClient() throws IOException {
		final var sim = line();
		final var client = new ClientData();
		final var a = rail(sim, 0);
		final var b = rail(sim, 80);
		final var c = rail(sim, 160);
		final var missing = new SignalModification(node(300, 0), node(350, 0), true);
		assertFalse(applyColors(sim, colorEdit(c, 2, true), missing));
		assertFalse(c.hasSignalColors());
		send(sim, client, new UpdateDataRequest().addSignalModification(colorEdit(a, 7, true)));
		final var link = colorEdit(b, 7, true);
		final var other = colorEdit(c, 2, true);
		assertTrue(canEditColors(sim, link, other));
		assertFalse(b.hasSignalColors());
		assertFalse(a.isBlocked(17, Rail.BlockReservation.PRE_RESERVE));
		send(sim, client, new UpdateDataRequest().addSignalModification(other).addSignalModification(link));
		assertFalse(b.hasSignalColors());
		assertFalse(c.hasSignalColors());
		assertEquals(1, client.rails.size());
		assertNull(link.applyModificationToRail(sim));
		a.tick1(new Client[0]);
		assertFalse(canEditColors(sim, link));
		a.tick1(new Client[0]);
		send(sim, client, new UpdateDataRequest().addSignalModification(other).addSignalModification(link));
		assertSame(b, rail(sim, 80));
		assertEquals(3, client.rails.size());
		assertEquals(Set.of(7), client.railIdMap.get(b.getHexId()).getSignalColors());
		assertEquals(Set.of(2), client.railIdMap.get(c.getHexId()).getSignalColors());
		sim.stop();
		final var restored = new Simulator("line", new String[]{"line"}, world, false);
		assertEquals(Set.of(7), rail(restored, 80).getSignalColors());
		assertEquals(Set.of(2), rail(restored, 160).getSignalColors());
	}

	@Test void netChangesRespectOnlyTheConnectedComponentAndBothReservationFrames() {
		final var sim = line();
		final var a = rail(sim, 0);
		final var b = rail(sim, 80);
		final var c = rail(sim, 160);
		final var island = Data.tryGet(sim.positionsToRail, node(0, 80), node(80, 80));
		assertTrue(applyColors(sim, colorEdit(a, 7, true), colorEdit(b, 7, true), colorEdit(c, 7, true), colorEdit(island, 7, true)));
		final var clear = new SignalModification(b.getPosition2(), b.getPosition1(), true);
		a.blockRail(new LongArrayList());
		assertFalse(canEditColors(sim, clear));
		assertEquals(List.of(), SignalModification.tryApply(sim, List.of(clear, colorEdit(b, 7, true))));
		assertTrue(applyColors(sim, colorEdit(island, 7, false)));
		a.tick2(1000);
		assertFalse(applyColors(sim, clear));
		for (int i = 0; i < 2; i++) {
			assertFalse(canEditColors(sim, clear));
			for (final var rail : sim.rails) rail.tick1(new Client[0]);
		}
		assertTrue(applyColors(sim, clear));
		assertFalse(a.isBlocked(1, Rail.BlockReservation.CURRENTLY_RESERVE));
		assertFalse(c.isBlocked(2, Rail.BlockReservation.DO_NOT_RESERVE));
	}

	@Test void newAndSavedColorListsHaveSetSemantics() {
		final var sim = line();
		final var rail = rail(sim, 0);
		final var add = colorEdit(rail, 7, true);
		assertEquals(List.of(rail), SignalModification.tryApply(sim, List.of(add, add)));
		assertEquals(List.of(), SignalModification.tryApply(sim, List.of(add)));
		final var oldFields = new Rail.Fields(rail);
		oldFields.signalColors.add(7);
		final var restored = new Rail(oldFields);
		assertEquals(1, new Rail.Fields(restored).signalColors.size());
		assertTrue(restored.indexRouteResources(new HashMap<>(), 0));
	}

	@Test void cannotBypassBusyCheckBySendingReplacementGeometry() {
		final var sim = line();
		final var rail = rail(sim, 0);
		assertTrue(applyColors(sim, colorEdit(rail, 7, true)));
		assertFalse(rail.isBlocked(1, Rail.BlockReservation.CURRENTLY_RESERVE));
		final var rejected = new UpdateDataRequest().addRail(rail).addSignalModification(colorEdit(rail, 7, false)).update(sim);
		assertEquals("signal_edit_requires_separate_request", rejected.getRejection().getKey());
		assertSame(rail, rail(sim, 0));
		assertTrue(rail.isBlocked(2, Rail.BlockReservation.DO_NOT_RESERVE));
	}

	@Test void styleEditsKeepLiveReservationsAndReachTheClientAndDisk() throws IOException {
		final var sim = line();
		final var client = new ClientData();
		final Rail middle = rail(sim, 80);
		assertTrue(applyColors(sim, colorEdit(rail(sim, 0), 7, true), colorEdit(middle, 7, true)));
		assertFalse(rail(sim, 0).isBlocked(1, Rail.BlockReservation.CURRENTLY_RESERVE));
		middle.blockRail(new LongArrayList());
		final var styles = ObjectArrayList.of("ballast", "sleepers");
		send(sim, client, new UpdateDataRequest().addRail(Rail.copy(middle, styles)));
		send(sim, client, new UpdateDataRequest().addRail(middle));
		assertSame(middle, rail(sim, 80));
		assertSame(middle, sim.railIdMap.get(middle.getHexId()));
		assertTrue(middle.hasManualBlockRequest());
		assertTrue(middle.isBlocked(2, Rail.BlockReservation.DO_NOT_RESERVE));
		assertEquals(styles, client.railIdMap.get(middle.getHexId()).getStyles());
		sim.stop();
		final var restored = new Simulator("line", new String[]{"line"}, world, false);
		assertEquals(styles, rail(restored, 80).getStyles());
		assertEquals(Set.of(7), rail(restored, 80).getSignalColors());
	}

	@Test void styleEditsPreserveActivePathProtection() throws IOException {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		approach(sim, 0);
		connect(sim, node(130, 0), node(310, 0));
		SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(310, 350, false));
		((Data) sim).setCurrentMillis(0);
		schedule(sim, 0, 1000);
		SimulatorTestSupport.step(sim, 1000);
		final var approach = Data.tryGet(sim.positionsToRail, node(80, 0), node(90, 0));
		assertTrue(approach.isPathProtected());
		send(sim, new ClientData(), new UpdateDataRequest().addRail(Rail.copy(approach, ObjectArrayList.of("new"))));
		assertSame(approach, sim.railIdMap.get(approach.getHexId()));
		assertTrue(approach.isPathProtected());
		assertFalse(canEditColors(sim, colorEdit(approach, 7, true)));
	}

	@Test void combinedSpeedAndStyleEditStillAppliesBothFields() throws IOException {
		final var sim = line();
		final var client = new ClientData();
		final var original = rail(sim, 80);
		final var fields = new Rail.Fields(original);
		fields.speedLimit1 = 40;
		final var slower = new Rail(fields);
		send(sim, client, new UpdateDataRequest().addRail(Rail.copy(slower, ObjectArrayList.of("new")))
				.addRail(Rail.copy(slower, ObjectArrayList.of("final"))));
		final var updated = rail(sim, 80);
		assertEquals(40, updated.getSpeedLimitKilometersPerHour(false));
		assertEquals(80, updated.getSpeedLimitKilometersPerHour(true));
		assertEquals(List.of("final"), updated.getStyles());
		assertEquals(updated.getStyles(), client.railIdMap.get(original.getHexId()).getStyles());
	}

	@Test void replacingAnActiveRailKeepsItsResourcesAndPreventsChangingItsColors() {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		approach(sim, 0);
		connect(sim, node(130, 0), node(310, 0));
		SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(310, 350, false));
		final var old = Data.tryGet(sim.positionsToRail, node(80, 0), node(90, 0));
		assertTrue(applyColors(sim, colorEdit(old, 7, true)));
		((Data) sim).setCurrentMillis(0);
		final var train = schedule(sim, 0, 1000);
		SimulatorTestSupport.step(sim, 1000);
		assertTrue(train.headPosition() < 80);
		final var before = new HashMap<TrainSignaling.ConflictResource, Integer>();
		old.indexRouteResources(before, 0);
		assertEquals(2, before.size());
		final var fields = new Rail.Fields(old);
		fields.speedLimit1 = 40;
		new UpdateDataRequest().addRail(new Rail(fields)).update(sim);
		final var current = sim.railIdMap.get(old.getHexId());
		assertNotSame(old, current);
		assertTrue(current.isPathProtected());
		final var after = new HashMap<TrainSignaling.ConflictResource, Integer>();
		current.indexRouteResources(after, 0);
		assertEquals(before, after);
		assertFalse(applyColors(sim, colorEdit(current, 7, false)));
	}

	@Test void editingColorsDoesNotReindexAPathThroughADemolishedRail() {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		approach(sim, 0);
		connect(sim, node(130, 0), node(310, 0));
		SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(310, 350, false));
		((Data) sim).setCurrentMillis(0);
		schedule(sim, 0, 1000);
		final var routes = sim.sidings.iterator().next().getSignalingPlan().routes();
		final var published = routes.endingAt(1);
		final var demolished = Data.tryGet(sim.positionsToRail, node(80, 0), node(90, 0));
		final var platform = Data.tryGet(sim.positionsToRail, node(90, 0), node(130, 0));
		assertTrue(published.rails().containsAll(List.of(demolished, platform)));
		new DeleteDataRequest().addRailId(demolished.getHexId()).delete(sim);
		connect(sim, node(80, 0), node(90, 0));
		assertTrue(applyColors(sim, colorEdit(platform, 7, true)));
		assertSame(published, routes.endingAt(1));
		assertEquals(Set.of(7), platform.getSignalColors());
	}

	@Test void deletingAConnectorSplitsOnlyItsOwnColorComponent() {
		final var sim = line();
		final var a = rail(sim, 0);
		final var b = rail(sim, 80);
		final var c = rail(sim, 160);
		final var island = Data.tryGet(sim.positionsToRail, node(0, 80), node(80, 80));
		assertTrue(applyColors(sim, colorEdit(a, 7, true), colorEdit(b, 7, true), colorEdit(c, 7, true),
				colorEdit(a, 8, true), colorEdit(island, 7, true)));
		final var shared = new HashMap<TrainSignaling.ConflictResource, Integer>();
		final var isolated = new HashMap<TrainSignaling.ConflictResource, Integer>();
		a.indexRouteResources(shared, 0);
		c.indexRouteResources(shared, 1);
		island.indexRouteResources(isolated, 0);
		assertEquals(4, shared.size()); // Two tracks and two colors.
		new DeleteDataRequest().addRailId(b.getHexId()).delete(sim);
		final var split = new HashMap<TrainSignaling.ConflictResource, Integer>();
		c.indexRouteResources(split, 0);
		a.indexRouteResources(split, 1);
		assertEquals(5, split.size());
		split.keySet().retainAll(shared.keySet());
		assertEquals(3, split.size()); // Both tracks and color 8 are unchanged.
		final var unchanged = new HashMap<TrainSignaling.ConflictResource, Integer>();
		island.indexRouteResources(unchanged, 0);
		assertEquals(isolated, unchanged);
	}

	@Test void simpleTrainApproachAndHeadOnAnUnindexedRailAreProtected() {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		approach(sim, 0);
		connect(sim, node(130, 0), node(310, 0));
		SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(310, 350, false));
		((Data) sim).setCurrentMillis(0);
		final var train = schedule(sim, 0, 1000, 130, 350, SidingSignalingPlan.SignalingMode.SIMPLE);
		final var target = Data.tryGet(sim.positionsToRail, node(80, 0), node(90, 0));
		final var edit = colorEdit(target, 7, true);
		assertTrue(canEditColors(sim, edit));
		for (int i = 0; i < 3; i++) SimulatorTestSupport.step(sim, 1000);
		assertTrue(train.headPosition() < 80);
		assertFalse(canEditColors(sim, edit));
		SimulatorTestSupport.step(sim, 1000);
		assertTrue(train.headPosition() > 80 && train.headPosition() < 90);
		assertFalse(applyColors(sim, edit));
	}
}
