package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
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
		new UpdateDataRequest().addRail(rail).addSignalModification(colorEdit(rail, 7, false)).update(sim);
		assertSame(rail, rail(sim, 0));
		assertTrue(rail.isBlocked(2, Rail.BlockReservation.DO_NOT_RESERVE));
	}

	@Test void simpleTrainApproachAndHeadOnAnUnindexedRailAreProtected() {
		final var sim = new Simulator("line", new String[]{"line"}, world, false);
		approach(sim, 0);
		connect(sim, node(130, 0), node(310, 0));
		SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(310, 350, false));
		((Data) sim).setCurrentMillis(0);
		final var train = schedule(sim, 0, 1000, 130, 350, SidingSignalingPlan.Status.SIMPLE);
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
