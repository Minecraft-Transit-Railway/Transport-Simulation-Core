package org.mtr.core.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class TrainSimulationStateTest {
	@TempDir Path directory;

	// Keep the fixture's real network, replace all train objects through the generated column codecs.
	private static void reload(Simulator simulator, Siding broken, boolean legacy) throws IOException {
		final List<Siding> copies = new ArrayList<>();
		final Set<Depot> depots = new HashSet<>();
		for (final Siding original : simulator.sidings) {
			final Depot depot = original.getArea();
			if (depot == null) continue;
			try (final var tracked = MessagePack.newDefaultBufferPacker();
			     final var path = MessagePack.newDefaultBufferPacker();
			     final var fleet = MessagePack.newDefaultBufferPacker()) {
				original.encodeTracked(tracked);
				original.encodeTrackedDeferred(path);
				original.encodeAlwaysDeferred(fleet);
				final var copy = Siding.decodeSavedEntity(original.getId(), MessagePack.newDefaultUnpacker(tracked.toByteArray()),
						MessagePack.newDefaultUnpacker(path.toByteArray()), MessagePack.newDefaultUnpacker(fleet.toByteArray()), simulator);
				final byte[] plan = legacy ? null : TrainSimulationState.plan(original);
				final byte[] vehicles = legacy ? null : TrainSimulationState.vehicles(original);
				TrainSimulationState.stage(copy, plan, original == broken ? new byte[]{1} : vehicles);
				((SidingCommon) copy).bindArea(depot);
				depots.add(depot);
				depot.savedRails.remove(original);
				depot.savedRails.add(copy);
				copies.add(copy);
			}
		}
		simulator.sidings.forEach(Siding::clearVehicles);
		simulator.sidings.clear();
		simulator.sidingIdMap.clear();
		for (final Siding copy : copies) {
			simulator.sidings.add(copy);
			simulator.sidingIdMap.put(copy.getId(), copy);
		}
		depots.forEach(Depot::init);
		assertFalse(simulator.trainSignaling.hasActiveRuns());
		simulator.sidings.forEach(s -> s.iterateVehicles(v -> fail("Fleet published before validation")));
		TrainSimulationState.restore(simulator);
		trainPositionFrames(simulator).forEach(Map::clear);
		simulator.sidings.forEach(s -> s.initVehiclePositions(trainPositionFrames(simulator).get(1)));
	}

	private static Siding siding(Simulator sim, int z) {
		return sim.sidings.stream().filter(s -> s.containsPos(node(0, z))).findFirst().orElseThrow();
	}

	private static List<Long> longestQueue(Simulator sim) {
		final List<Long> result = new ArrayList<>();
		sim.trainSignaling.forEachQueue(queue -> {
			if (queue.size() > result.size()) {
				result.clear();
				queue.forEach(use -> result.add(use.owner.vehicle().getId()));
			}
			queue.forEach(use -> use.block.lastSectionByResource().forEach((resource, last) -> {
				if (last >= use.firstUnreleasedSection()) {
					assertTrue(resource.isHeld());
					if (queue.size() > 1) assertSame(queue.getLast(), resource.holder());
				}
			}));
		});
		return result;
	}

	@Test void reloadPreservesThePublishedPlanAndCanDiscardOnlyTheBrokenMiddleDepot() throws Exception {
		final var fixture = new RouteBoundaryChangeTest();
		fixture.directory = directory;
		for (boolean drop : new boolean[]{false, true}) {
			final var line = fixture.new Line(false, true, false);
			final var sim = line.simulator;
			for (int i = 0; i < 1029; i++) tickSimulator(sim, 50);
			final var expected = longestQueue(sim);
			assertEquals(List.of(line.first.getId(), line.second.getId(), line.third.getId()), expected);
			for (int z : new int[]{0, 20, 40}) {
				final Siding siding = siding(sim, z);
				siding.getArea().getRealTimeDepartures().add(siding.timetableOffset(0));
				siding.getArea().setUsePathBasedSignaling(false);
			}
			sim.railNodes.clearSignals();
			final var first = sim.trainSignaling.authorityFor(line.first);
			final long grant = first.grantedThrough();
			final double limit = first.reservedRouteLimit();
			if (drop) expected.remove(1);
			reload(sim, drop ? siding(sim, 20) : null, false);
			assertEquals(expected, longestQueue(sim));
			final Vehicle leader = siding(sim, 0).getVehicleById(line.first.getId());
			assertNotNull(leader);
			assertEquals(limit, sim.trainSignaling.authorityFor(leader).reservedRouteLimit(), 1E-7);
			assertEquals(grant, sim.trainSignaling.authorityFor(leader).grantedThrough());
			assertEquals(drop, siding(sim, 20).getVehicleById(line.second.getId()) == null);
			for (int i = 0; i < 100; i++) tickSimulator(sim, 50);
			assertTrue(leader.headPosition() > line.first.headPosition());
			assertTrue(siding(sim, 40).getVehicleById(line.third.getId()).headPosition() > line.third.headPosition());
		}
	}

	@Test void aLoopRestoresThePreviousLapTailAndSubsequentMotion() throws Exception {
		final var fixture = new RepeatingRouteTest();
		fixture.temporaryDirectory = directory;
		final var circuit = fixture.new Circuit(20, 2, 5);
		final var sim = circuit.sim;
		final Vehicle original = circuit.train(20, 1050);
		siding(sim, 20).getArea().getRealTimeDepartures().add(1050);
		for (int i = 0; i < 2500 && original.completedLaps() == 0; i++) tickSimulator(sim, 50);
		assertEquals(1, original.completedLaps());
		final long grant = sim.trainSignaling.authorityFor(original).grantedThrough();
		reload(sim, null, false);
		final Vehicle restored = siding(sim, 20).getVehicleById(original.getId());
		assertNotNull(restored);
		assertEquals(1, restored.completedLaps());
		assertEquals(grant, sim.trainSignaling.authorityFor(restored).grantedThrough());
		final Rail previous = circuit.rail(7);
		assertNotNull(Data.tryGet(trainPositionFrames(sim).get(1), previous.getPosition1(), previous.getPosition2()));
		for (int i = 0; i < 100; i++) tickSimulator(sim, 50);
		assertTrue(restored.headPosition() > original.headPosition());
	}

	@Test void legacySimpleKeepsRunningWhileMissingAuthorityCannotBecomeASimpleTrain() throws Exception {
		final var sim = new Simulator("line", new String[]{"line"}, directory, false);
		final var pbs = new SidingSignalingPlanTest.Line(sim, 0, 80, false, false);
		final var simple = new SidingSignalingPlanTest.Line(sim, 300, 80, false, false);
		sim.railNodes.setSignal(pbs.signal, PathSignalConfiguration.MOVING_BLOCK);
		simple.depot.setUsePathBasedSignaling(false);
		for (final var service : List.of(pbs, simple)) {
			service.findMainRoute();
			service.siding.init();
			service.refresh();
			service.depot.getRealTimeDepartures().add(1050);
			service.siding.startGeneratingDepartures();
			assertTrue(service.siding.addDeparture(1050));
		}
		((Data) sim).setCurrentMillis(0);
		for (int i = 0; i < 60; i++) tickSimulator(sim, 50);
		final List<Vehicle> trains = new ArrayList<>();
		simple.siding.iterateVehicles(trains::add);
		assertTrue(trains.getFirst().getIsOnRoute());
		final var original = trains.getFirst();
		final var controls = original.getVehicleExtraData();
		final double previousTarget = controls.getStoppingPoint();
		controls.setStoppingPoint(31.25);
		new Vehicle(new Vehicle.Fields(original), controls, simple.siding, sim);
		assertEquals(31.25, controls.getStoppingPoint(), "Constructing a vehicle must not change supplied controls");
		controls.setStoppingPoint(previousTarget);
		assertTrue(sim.trainSignaling.hasActiveRuns());
		reload(sim, null, true);
		assertFalse(sim.trainSignaling.hasActiveRuns());
		sim.sidingIdMap.get(pbs.siding.getId()).iterateVehicles(v -> fail("Unprotected PBS train"));
		final Vehicle restored = sim.sidingIdMap.get(simple.siding.getId()).getVehicleById(trains.getFirst().getId());
		assertNotNull(restored);
		for (int i = 0; i < 20; i++) tickSimulator(sim, 50);
		assertTrue(restored.headPosition() > trains.getFirst().headPosition());
	}
}
