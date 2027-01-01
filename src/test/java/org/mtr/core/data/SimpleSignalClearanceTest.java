package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.Rail.BlockReservation.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class SimpleSignalClearanceTest {
	@TempDir Path directory;
	private int sequence;
	private static final int RED = 0xFF0000, ADVANCED_RED = 0xFFFF0000, BLUE = 0x0000FF;

	private Simulator simulator() {
		return new Simulator("line", new String[]{"line"}, directory.resolve("test" + sequence++), false);
	}

	private static Rail track(Simulator simulator, int start, int end, int... colors) {
		final Position from = node(start, 0), to = node(end, 0);
		final Rail rail = Rail.newRail(from, Angle.E, to, Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
				80, 80, false, false, true, false, true, TRAIN);
		final var edit = new SignalModification(from, to, false);
		for (int color : colors) edit.putColorToAdd(color);
		rail.applyModification(edit);
		rail.replace(simulator);
		return rail;
	}

	// Enter braking range of the first color only. Any change to the target comes from its exit probe.
	private static final class ApproachingTrain extends Vehicle {
		ApproachingTrain(VehicleExtraData data, Simulator simulator) {
			super(data, null, TRAIN, simulator);
			simulate(0, null, null);
			startUp(0, 0);
			railProgress = 90;
			speed = 0.01;
		}
	}

	private static double target(Simulator simulator, Rail... rails) throws Exception {
		final var sections = new ObjectArrayList<PathData>();
		double distance = 0;
		for (Rail rail : rails) {
			final double end = distance + rail.railMath.getLength();
			sections.add(new PathData(rail, 0, 0, 0, distance, end, rail.getPosition1(), Angle.E, rail.getPosition2(), Angle.W));
			distance = end;
		}
		final PathData first = sections.removeFirst(), last = sections.removeLast();
		final var data = VehicleExtraData.create(0, 0, 100, fourCarMTrainMini(), ObjectArrayList.of(first), sections, ObjectArrayList.of(last),
				first, false, 0.000004, 0.000004, false, 0, 0);
		final Vehicle train = new ApproachingTrain(data, simulator);
		train.simulate(50, trainPositionFrames(simulator), null);
		return data.getStoppingPoint();
	}

	private static void addBody(Simulator simulator, Rail rail, double tail, int frame) throws Exception {
		final var body = new VehiclePosition();
		body.addSegment(tail, tail + 40, Long.MAX_VALUE);
		final var positions = trainPositionFrames(simulator).get(frame);
		positions.computeIfAbsent(rail.getPosition1(), unused -> new Object2ObjectAVLTreeMap<>()).put(rail.getPosition2(), body);
	}

	@Test void bodyNeedsOneTrainAndTheGapForEitherColorType() throws Exception {
		for (int color : new int[]{RED, ADVANCED_RED}) for (double tail : new double[]{47.999, 48, 48.001}) {
			final var simulator = simulator();
			final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, color), exit = track(simulator, 150, 250);
			simulator.sync();
			addBody(simulator, exit, tail, 0);
			assertEquals(tail < 48 ? 100 : 220, target(simulator, approach, entry, exit), 1E-6);
			assertEquals(tail >= 48, entry.hasSimpleReservation());
		}
	}

	@Test void nextColorNeedsOneTrainAndTheProbeCannotReserveIt() throws Exception {
		for (int color : new int[]{RED, ADVANCED_RED}) for (int offset : new int[]{39, 40, 41}) for (boolean busy : new boolean[]{false, true}) {
			final var simulator = simulator();
			final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, color);
			final Rail exit = track(simulator, 150, 150 + offset), next = track(simulator, 150 + offset, 250, BLUE);
			simulator.sync();
			if (busy) assertFalse(next.isBlocked(Long.MAX_VALUE, PRE_RESERVE));
			final boolean blocked = busy && offset < 40;
			assertEquals(blocked ? 100 : 220, target(simulator, approach, entry, exit, next), 1E-6);
			assertEquals(!blocked, entry.hasSimpleReservation());
			assertEquals(busy, next.hasSimpleReservation());
		}
	}

	@Test void aLockAtFortyCannotHideABodyInsideFortyEight() throws Exception {
		final var simulator = simulator();
		final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, ADVANCED_RED);
		final Rail exit = track(simulator, 150, 190), next = track(simulator, 190, 250, BLUE);
		simulator.sync();
		assertFalse(next.isBlocked(Long.MAX_VALUE, PRE_RESERVE));
		addBody(simulator, next, 7.99, 1);
		assertEquals(100, target(simulator, approach, entry, exit, next), 1E-6);
		assertFalse(entry.hasSimpleReservation());
	}

	@Test void pbsLockOnAnUncoloredRailUsesTheSameThreshold() throws Exception {
		for (int offset : new int[]{39, 40, 41}) {
			final var simulator = simulator();
			final var line = new SidingSignalingPlanTest.Line(simulator, 0, 80, false, false);
			final Rail approach = track(simulator, -150 - offset, -50 - offset), entry = track(simulator, -50 - offset, -offset, RED);
			final Rail exit = track(simulator, -offset, 0);
			simulator.sync();
			simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
			line.siding.setVehicleCars(fourCarMTrainMini());
			line.findMainRoute();
			line.siding.init();
			line.refresh();
			final Vehicle owner = line.spawn();
			assertTrue(simulator.trainSignaling.beginRun(line.siding, owner).tryNextBlock());
			final Rail locked = Data.tryGet(simulator.positionsToRail, node(0, 0), node(80, 0));
			assertTrue(locked.isPathProtected());
			assertEquals(offset < 40 ? 100 : 200 + offset, target(simulator, approach, entry, exit, locked), 1E-6);
			assertEquals(offset >= 40, entry.hasSimpleReservation());
			simulator.trainSignaling.endRun(owner);
		}
	}

	@Test void aColorContinuingToTheEndStillRequiresAndTakesItsOwnLock() throws Exception {
		for (boolean busy : new boolean[]{true, false}) {
			final var simulator = simulator();
			final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, RED), last = track(simulator, 150, 250, RED);
			simulator.sync();
			if (busy) assertFalse(last.isBlocked(Long.MAX_VALUE, PRE_RESERVE));
			assertEquals(busy ? 100 : 220, target(simulator, approach, entry, last), 1E-6);
			assertTrue(last.hasSimpleReservation());
		}
	}

	@Test void adjacentOrdinaryAndAdvancedRedKeepDistinctIdentities() throws Exception {
		final var simulator = simulator();
		final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, RED), last = track(simulator, 150, 250, ADVANCED_RED);
		simulator.sync();
		assertEquals(220, target(simulator, approach, entry, last), 1E-6);
		assertTrue(entry.hasSimpleReservation());
		assertFalse(last.hasSimpleReservation());
	}

	@Test void exactClearanceInOneFrameCannotHideACloserTailInTheOther() throws Exception {
		final var simulator = simulator();
		final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, RED), exit = track(simulator, 150, 250);
		simulator.sync();
		addBody(simulator, exit, 48, 0);
		addBody(simulator, exit, 47, 1);
		assertEquals(100, target(simulator, approach, entry, exit), 1E-6);
		assertFalse(entry.hasSimpleReservation());
	}

	@Test void overlappingColorsUseTheOriginalEntryToFindTheExit() throws Exception {
		final var simulator = simulator();
		final Rail approach = track(simulator, 0, 100), entry = track(simulator, 100, 150, RED);
		final Rail overlap = track(simulator, 150, 170, RED, BLUE), exit = track(simulator, 170, 260, BLUE);
		simulator.sync();
		addBody(simulator, exit, 35, 1);
		assertEquals(100, target(simulator, approach, entry, overlap, exit), 1E-6);
		assertFalse(entry.hasSimpleReservation());
		assertFalse(exit.hasSimpleReservation());
	}
}
