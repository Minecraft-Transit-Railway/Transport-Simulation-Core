package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TransportMode.TRAIN;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class ApproachProtectionTest {
	@TempDir Path temporaryDirectory;
	private int trialNumber;

	private static Position node(int x) { return new Position(x, 0, 0); }

	private final class Junction {
		final Simulator simulator = new Simulator("train", new String[]{"train"}, temporaryDirectory.resolve("map" + trialNumber++), false);
		final ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions;
		final Siding simple, pbs;
		final Vehicle train, routeTrain;
		final TrainSignaling.MovementAuthority authority;
		final Rail throat, beyond, conflict;
		int step;
		boolean granted;
		int callbacks;
		int obstacleStart = 28;
		double parkedTail = Double.NaN;

		Junction(boolean pbsFirst, double head, double speed, double acceleration, double deceleration, boolean remoteColor) throws Exception {
			positions = trainPositionFrames(simulator);
			final Rail approach = track(node(0), Angle.E, node(100), Angle.W, true);
			throat = track(node(100), Angle.E, node(102), Angle.W, false);
			beyond = track(node(102), Angle.E, node(200), Angle.W, false);
			final Rail arrival = track(node(200), Angle.E, node(300), Angle.W, true);
			final Rail branch = track(new Position(50, 0, 50), Angle.N, node(100), Angle.W, true);
			conflict = remoteColor ? track(node(100), Angle.E, new Position(150, 0, 50), Angle.N, false) : throat;
			final Rail branchExit = remoteColor ? track(new Position(150, 0, 50), Angle.S, new Position(150, 0, 150), Angle.N, false) : beyond;
			final Rail branchArrival = remoteColor ? track(new Position(150, 0, 150), Angle.S, new Position(150, 0, 250), Angle.N, true) : arrival;
			if (remoteColor) {
				for (Rail rail : List.of(throat, conflict)) {
					final var modification = new SignalModification(rail.getPosition1(), rail.getPosition2(), false);
					modification.putColorToAdd(3);
					rail.applyModification(modification);
				}
			}
			simulator.sync();
			simple = line(10, approach, throat, beyond, arrival, head, speed, acceleration, deceleration);
			assertEquals(SidingSignalingPlan.SignalingMode.SIMPLE, simple.getSignalingPlan().mode());
			train = simple.getVehicleById(11);
			assertNotNull(train);
			assertEquals(head, head(), 1E-6);
			// Fields restores an already moving train. Use the normal startUp multiplier for an on-time train.
			final var adjustment = Vehicle.class.getDeclaredField("deviationSpeedAdjustment");
			adjustment.setAccessible(true);
			adjustment.setDouble(train, 1);
			assertEquals(80, train.getVehicleExtraData().immutablePath.getFirst().getSpeedLimitKilometersPerHour());
			train.initVehiclePositions(positions.getLast());
			simulator.railNodes.setSignal(new SignalLocation(node(100), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			simulator.railNodes.setSignal(new SignalLocation(conflict.getPosition2(), remoteColor ? Angle.S : Angle.E), PathSignalConfiguration.EXCLUSIVE);
			pbs = line(20, branch, conflict, branchExit, branchArrival, 0, 0, 0.000004, 0.000004);
			pbs.simulateVehicles(50, null);
			final ObjectArrayList<Vehicle> vehicles = new ObjectArrayList<>();
			pbs.iterateVehicles(vehicles::add);
			routeTrain = vehicles.getFirst();
			authority = simulator.trainSignaling.beginRun(pbs, routeTrain);
			assertTrue(authority.tryNextBlock());
			assertFalse(conflict.isPathProtected());
			simulator.sidings.add(pbsFirst ? pbs : simple);
			simulator.sidings.add(pbsFirst ? simple : pbs);
			assertSame(pbsFirst ? pbs : simple, simulator.sidings.iterator().next());
		}

		Rail track(Position from, Angle start, Position to, Angle end, boolean depot) {
			final Rail rail = Rail.newRail(from, start, to, end, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					80, 80, false, depot, true, false, true, TRAIN);
			assertTrue(rail.isValid());
			rail.replace(simulator);
			return rail;
		}

		PathData path(Rail rail) {
			return new PathData(rail, 0, 0, 0, rail.getPosition1(), rail.getPosition2());
		}

		Siding line(int id, Rail entry, Rail middle, Rail after, Rail end, double head, double speed, double acceleration, double deceleration) {
			final Siding.Fields fields = new Siding.Fields();
			fields.id = id;
			fields.position1 = entry.getPosition1();
			fields.position2 = entry.getPosition2();
			fields.transportMode = TRAIN;
			fields.railLength = entry.railMath.getLength();
			fields.maxVehicles = head == 0 ? 1 : 0;
			fields.acceleration = acceleration;
			fields.deceleration = deceleration;
			fields.pathSidingToMainRoute.add(path(entry));
			fields.pathMainRouteToSiding.add(path(end));
			fields.vehicleCars.add(new VehicleCar("mixed", 10, 2, 100, 0, 0, 0, 0));
			if (head > 0) {
				final Vehicle.Fields moving = new Vehicle.Fields();
				moving.id = id + 1;
				moving.transportMode = TRAIN;
				moving.railProgress = head;
				moving.speed = speed;
				moving.nextStoppingIndexAto = moving.nextStoppingIndexManual = 3;
				fields.vehicles.add(moving);
			}
			final Siding siding = new Siding(fields, simulator);
			final Depot.Fields depotFields = new Depot.Fields();
			depotFields.id = id + 2;
			depotFields.transportMode = TRAIN;
			depotFields.useRealTime = true;
			depotFields.usePathBasedSignaling = id == 20;
			final Depot depot = new Depot(depotFields, simulator);
			depot.getPath().add(path(middle));
			depot.getPath().add(path(after));
			depot.writePathCache();
			((SidingCommon) siding).bindArea(depot);
			siding.writePathCache();
			siding.init();
			return siding;
		}

		double head() { return readVehicleNumber(train, "railProgress"); }
		double speed() { return readVehicleNumber(train, "speed"); }

		void tick(long millis, boolean request, boolean obstacle) {
			step++;
			((Data) simulator).setCurrentMillis(simulator.getCurrentMillis() + millis);
			positions.removeFirst();
			positions.add(new Object2ObjectAVLTreeMap<>());
			for (Rail rail : simulator.rails) rail.tick1(simulator);
			for (Rail rail : simulator.rails) rail.tick2(millis);
			if (obstacle) insertObstacle();
			if (!Double.isNaN(parkedTail)) {
				// Fixed physical occupancy on and beyond the locked entrance, in real TSC rail coordinates.
				if (parkedTail < 102) {
					final VehiclePosition atEntrance = new VehiclePosition();
					atEntrance.addSegment(parkedTail - 100, 2, routeTrain.getId());
					Data.put(positions.getLast(), node(100), node(102), old -> atEntrance, Object2ObjectAVLTreeMap::new);
				}
				final VehiclePosition front = new VehiclePosition();
				front.addSegment(Math.max(0, parkedTail - 102), parkedTail + 10 - 102, conflict == throat ? routeTrain.getId() : Long.MAX_VALUE);
				Data.put(positions.getLast(), node(102), node(200), old -> front, Object2ObjectAVLTreeMap::new);
			}
			final Consumer<Siding> interaction = siding -> {
				callbacks++;
				if (siding == simple) {
					siding.simulateVehicles(millis, positions);
				} else if (request && !granted) {
					granted = authority.tryNextBlock();
				}
			};
			simulator.trainSignaling.forEachSidingInSimulationOrder(interaction);
			assertEquals(2 * step, callbacks);
			assertSame(train, simple.getVehicleById(11));
		}

		boolean recorded() {
			return positions.stream().anyMatch(frame -> Data.tryGet(frame, node(100), node(102)) != null);
		}

		void insertObstacle() {
			final VehiclePosition ahead = new VehiclePosition();
			ahead.addSegment(obstacleStart, obstacleStart + 10, Long.MAX_VALUE);
			Data.put(positions.getLast(), node(102), node(200), old -> ahead, Object2ObjectAVLTreeMap::new);
		}
	}

	@Test
	void approachingDuringCooldownBlocksUntilTailClearsInEitherOrder() throws Exception {
		for (boolean first : new boolean[]{false, true}) {
			final Junction j = new Junction(first, 90, .018, .000004, .000004, false);
			j.tick(50, false, true);
			assertEquals(122, j.train.getVehicleExtraData().getStoppingPoint(), 1E-6);
			assertEquals(950, readVehicleNumber(j.train, "stoppingCooldown"));
			j.tick(50, true, false);
			assertFalse(j.recorded());
			assertFalse(j.granted);
			assertEquals(1, j.authority.grantedThrough());
			for (int i = 0; i < 12; i++) j.tick(50, true, false);
			assertEquals(101.272376, j.head(), 1E-5);
			assertEquals(300, readVehicleNumber(j.train, "stoppingCooldown"));
			assertFalse(j.granted);
			assertFalse(j.conflict.isPathProtected());
			for (int i = 0; i < 60 && !j.granted; i++) {
				final double previousTail = j.head() - 10;
				j.tick(50, true, false);
				if (previousTail < 102) assertFalse(j.granted);
			}
			assertTrue(j.granted);
			assertEquals(2, j.authority.grantedThrough());
		}
	}

	@Test
	void shortRailEntirelyTraversedBlocksOnlyThisStep() throws Exception {
		for (boolean first : new boolean[]{false, true}) {
			final Junction j = new Junction(first, 91, .018, .000004, .000004, false);
			j.tick(1000, true, false);
			assertEquals(113, j.head(), 1E-6);
			assertFalse(j.recorded());
			assertFalse(j.granted);
			assertFalse(j.throat.hasSimpleReservation());
			j.tick(50, true, false);
			assertTrue(j.granted);
		}
	}

	@Test
	void stalePathIndexCannotHideTheTailOrItsExitStep() throws Exception {
		for (boolean first : new boolean[]{false, true}) {
			final Junction j = new Junction(first, 89, .010, .000020, .000020, false);
			j.tick(1000, true, false);
			assertEquals(111.222222, j.head(), 1E-5);
			assertFalse(j.recorded());
			assertFalse(j.granted);
			j.tick(50, true, false);
			assertTrue(j.head() - 10 > 102);
			assertFalse(j.granted);
			j.tick(50, true, false);
			assertTrue(j.granted);
		}
	}

	@Test
	void distantApproachAllowsNewRouteAndThenWaits() throws Exception {
		for (boolean first : new boolean[]{false, true}) {
			final Junction j = new Junction(first, 73, .004, .000004, .000004, false);
			j.tick(50, true, false);
			assertTrue(j.granted);
			assertTrue(j.throat.isPathProtected());
			for (int i = 0; i < 150; i++) {
				j.tick(50, false, false);
				assertTrue(j.head() <= 100);
			}
			assertEquals(100, j.head(), 1E-6);
			assertEquals(0, j.speed());
		}
	}

	@Test
	void earlierRouteSurvivesStepLongerThanLegacyScan() throws Exception {
		for (boolean first : new boolean[]{false, true}) {
			final Junction j = new Junction(first, 89, .010, .000020, .000020, false);
			assertTrue(j.authority.tryNextBlock());
			j.tick(1000, false, false);
			assertEquals(100, j.head(), 1E-6);
			assertEquals(0, j.speed());
			j.tick(50, false, false);
			assertEquals(100, j.head(), 1E-6);
			assertTrue(j.conflict.isPathProtected());
		}
	}

	@Test
	void alreadyGrantedRouteOverridesAnOlderCachedTarget() throws Exception {
		// Force an inconsistent initial handover. This isolates the reverse check from new-grant arbitration.
		final Junction j = new Junction(true, 90, .018, .000004, .000004, false);
		j.insertObstacle();
		j.simple.simulateVehicles(50, j.positions);
		assertEquals(950, readVehicleNumber(j.train, "stoppingCooldown"));
		assertEquals(122, j.train.getVehicleExtraData().getStoppingPoint(), 1E-6);
		assertTrue(j.authority.tryNextBlock());
		j.tick(50, false, false);
		assertEquals(100, j.train.getVehicleExtraData().getStoppingPoint(), 1E-6);
		for (int i = 0; i < 40; i++) {
			j.tick(50, false, false);
			assertTrue(j.head() <= 100);
		}
		assertTrue(j.throat.isPathProtected());
	}

	@Test
	void differentRailInSameColorGroupBlocksWithoutLegacyReservation() throws Exception {
		final Junction j = new Junction(true, 89, .010, .000020, .000020, true);
		assertNotSame(j.throat, j.conflict);
		j.tick(1000, true, false);
		assertFalse(j.throat.hasSimpleReservation());
		assertFalse(j.conflict.hasSimpleReservation());
		assertFalse(j.recorded());
		assertFalse(j.granted);
		j.tick(50, true, false);
		assertFalse(j.granted);
		j.tick(50, true, false);
		assertTrue(j.granted);
	}

	@Test
	void earlierColorProtectionOnDifferentRailStopsSimpleTrain() throws Exception {
		final Junction j = new Junction(false, 89, .010, .000020, .000020, true);
		assertTrue(j.authority.tryNextBlock());
		assertTrue(j.throat.isPathProtected());
		j.tick(1000, false, false);
		assertEquals(100, j.head(), 1E-6);
		assertEquals(0, j.speed());
	}

	@Test
	void realSimulatorTickPublishesAndExpiresSweptProtection() throws Exception {
		final Junction j = new Junction(true, 91, .018, .000004, .000004, false);
		tickSimulator(j.simulator, 1000L);
		assertEquals(113, j.head(), 1E-6);
		assertFalse(j.authority.tryNextBlock());
		tickSimulator(j.simulator, 50L);
		assertTrue(j.head() > 113);
		assertTrue(j.authority.tryNextBlock());
	}

	@Test
	void brakeReachTouchingTheEntranceAndCrossingItDiffer() throws Exception {
		for (double offset : new double[]{-.0001, 0, .0001}) {
			final Junction j = new Junction(true, 90 + offset, .007, .000004, .000004, false);
			j.tick(250, true, false);
			assertEquals(92 + offset, j.head(), 1E-6);
			assertEquals(.008, j.speed(), 1E-9);
			assertEquals(offset <= 0, j.granted, "offset=" + offset);
			if (j.granted) {
				for (int i = 0; i < 8; i++) {
					j.tick(250, false, false);
					assertTrue(j.head() <= 100);
				}
			}
		}
	}

	@Test
	void previouslyPublishedPlanStillAppliesBeforeFirstPbsRun() throws Exception {
		final Junction j = new Junction(false, 91, .018, .000004, .000004, false);
		j.simulator.trainSignaling.endRun(j.routeTrain);
		j.simulator.railNodes.clearSignals();
		j.tick(1000, false, false);
		assertFalse(j.recorded());
		final var newRun = j.simulator.trainSignaling.beginRun(j.pbs, j.routeTrain);
		assertTrue(newRun.tryNextBlock());
		assertFalse(newRun.tryNextBlock());
		j.tick(50, false, false);
		assertTrue(newRun.tryNextBlock());
	}

	@Test
	void closerCachedStopBoundsApproachAndCannotLaterBypassGrant() throws Exception {
		final Junction j = new Junction(true, 86, .011, .000004, .000004, false);
		j.obstacleStart = 5;
		j.tick(50, true, true);
		assertEquals(99, j.train.getVehicleExtraData().getStoppingPoint(), 1E-6);
		assertTrue(j.head() + .5 * j.speed() * j.speed() / .000004 > 100);
		assertTrue(j.granted);
		for (int i = 0; i < 80; i++) {
			j.tick(50, false, false);
			assertTrue(j.head() <= 100);
		}
		assertEquals(100, j.head(), 1E-6);
	}

	@Test
	void occupiedEntryRequiresMoreClearanceThanEmptyEntry() throws Exception {
		for (long millis : new long[]{50, 1000}) {
			for (double tail : new double[]{100, 101}) {
				final Junction j = new Junction(true, 73, .004, .000004, .000004, false);
				assertTrue(j.authority.tryNextBlock());
				assertTrue(j.authority.tryNextBlock());
				j.parkedTail = tail;
				j.authority.reportHeadPosition(j.routeTrain.getVehicleExtraData().immutablePath.getFirst().getEndDistance() + (tail - 100 + 10));
				assertTrue(j.throat.isPathProtected());
				for (int i = 0; i < 8000 / millis; i++) {
					j.tick(millis, false, false);
					assertTrue(j.head() <= tail - 8, () -> "step=" + millis + " tail=" + tail + " head=" + j.head());
				}
				assertEquals(tail - 8, j.head(), 1E-6);
				assertEquals(0, j.speed());
			}
		}
	}

	@Test
	void checkBeyondAShortProtectedRailForAnotherTrainsTail() throws Exception {
		final Junction j = new Junction(true, 73, .004, .000004, .000004, true);
		assertTrue(j.authority.tryNextBlock());
		assertTrue(j.throat.isPathProtected());
		j.parkedTail = 104;
		for (int i = 0; i < 160; i++) {
			j.tick(50, false, false);
			assertTrue(j.head() <= 96);
		}
		assertEquals(96, j.head(), 1E-6);
	}

	@Test void editWhileApproachingDuringCooldown() throws Exception {
		for (boolean first : new boolean[]{true, false}) {
			final var j = new Junction(first, 90, .018, .000004, .000004, false);
			j.tick(50, false, true);
			final var edit = colorEdit(j.throat, 7, true);
			assertFalse(j.recorded());
			assertEquals(950, readVehicleNumber(j.train, "stoppingCooldown"));
			assertFalse(applyColors(j.simulator, edit));
			assertFalse(j.throat.hasSignalColors());
			for (int i = 0; i < 70 && j.head() < 112; i++) {
				assertFalse(canEditColors(j.simulator, edit));
				j.tick(50, false, false);
			}
			for (int i = 0; i < 6; i++) j.tick(50, false, false);
			assertTrue(applyColors(j.simulator, edit));
		}
	}

	@Test void editAtBrakingLimit() throws Exception {
		for (double offset : new double[]{-.0001, 0, .0001}) {
			final var j = new Junction(true, 90 + offset, .007, .000004, .000004, false);
			j.tick(250, false, false);
			assertEquals(offset <= 0, canEditColors(j.simulator, colorEdit(j.throat, 7, true)));
		}
	}
}
