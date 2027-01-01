package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class DepartureClearanceTest {
	@TempDir Path temporaryDirectory;

	// Positions on different approaches are comparable only relative to their common entry.
	private record Merge(Simulator simulator, Vehicle straight, Vehicle joining, double joiningEntry, Rail approach) {
		double head() { return readVehicleNumber(straight, "railProgress"); }
		double joiningHeadPastMerge() { return readVehicleNumber(joining, "railProgress") - joiningEntry; }
		boolean doorsOpen() { return straight.getVehicleExtraData().getDoorMultiplier() > 0; }
		TrainSignaling.MovementAuthority authority() { return simulator.trainSignaling.authorityFor(straight); }

		void advance(int steps) throws Exception {
			for (int i = 0; i < steps; i++) tickSimulator(simulator, 50L);
		}
	}

	private static Merge startMerge(Simulator simulator, Vehicle straight, Vehicle joining, int junction, Rail approach) throws ReflectiveOperationException {
		for (Vehicle train : new Vehicle[]{joining, straight}) train.simulate(50, trainPositionFrames(simulator), null);
		final Rail common = Data.tryGet(simulator.positionsToRail, node(junction, 0), node(300, 0));
		final double entry = joining.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == common)
				.findFirst().orElseThrow().getStartDistance();
		return new Merge(simulator, straight, joining, entry, approach);
	}

	private Merge atClosingTime(int signal, boolean platform, long joiningDeparture) throws Exception {
		return atClosingTime(signal, platform, joiningDeparture, signal);
	}

	private Merge atClosingTime(int signal, boolean platform, long joiningDeparture, int junction) throws Exception {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("signal" + signal + "-" + junction), false);
		approach(simulator, 0);
		approach(simulator, 20);
		connect(simulator, node(130, 0), node(140, 0));
		if (platform) place(simulator, SidingPathInputTest.savedRail(140, signal, false));
		else connect(simulator, node(140, 0), node(signal, 0));
		if (junction != signal) connect(simulator, node(signal, 0), node(junction, 0));
		connect(simulator, node(130, 20), node(junction, 0));
		connect(simulator, node(junction, 0), node(300, 0));
		place(simulator, SidingPathInputTest.savedRail(300, 350, false));
		simulator.railNodes.setSignal(new SignalLocation(node(signal, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		((Data) simulator).setCurrentMillis(1000);
		final Vehicle joining = schedule(simulator, 20, joiningDeparture);
		final Vehicle straight = schedule(simulator, 0, 7050);
		final Merge run = startMerge(simulator, straight, joining, junction, Data.tryGet(simulator.positionsToRail, node(140, 0), node(signal, 0)));
		for (int i = 0; i < 500 && readVehicleNumber(straight, "elapsedDwellTime") < 5800; i++) run.advance(1);
		assertTrue(run.doorsOpen());
		assertEquals(130, run.head());
		assertEquals(178, run.authority().requiredDeparturePosition(130));
		assertTrue(run.joiningHeadPastMerge() < 0);
		run.advance(1);
		return run;
	}

	@Test void trainEnteringBeyondTheLockedPlatformCanReduceTheDepartureGap() throws Exception {
		for (int signal : new int[]{180, 185, 186}) {
			final Merge run = atClosingTime(signal, true, 1050);
			assertFalse(run.doorsOpen());
			assertEquals(signal, run.authority().reservedRouteLimit());
			assertTrue(run.approach.isPathProtected());
			run.advance(84);
			assertEquals(0, readVehicleNumber(run.straight, "doorCooldown"));
			assertTrue(run.joiningHeadPastMerge() > 0 && run.joiningHeadPastMerge() < 40);
			assertEquals(signal, run.authority().reservedRouteLimit());
			assertTrue(run.approach.isPathProtected());
			assertFalse(run.doorsOpen());
			// The head needs 178. Other trains must therefore be clear up to 186.
			if (signal == 186) {
				assertTrue(run.straight.isMoving());
			} else {
				assertFalse(run.straight.isMoving());
				assertEquals(130, run.head());
				for (int i = 0; i < 100 && !run.straight.isMoving(); i++) run.advance(1);
				assertTrue(run.straight.isMoving());
				assertTrue(signal + run.joiningHeadPastMerge() - 40 >= 186);
				assertEquals(2, run.authority().grantedThrough());
			}
		}
	}

	@Test void fullSetbackRequiresTheCommonTrackBeforeDoorsClose() throws Exception {
		final Merge run = atClosingTime(180, false, 1050);
		assertTrue(run.doorsOpen());
		assertEquals(130, run.authority().reservedRouteLimit());
		assertFalse(run.approach.isPathProtected());
		run.advance(84);
		assertTrue(run.doorsOpen());
		assertFalse(run.straight.isMoving());
	}

	@Test void aLaterMergeCanReduceTheMovingLimitAfterStart() throws Exception {
		final Merge run = atClosingTime(180, true, 3050);
		assertFalse(run.doorsOpen());
		run.advance(84);
		assertTrue(run.straight.isMoving());
		assertTrue(run.joiningHeadPastMerge() < 0);
		for (int i = 0; i < 100 && run.joiningHeadPastMerge() < 2; i++) run.advance(1);
		assertTrue(run.joiningHeadPastMerge() >= 2 && run.joiningHeadPastMerge() < 40);
		assertEquals(180, run.authority().reservedRouteLimit());
		assertEquals(172, run.straight.getVehicleExtraData().getStoppingPoint(), 1E-6);
	}

	private static void color(Simulator simulator, Position start, Position end, int color) {
		final SignalModification modification = new SignalModification(start, end, false);
		modification.putColorToAdd(color);
		final Rail rail = Data.tryGet(simulator.positionsToRail, start, end);
		rail.applyModification(modification);
	}

	private enum Layout { AT_MERGE, BEFORE_MERGE, AT_MERGE_WITH_APPROACH_GROUP }

	@Test void blockedCommonTrackDoesNotAutomaticallyExcludeTheTwoApproaches() throws Exception {
		for (Layout layout : Layout.values()) {
			final boolean previous = layout == Layout.BEFORE_MERGE;
			final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve(layout.name()), false);
			for (int z : new int[]{0, 20}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(190, z));
				connect(simulator, node(190, z), node(250, 0));
				if (previous) simulator.railNodes.setSignal(new SignalLocation(node(190, z), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			}
			if (!previous) simulator.railNodes.setSignal(new SignalLocation(node(250, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			connect(simulator, node(250, 0), node(300, 0));
			place(simulator, SidingPathInputTest.savedRail(300, 350, false));
			simulator.railNodes.setSignal(new SignalLocation(node(300, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			((Data) simulator).setCurrentMillis(1000);
			final Rail commonTrack = Data.tryGet(simulator.positionsToRail, node(250, 0), node(300, 0));
			color(simulator, node(250, 0), node(300, 0), 5);
			if (layout == Layout.AT_MERGE_WITH_APPROACH_GROUP) {
				for (int z : new int[]{0, 20}) color(simulator, node(190, z), node(250, 0), 6);
			}
			final Vehicle straight = schedule(simulator, 0, 1050);
			final Vehicle joining = schedule(simulator, 20, 1550);
			for (Vehicle train : new Vehicle[]{joining, straight}) train.simulate(50, trainPositionFrames(simulator), null);
			for (int i = 0; i < 620; i++) {
				commonTrack.blockRail(LongArrayList.of(5));
				tickSimulator(simulator, 50L);
			}
			assertFalse(straight.isMoving());
			assertFalse(joining.isMoving());
			assertFalse(commonTrack.isPathProtected());
			assertEquals(previous ? 182 : 242, readVehicleNumber(straight, "railProgress"), 1E-6);
			if (layout == Layout.AT_MERGE_WITH_APPROACH_GROUP) {
				assertEquals(130, readVehicleNumber(joining, "railProgress"));
				assertTrue(joining.getVehicleExtraData().getDoorMultiplier() > 0);
			} else {
				final var a = straight.getHeadPositionAndTiltAngle().position();
				final var b = joining.getHeadPositionAndTiltAngle().position();
				final double headSeparation = Math.hypot(a.x() - b.x(), a.z() - b.z());
				// Centerline clearance, independent of client-specific mesh and overhang.
				assertEquals(previous ? 20 : 0.64, headSeparation, 0.02);
				assertEquals(2, simulator.trainSignaling.authorityFor(joining).grantedThrough());
			}
		}
	}

	@Test void approachSignalDoesNotProtectTheGapBeyondItsOwnRail() throws Exception {
		for (int junction : new int[]{184, 185, 186, 192}) {
			final Merge run = atClosingTime(180, true, 1050, junction);
			assertFalse(run.doorsOpen());
			assertEquals(180, run.authority().reservedRouteLimit());
			run.advance(84);
			assertTrue(run.joiningHeadPastMerge() > 0 && run.joiningHeadPastMerge() < 40);
			assertEquals(180, run.authority().reservedRouteLimit());
			assertEquals(junction >= 186, run.straight.isMoving());
		}
	}

	// The straight train calls at 170..210. Both approaches see the same signal at 210.
	private Merge scheduledStopAtMerge(long departure, boolean protectApproaches) throws ReflectiveOperationException {
		return scheduledStopAtMerge(departure, protectApproaches, 1050);
	}

	private Merge scheduledStopAtMerge(long departure, boolean protectApproaches, long joiningDeparture) throws ReflectiveOperationException {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("stop" + departure + "-" + joiningDeparture + "-" + protectApproaches), false);
		approach(simulator, 0, 210);
		approach(simulator, 20);
		connect(simulator, node(130, 20), node(210, 0));
		connect(simulator, node(210, 0), node(300, 0));
		place(simulator, SidingPathInputTest.savedRail(300, 350, false));
		simulator.railNodes.setSignal(new SignalLocation(node(300, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		color(simulator, node(210, 0), node(300, 0), 5);
		if (protectApproaches) {
			color(simulator, node(170, 0), node(210, 0), 6);
			color(simulator, node(130, 20), node(210, 0), 6);
		}
		((Data) simulator).setCurrentMillis(1000);
		final Vehicle joining = schedule(simulator, 20, joiningDeparture);
		final Vehicle straight = schedule(simulator, 0, departure, 210);
		return startMerge(simulator, straight, joining, 210, Data.tryGet(simulator.positionsToRail, node(170, 0), node(210, 0)));
	}

	@Test void anOccupiedPlatformEndingAtTheSignalDoesNotReserveTheMergeNode() throws Exception {
		final Merge run = scheduledStopAtMerge(4050, false);
		run.advance(340);
		assertTrue(run.doorsOpen());
		final var other = run.simulator.trainSignaling.authorityFor(run.joining);
		assertEquals(2, other.grantedThrough());
		run.advance(140);
		assertTrue(other.grantedThrough() >= 3);
		assertEquals(210, run.head());
		assertTrue(run.doorsOpen());
		assertTrue(run.joiningHeadPastMerge() < 0);
		double closest = Double.POSITIVE_INFINITY;
		for (int i = 0; i < 40; i++) {
			run.advance(1);
			assertEquals(210, run.head());
			assertEquals(210, run.authority().reservedRouteLimit());
			assertTrue(run.doorsOpen());
			final var a = run.straight.getHeadPositionAndTiltAngle().position();
			final var b = run.joining.getHeadPositionAndTiltAngle().position();
			closest = Math.min(closest, Math.hypot(a.x() - b.x(), a.z() - b.z()));
		}
		assertTrue(closest < 1);
		assertTrue(run.joiningHeadPastMerge() > 0 && run.joiningHeadPastMerge() < 40);
		run.advance(220);
		assertFalse(run.doorsOpen());
		assertTrue(run.head() > 210);
	}

	@Test void entryDuringApproachCanShortenTheTargetButCannotMoveTheTrainBack() throws Exception {
		for (int departure : new int[]{15050, 17050}) {
			final Merge run = scheduledStopAtMerge(departure, false);
			run.advance(500);
			assertEquals(210, run.authority().reservedRouteLimit());
			assertTrue(run.joiningHeadPastMerge() > 0 && run.joiningHeadPastMerge() < 40);
			assertFalse(run.doorsOpen());
			if (departure == 15050) {
				assertTrue(run.head() > 202 && run.head() < 210);
				assertFalse(run.straight.isMoving());
				assertEquals(run.head(), run.straight.getVehicleExtraData().getStoppingPoint(), 1E-6);
			} else {
				assertTrue(run.head() < 202);
				assertEquals(202, run.straight.getVehicleExtraData().getStoppingPoint(), 1E-6);
			}
			run.advance(100);
			assertEquals(210, run.head());
			assertTrue(run.doorsOpen());
		}
	}

	@Test void aBlockedExitAllowsWaitingOnBothSidesOfThePlatformMerge() throws Exception {
		final Merge run = scheduledStopAtMerge(1050, false);
		final Rail common = Data.tryGet(run.simulator.positionsToRail, node(210, 0), node(300, 0));
		for (int i = 0; i < 600; i++) {
			common.blockRail(LongArrayList.of(5));
			run.advance(1);
		}
		assertEquals(210, run.head());
		assertTrue(run.doorsOpen());
		assertEquals(-8, run.joiningHeadPastMerge(), 1E-6);
		assertFalse(run.joining.isMoving());
		assertFalse(common.isPathProtected());
	}

	@Test void groupingBothApproachesKeepsTheOtherTrainAtItsOwnPlatform() throws Exception {
		final Merge run = scheduledStopAtMerge(4050, true);
		run.advance(400);
		assertTrue(run.doorsOpen());
		assertEquals(210, run.head());
		for (int i = 0; i < 400 && run.head() < 250; i++) {
			assertEquals(130, readVehicleNumber(run.joining, "railProgress"));
			assertTrue(run.joining.getVehicleExtraData().getDoorMultiplier() > 0);
			run.advance(1);
		}
		assertTrue(run.head() >= 250);
		run.advance(300);
		assertTrue(run.joiningHeadPastMerge() > 0);
	}

	@Test void departingFromTheMergeRequiresTheCommonRailBeforeClosing() throws Exception {
		final Merge run = scheduledStopAtMerge(1050, false, 8050);
		run.advance(340);
		assertTrue(run.doorsOpen());
		assertEquals(210, run.authority().reservedRouteLimit());
		run.advance(100);
		assertFalse(run.doorsOpen());
		assertEquals(210, run.head());
		assertEquals(292, run.authority().reservedRouteLimit());
		final var other = run.simulator.trainSignaling.authorityFor(run.joining);
		// The second train may approach the signal but cannot enter the common rail.
		for (int i = 0; i < 300 && run.head() < 340; i++) {
			assertEquals(2, other.grantedThrough());
			assertTrue(run.joiningHeadPastMerge() < 0);
			run.advance(1);
		}
		assertTrue(run.head() >= 340);
		run.advance(60);
		assertTrue(run.joiningHeadPastMerge() > 0);
	}

	@Test void theLastEightMetersOnAnotherApproachDoNotBlockEitherGrant() throws Exception {
		for (int departure : new int[]{4050, 8550, 9550, 10050}) {
			final Merge run = scheduledStopAtMerge(departure, false);
			final Rail common = Data.tryGet(run.simulator.positionsToRail, node(210, 0), node(300, 0));
			// #2 ends at the merge, #3 contains its first common rail. Vary only the straight train's timetable.
			final int requestedExit = departure == 4050 ? 2 : 3;
			run.advance(210);
			final var other = run.simulator.trainSignaling.authorityFor(run.joining);
			for (int step = 211; step < 500; step++) {
				final double headBefore = run.head();
				final boolean commonWasLocked = common.isPathProtected();
				final long previous = other.grantedThrough();
				run.advance(1);
				if (other.grantedThrough() != requestedExit) continue;
				assertEquals(requestedExit - 1, previous);
				// Both ends of this step are in the last 8 m, independent of siding iteration order.
				assertTrue(headBefore > 202 && run.head() < 210);
				assertTrue(run.straight.isMoving());
				assertEquals(210, run.authority().reservedRouteLimit());
				assertEquals(210, run.straight.getVehicleExtraData().getStoppingPoint(), 1E-6);
				assertFalse(commonWasLocked);
				assertEquals(requestedExit == 3, common.isPathProtected());
				break;
			}
			assertEquals(requestedExit, other.grantedThrough());
			for (int i = 0; i < 260 && run.joiningHeadPastMerge() < 0; i++) run.advance(1);
			assertTrue(run.joiningHeadPastMerge() >= 0);
			assertEquals(210, run.head());
			assertTrue(run.doorsOpen());
		}
	}
}
