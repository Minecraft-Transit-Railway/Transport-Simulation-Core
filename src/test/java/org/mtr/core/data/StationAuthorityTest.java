package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.SidingSignalingPlanTest.Line;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TransportMode.TRAIN;
import static org.mtr.core.data.TrainSimulationTestSupport.readVehicleNumber;
import static org.mtr.core.data.TrainSimulationTestSupport.tickSimulator;
import static org.mtr.core.data.TrainSimulationTestSupport.trainPositionFrames;

/** Compact station boundary cases. TurnbackBranchTest exercises four-car branch transfers. */
final class StationAuthorityTest {
	@TempDir Path temporaryDirectory;
	private int number;

	private static Position node(int x) { return new Position(x, 0, 0); }

	private final class Service {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("run" + number++), false);
		final Line line = new Line(simulator, 0, 80, false, true);
		final ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions;
		final Vehicle train;
		final VehicleExtraData data;
		double obstacleTail = Double.NaN;

		Service(int dwell, int... signals) throws Exception {
			this(dwell, signals, new int[0]);
		}

		Service(int dwell, int[] signals, int[] returnSignals) throws Exception {
			this(dwell, signals, returnSignals, 10);
		}

		Service(int dwell, int[] signals, int[] returnSignals, int length) throws Exception {
			line.depot.setUsePathBasedSignaling(signals.length > 0);
			line.siding.setVehicleCars(ObjectArrayList.of(new VehicleCar("test", length, 2, 100, 0, 0, 0, 0)));
			positions = trainPositionFrames(simulator);
			for (int signal : signals) simulator.railNodes.setSignal(new SignalLocation(node(signal), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			for (int signal : returnSignals) simulator.railNodes.setSignal(new SignalLocation(node(signal), Angle.W), PathSignalConfiguration.EXCLUSIVE);
			line.firstPlatform.setDwellTime(dwell);
			final SignalModification color = new SignalModification(node(140), node(180), false);
			color.putColorToAdd(5);
			rail(140, 180).applyModification(color);
			line.siding.setDelayedVehicleReduceDwellTimePercentage(0);
			line.siding.setEarlyVehicleIncreaseDwellTime(false);
			line.findMainRoute();
			line.siding.init();
			line.refresh();
			line.siding.startGeneratingDepartures();
			assertTrue(line.siding.addDeparture(0));
			train = line.spawn();
			data = train.getVehicleExtraData();
			train.simulate(50, positions, null);
			assertEquals((80 + length) / 2.0, head());
		}

		double head() { return readVehicleNumber(train, "railProgress"); }
		boolean open() { return data.getDoorMultiplier() > 0; }

		void tick(long millis) {
			((Data) simulator).setCurrentMillis(simulator.getCurrentMillis() + millis);
			positions.removeFirst();
			positions.add(new Object2ObjectAVLTreeMap<>());
			for (Rail rail : simulator.rails) rail.tick1(simulator);
			for (Rail rail : simulator.rails) rail.tick2(millis);
			if (!Double.isNaN(obstacleTail)) {
				final VehiclePosition obstacle = new VehiclePosition();
				obstacle.addSegment(obstacleTail - 140, obstacleTail - 130, Long.MAX_VALUE);
				Data.put(positions.getLast(), node(140), node(180), old -> obstacle, Object2ObjectAVLTreeMap::new);
			}
			simulator.trainSignaling.forEachSidingInSimulationOrder(siding -> siding.simulateVehicles(millis, positions));
			assertSame(train, line.siding.getVehicleById(train.getId()));
		}

		void scheduleFirstDeparture() {
			((Data) simulator).setCurrentMillis(1000);
			line.siding.startGeneratingDepartures();
			assertTrue(line.siding.addDeparture(1050));
		}

		void putObstacle(int from, int to, double localTail) {
			final VehiclePosition blocked = new VehiclePosition();
			blocked.addSegment(localTail, localTail + 10, Long.MAX_VALUE);
			Data.put(positions.getLast(), node(from), node(to), old -> blocked, Object2ObjectAVLTreeMap::new);
		}

		TrainSignaling.MovementAuthority authority() {
			return simulator.trainSignaling.authorityFor(train);
		}

		void holdDoors(UUID rider, boolean hold) {
			train.updateRidingEntities(ObjectArrayList.of(new VehicleRidingEntity(rider, 0, 0, 0, 0, false, false, false, false, false, false, hold)));
		}

		void dispatch() {
			assertTrue(train.tryStartUp(0, simulator.getCurrentMillis(), positions));
			assertTrue(train.getIsOnRoute());
		}

		void arrive(long millis) {
			dispatch();
			for (int i = 0; i < 1000 && train.isMoving(); i++) tick(millis);
			assertEquals(130, head());
			assertFalse(train.isMoving());
			assertEquals(0, readVehicleNumber(train, "elapsedDwellTime"));
		}

		void arriveAtTurnback() {
			arrive(50);
			advance(10050);
			for (int i = 0; i < 500 && train.isMoving(); i++) tick(50);
			assertEquals(210, head());
			assertFalse(train.isMoving());
			assertFalse(train.getReversed());
		}

		void advance(int millis) {
			assertEquals(0, millis % 50);
			for (int i = 0; i < millis; i += 50) tick(50);
		}

		Rail rail(int start, int end) {
			return Data.tryGet(simulator.positionsToRail, node(start), node(end));
		}
	}

	@Test
	void stopsApproachRequestsAtPlatformAndHoldsBothExitBlocksThroughClosing() throws Exception {
		final Service s = new Service(10000, 130, 140, 180, 210);
		s.arrive(50);
		assertEquals(1, s.authority().grantedThrough());
		assertFalse(s.rail(130, 140).isPathProtected());
		s.advance(1000);
		assertFalse(s.open());
		s.advance(4800);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		s.tick(50);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		assertEquals(172, s.authority().reservedRouteLimit());
		assertFalse(s.rail(180, 210).isPathProtected());
		for (int i = 0; i < 83; i++) {
			s.tick(50);
			assertEquals(130, s.head());
			assertEquals(2, readVehicleNumber(s.train, "nextStoppingIndexAto"));
			assertTrue(s.rail(130, 140).isPathProtected());
			assertTrue(s.rail(140, 180).isBlocked(71, Rail.BlockReservation.PRE_RESERVE));
			assertFalse(s.rail(140, 180).hasSimpleReservation());
		}
		s.tick(50);
		assertEquals(130 + SidingCommon.ACCELERATION_DEFAULT, s.head());
		assertEquals(0, readVehicleNumber(s.train, "elapsedDwellTime"));
		assertEquals(172, s.data.getStoppingPoint());
		assertEquals(5, readVehicleNumber(s.train, "nextStoppingIndexAto"));
		for (int i = 0; i < 500 && s.train.isMoving(); i++) s.tick(50);
		assertEquals(210, s.head());
		assertFalse(s.rail(130, 140).isPathProtected());
		assertFalse(s.rail(140, 180).hasSimpleReservation());
		assertEquals(4, s.authority().grantedThrough());
	}

	@Test
	void lateConflictInSecondBlockLeavesFirstFreeAndDoorsOpen() throws Exception {
		final Service s = new Service(30000, 130, 140, 180);
		s.arrive(50);
		s.advance(25800);
		assertTrue(s.open());
		for (int i = 0; i < 24; i++) {
			assertFalse(s.rail(140, 180).isBlocked(71, Rail.BlockReservation.PRE_RESERVE));
			s.tick(50);
			assertTrue(s.open());
			assertEquals(1, s.authority().grantedThrough());
			assertFalse(s.rail(130, 140).isPathProtected());
		}
		s.tick(50);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		s.advance(4150);
		assertEquals(130, s.head());
		s.tick(50);
		assertTrue(s.train.isMoving());
	}

	@Test
	void startRechecksRealGapWithoutReopeningOrGivingUpLocks() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(50);
		s.advance(5850);
		assertFalse(s.open());
		s.obstacleTail = 155.999;
		s.advance(4500);
		assertEquals(130, s.head());
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		s.obstacleTail = 156;
		s.tick(50);
		assertFalse(s.train.isMoving(), "previous frame still contains the closer obstacle");
		s.tick(50);
		assertTrue(s.train.isMoving());
		assertEquals(3, s.authority().grantedThrough());
	}

	@Test
	void alreadyHeldExitChecksClearanceWithoutRequestingAnotherBlock() throws Exception {
		final Service s = new Service(10000, 180, 210);
		s.arrive(50);
		assertEquals(172, s.authority().reservedRouteLimit());
		s.obstacleTail = 155.999;
		s.advance(6000);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		s.obstacleTail = 156;
		s.tick(50);
		assertTrue(s.open());
		s.tick(50);
		assertFalse(s.open());
		assertEquals(1, s.authority().grantedThrough());
		assertFalse(s.rail(180, 210).isPathProtected());
	}

	@Test
	void signalTenMetersAfterPlatformStillCapsApproach() throws Exception {
		final Service s = new Service(10000, 140, 180, 210);
		s.arrive(50);
		assertEquals(132, s.authority().reservedRouteLimit());
		assertEquals(1, s.authority().grantedThrough());
		assertFalse(s.rail(140, 180).isPathProtected());
		s.advance(5850);
		assertEquals(2, s.authority().grantedThrough());
		assertFalse(s.open());
	}

	@Test
	void oneSecondTicksRoundUpCloseAndStartIndependently() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(1000);
		for (int i = 0; i < 6; i++) s.tick(1000);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		s.tick(1000);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		for (int i = 0; i < 4; i++) s.tick(1000);
		assertFalse(s.train.isMoving());
		s.tick(1000);
		assertTrue(s.train.isMoving());
	}

	@Test
	void shortStopWithoutDoorCycleNeedsAnAuthorityButNoArtificialDoorDelay() throws Exception {
		final Service s = new Service(2000, 130, 140, 180);
		s.arrive(50);
		s.advance(1000);
		assertFalse(s.open());
		assertFalse(s.rail(140, 180).isBlocked(71, Rail.BlockReservation.PRE_RESERVE));
		s.tick(50);
		assertFalse(s.train.isMoving());
		assertFalse(s.open());
		s.tick(50);
		assertTrue(s.train.isMoving());
		assertEquals(3, s.authority().grantedThrough());
	}

	@Test
	void doorHoldDefersInitialGrant() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(50);
		s.advance(5800);
		final UUID rider = UUID.randomUUID();
		s.holdDoors(rider, true);
		s.advance(500);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		s.holdDoors(rider, false);
		s.tick(50);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		s.holdDoors(rider, true);
		s.advance(4500);
		assertFalse(s.train.isMoving());
		assertEquals(3, s.authority().grantedThrough());
		s.holdDoors(rider, false);
		s.advance(4200);
		assertTrue(s.train.isMoving());
	}

	@Test
	void ordinarySignalWaitDoesNotConsumeAPlatformStopOrOpenDoors() throws Exception {
		final Service s = new Service(10000, 100, 130, 140, 180);
		s.dispatch();
		for (int i = 0; i < 300; i++) {
			s.putObstacle(100, 130, 12);
			s.tick(50);
		}
		assertEquals(92, s.head());
		assertFalse(s.open());
		assertEquals(0, readVehicleNumber(s.train, "elapsedDwellTime"));
		assertEquals(1, s.authority().grantedThrough());
		s.advance(10000);
		assertEquals(130, s.head());
		assertEquals(2, s.authority().grantedThrough());
	}

	@Test
	void regeneratingWhileClosingEndsTheRunAndReleasesItsExit() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(50);
		s.advance(5850);
		final var old = s.authority();
		assertTrue(s.rail(140, 180).isPathProtected());
		s.line.refresh();
		assertNull(s.authority());
		assertFalse(s.rail(140, 180).isPathProtected());
		assertFalse(old.tryDeparture(130, 210, 210));
	}

	@Test
	void noPbsSignalsPreservesLegacyTiming() throws Exception {
		final Service s = new Service(10000);
		s.arrive(50);
		s.advance(5800);
		assertTrue(s.open());
		s.tick(50);
		assertFalse(s.open());
		s.advance(4200);
		assertTrue(s.train.isMoving());
		assertNull(s.authority());
	}

	@Test
	void scheduledDispatchAndAutomaticStopRunThroughTheSimulator() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.scheduleFirstDeparture();
		tickSimulator(s.simulator, 50L);
		assertTrue(s.train.isMoving());
		assertNotNull(s.authority());
		for (int i = 0; i < 500 && s.train.isMoving(); i++) tickSimulator(s.simulator, 50L);
		assertEquals(130, s.head());
		for (int i = 0; i < 116; i++) tickSimulator(s.simulator, 50L);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		tickSimulator(s.simulator, 50L);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		for (int i = 0; i < 84; i++) tickSimulator(s.simulator, 50L);
		assertTrue(s.head() > 130);
	}

	@Test
	void blockedDepotApproachLeavesNoRunAndCanRetry() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.putObstacle(100, 130, 12);
		assertFalse(s.train.tryStartUp(0, s.simulator.getCurrentMillis(), s.positions));
		assertNull(s.authority());
		assertFalse(s.rail(0, 80).isPathProtected());
		assertEquals(45, s.head());
		s.tick(50);
		s.tick(50);
		s.dispatch();
		assertEquals(1, s.authority().grantedThrough());
	}

	@Test
	void dwellAdjustmentMovesOnlyTheDecisionTime() throws Exception {
		for (long offset : new long[]{-60000, 60000}) {
			final Service s = new Service(10000, 130, 140, 180);
			s.line.siding.setDelayedVehicleReduceDwellTimePercentage(100);
			s.line.siding.setEarlyVehicleIncreaseDwellTime(true);
			assertTrue(s.train.tryStartUp(0, s.simulator.getCurrentMillis() + offset, s.positions));
			for (int i = 0; i < 500 && s.train.isMoving(); i++) s.tick(50);
			assertEquals(130, s.head());
			s.advance(4250);
			assertTrue(s.open());
			assertEquals(1, s.authority().grantedThrough());
			if (offset < 0) {
				s.tick(50);
				assertFalse(s.open());
				assertEquals(3, s.authority().grantedThrough());
			} else {
				s.advance(4000);
				assertTrue(s.open());
				assertEquals(1, s.authority().grantedThrough());
			}
		}
	}

	@Test
	void skippedClockDoesNotCreateARouteOrConsumeFutureClosingTime() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(50);
		s.advance(2000);
		s.train.skipSimulationTime(30000);
		assertTrue(s.open());
		assertEquals(1, s.authority().grantedThrough());
		s.tick(50);
		assertFalse(s.open());
		assertEquals(3, s.authority().grantedThrough());
		s.advance(4150);
		assertFalse(s.train.isMoving());
		s.tick(50);
		assertTrue(s.train.isMoving());
	}

	@Test
	void turnbackNeedsTheWholeExitBeforeClosingAndKeepsThePlatformUntilTailClear() throws Exception {
		final Service s = new Service(10000, new int[]{130, 140, 180, 210}, new int[]{210, 180, 140, 130});
		s.arriveAtTurnback();
		final var authority = s.authority();
		final Rail platform = s.rail(180, 210);
		assertFalse(authority.tryNextBlock());
		assertFalse(authority.tryDeparture(210, 385, 385));
		assertEquals(258, authority.requiredTurnbackPosition(6));
		assertFalse(authority.tryTurnback(6, 257.999, 385));
		assertFalse(authority.tryTurnback(6, 385, 257.999));
		s.obstacleTail = 145;
		s.advance(15000);
		assertTrue(s.open());
		assertEquals(4, authority.grantedThrough());
		assertEquals(210, authority.reservedRouteLimit());
		assertTrue(platform.isPathProtected());
		assertFalse(s.rail(140, 180).isPathProtected());
		assertFalse(s.train.getReversed());
		assertEquals(210, s.head());

		s.obstacleTail = Double.NaN;
		s.tick(50);
		assertTrue(s.open());
		s.tick(50);
		assertFalse(s.open());
		assertEquals(6, authority.grantedThrough());
		assertEquals(272, authority.reservedRouteLimit());
		assertEquals(3, authority.activeUseCount());
		assertTrue(s.rail(140, 180).isPathProtected());
		assertFalse(s.rail(130, 140).isPathProtected());
		for (int i = 0; i < 83; i++) {
			s.tick(50);
			assertTrue(platform.isPathProtected());
			assertEquals(210, s.head());
			assertFalse(s.train.getReversed());
		}
		s.tick(50);
		assertEquals(220 + SidingCommon.ACCELERATION_DEFAULT, s.head());
		assertTrue(s.train.getReversed());
		assertTrue(platform.isPathProtected());
		assertEquals(2, authority.activeUseCount());
		assertEquals(272, s.data.getStoppingPoint());
		for (int i = 0; i < 200 && s.head() < 250; i++) {
			assertTrue(platform.isPathProtected());
			s.tick(50);
		}
		assertTrue(s.head() >= 250);
		assertFalse(platform.isPathProtected());
	}

	@Test
	void scheduledDispatchWaitsForTheFirstRouteWithoutHoldingAnyRail() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.scheduleFirstDeparture();
		s.putObstacle(100, 130, 12);
		tickSimulator(s.simulator, 50L);
		assertNull(s.authority());
		assertEquals(45, s.head());
		assertFalse(s.rail(0, 80).isPathProtected());
		tickSimulator(s.simulator, 50L);
		assertTrue(s.train.isMoving());
		assertEquals(1050, s.train.getSidingDepartureTime());
		assertEquals(1, s.authority().grantedThrough());
	}

	@Test
	void newlyClearedPlatformRemainsLockedUntilThePbsPhaseEnds() throws Exception {
		final Service s = new Service(10000, 130, 140, 180);
		s.arrive(50);
		s.advance(10050);
		for (int i = 0; i < 500 && s.head() < 139; i++) s.tick(50);
		assertTrue(s.head() >= 139 && s.head() < 140);
		final Rail platform = s.rail(100, 130);
		assertTrue(platform.isPathProtected());
		s.positions.removeFirst();
		s.positions.add(new Object2ObjectAVLTreeMap<>());
		s.simulator.trainSignaling.forEachSidingInSimulationOrder(siding -> {
			siding.simulateVehicles(1000, s.positions);
			assertTrue(s.head() >= 140);
			assertTrue(platform.isPathProtected());
		});
		assertFalse(platform.isPathProtected());
	}

	@Test
	void sameDispatchWindowDistinguishesNearObstaclesFromAWholeFirstRoute() throws Exception {
		for (boolean pbs : new boolean[]{false, true}) {
			final Service near = new Service(10000, pbs ? new int[]{130, 140, 180} : new int[]{});
			near.scheduleFirstDeparture();
			near.putObstacle(0, 80, 60);
			for (int i = 0; i < 201; i++) tickSimulator(near.simulator, 50L);
			assertEquals(pbs, near.train.getIsOnRoute());
			assertEquals(pbs, near.authority() != null);

			final Service far = new Service(10000, pbs ? new int[]{80, 130, 140, 180} : new int[]{});
			far.scheduleFirstDeparture();
			for (int i = 0; i < 200; i++) {
				far.putObstacle(100, 130, 12);
				tickSimulator(far.simulator, 50L);
			}
			assertTrue(far.train.getIsOnRoute());
			if (pbs) {
				assertEquals(72, far.head(), 1E-6);
				assertEquals(1, far.authority().grantedThrough());
			} else {
				assertNull(far.authority());
			}
			for (int i = 0; i < 200 && far.head() < 130; i++) tickSimulator(far.simulator, 50L);
			assertEquals(130, far.head(), 1E-6);
		}
	}

	@Test
	void accelerationLookaheadRequestsOnlyThroughNextStop() throws Exception {
		final Service s = new Service(10000, 100, 130, 140, 180);
		s.dispatch();
		assertEquals(1, s.authority().grantedThrough());
		assertEquals(92, s.authority().reservedRouteLimit());
		s.tick(50);
		// Initial speed is almost zero. Acceleration over 5 s contributes 50 m.
		assertTrue(s.head() < 46);
		assertEquals(2, s.authority().grantedThrough());
		assertEquals(130, s.data.getStoppingPoint());
		assertFalse(s.rail(130, 140).isPathProtected());
	}

	@Test
	void returnGapIsMeasuredInTheReverseDirectionAndRecheckedBeforeChangingEnds() throws Exception {
		final Service s = new Service(10000, new int[]{130, 140, 180}, new int[]{180, 140});
		s.arriveAtTurnback();
		s.advance(5800);
		assertTrue(s.open());
		s.tick(50);
		assertFalse(s.open());
		assertEquals(6, s.authority().grantedThrough());
		s.advance(4150);
		// The obstacle's east end at x=154.001 is at 265.999 on the way back.
		s.obstacleTail = 144.001;
		s.tick(50);
		assertFalse(s.open());
		assertEquals(210, s.head());
		assertFalse(s.train.getReversed());
		assertTrue(s.rail(180, 210).isPathProtected());
		assertTrue(s.rail(140, 180).isPathProtected());
		assertEquals(3, s.authority().activeUseCount());
		s.obstacleTail = 144;
		s.tick(50);
		assertEquals(210, s.head());
		s.tick(50);
		assertTrue(s.train.getReversed());
		assertEquals(220 + SidingCommon.ACCELERATION_DEFAULT, s.head());
		assertEquals(6, s.authority().grantedThrough());
	}

	@Test
	void returnToDepotReleasesTheRunWithOrWithoutReturnSignals() throws Exception {
		for (int[] west : new int[][]{ {}, {210, 180, 140, 130, 100, 80} }) {
			final Service s = new Service(10000, new int[]{130, 140, 180, 210}, west);
			s.arriveAtTurnback();
			final var authority = s.authority();
			final var routes = s.line.siding.getSignalingPlan().routes();
			assertNull(routes.endingAt(4).ordinaryPair());
			assertEquals(west.length == 0, routes.endingAt(5).endpoints().virtualEntrance());
			s.advance(10050);
			assertTrue(s.train.getReversed());
			assertTrue(s.train.isMoving());
			assertEquals(west.length == 0 ? 5 : 6, authority.grantedThrough());
			assertEquals(west.length == 0, s.rail(0, 80).isPathProtected());
			for (int i = 0; i < 600 && s.train.getIsOnRoute(); i++) s.tick(50);
			assertFalse(s.train.getIsOnRoute());
			assertEquals(45, s.head());
			assertFalse(s.train.getReversed());
			assertNull(s.authority());
			assertEquals(0, authority.activeUseCount());
			assertTrue(s.simulator.rails.stream().noneMatch(Rail::isPathProtected));
			s.dispatch();
			assertNotSame(authority, s.authority());
			assertTrue(s.rail(0, 80).isPathProtected());
		}
	}

	@Test
	void turnbackTransfersBothRailsUnderTheTrainAndDoesNotLoseTheColor() throws Exception {
		final Service s = new Service(10000, new int[]{130, 140, 180, 210}, new int[]{210, 180, 140, 130}, 34);
		s.arriveAtTurnback();
		final Rail approach = s.rail(140, 180);
		final Rail platform = s.rail(180, 210);
		assertTrue(approach.isPathProtected());
		assertTrue(platform.isPathProtected());
		assertEquals(2, s.authority().activeUseCount());
		assertEquals(282, s.authority().requiredTurnbackPosition(6));
		s.advance(5850);
		assertFalse(s.open());
		assertEquals(7, s.authority().grantedThrough());
		assertEquals(282, s.authority().reservedRouteLimit());
		assertTrue(approach.isBlocked(71, Rail.BlockReservation.PRE_RESERVE));
		assertFalse(approach.hasSimpleReservation());
		s.advance(4200);
		assertTrue(s.train.getReversed());
		assertEquals(244 + SidingCommon.ACCELERATION_DEFAULT, s.head());
		assertTrue(approach.isPathProtected());
		assertTrue(platform.isPathProtected());
		assertEquals(3, s.authority().activeUseCount());
		for (int i = 0; i < 300 && s.head() < 274; i++) s.tick(50);
		assertFalse(platform.isPathProtected());
		assertTrue(approach.isPathProtected());
		for (int i = 0; i < 300 && s.head() < 314; i++) s.tick(50);
		assertFalse(approach.isPathProtected());
	}

	@Test
	void scheduledRoundTripPreservesTheBodyAndReturnsToTheDepotAtBothStepSizes() throws Exception {
		for (long step : new long[]{50, 1000}) {
			final Service s = new Service(10000, new int[]{130, 140, 180}, new int[]{180, 140, 130});
			s.scheduleFirstDeparture();
			tickSimulator(s.simulator, step);
			assertTrue(s.train.isMoving());
			boolean opened = false, closed = false, reversed = false;
			for (long elapsed = 0; elapsed < 90000 && s.train.getIsOnRoute(); elapsed += step) {
				tickSimulator(s.simulator, step);
				if (s.head() == 210) {
					assertFalse(s.train.getReversed());
					if (s.open()) opened = true;
					else if (opened) {
						closed = true;
						assertEquals(6, s.authority().grantedThrough());
					}
				}
				if (s.train.getReversed() && !reversed) {
					assertTrue(closed);
					assertEquals(220 + SidingCommon.ACCELERATION_DEFAULT, s.head());
					reversed = true;
				}
				if (s.head() == 210 || s.head() == 220 + SidingCommon.ACCELERATION_DEFAULT) {
					assertTrue(s.rail(180, 210).isPathProtected());
					final VehiclePosition body = Data.tryGet(s.positions.getLast(), node(180), node(210));
					assertNotNull(body);
					assertTrue(body.getClosestOverlap(20.1, 29.9, false, Long.MAX_VALUE) >= 0);
					assertEquals(-1, body.getClosestOverlap(0, 19.9, false, Long.MAX_VALUE));
				}
			}
			assertTrue(reversed);
			assertFalse(s.train.getIsOnRoute());
			assertEquals(45, s.head());
			assertNull(s.authority());
			assertTrue(s.simulator.rails.stream().noneMatch(Rail::isPathProtected));
		}
	}

	@Test
	void regenerationDuringTurnbackClosingReleasesBothDirections() throws Exception {
		final Service s = new Service(10000, new int[]{130, 140, 180}, new int[]{180, 140});
		s.arriveAtTurnback();
		s.advance(5850);
		final var old = s.authority();
		assertEquals(3, old.activeUseCount());
		assertFalse(s.train.getReversed());
		s.line.refresh();
		assertNull(s.authority());
		assertEquals(0, old.activeUseCount());
		assertFalse(old.tryTurnback(6, 385, 385));
		assertTrue(s.simulator.rails.stream().noneMatch(Rail::isPathProtected));
	}
}
