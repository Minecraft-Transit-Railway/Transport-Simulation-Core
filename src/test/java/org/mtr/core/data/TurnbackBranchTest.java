package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.SidingSignalingPlanTest.Line;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class TurnbackBranchTest {
	@TempDir Path temporaryDirectory;
	private int number;

	private static Position node(int x) { return new Position(x, 0, 0); }

	// Reverse east of the junction, call at the branch station, change ends there
	// and reverse once more on the way to the depot.
	private Branch branch(int pocketLength, Position... intermediateNodes) {
		return new Branch(temporaryDirectory.resolve("run" + number++), false, pocketLength, intermediateNodes);
	}

	static final class Branch {
		final Simulator simulator;
		final Line line;
		final boolean reverseAtPlatform;
		final Position junction;
		final Position station = new Position(155, 0, 20);
		final Position end = new Position(125, 0, 20);
		final int turn;
		final Platform destination;
		Vehicle train;

		Branch(Path world, boolean reverseAtPlatform, int pocketLength, Position... intermediateNodes) {
			simulator = new Simulator("line", new String[]{"line"}, world, false);
			line = new Line(simulator, 0, 80, false, true);
			this.reverseAtPlatform = reverseAtPlatform;
			junction = node(reverseAtPlatform ? 180 : 210);
			turn = reverseAtPlatform ? 210 : 210 + pocketLength;
			line.siding.setVehicleCars(fourCarMTrainMini());
			line.siding.setDelayedVehicleReduceDwellTimePercentage(0);
			line.siding.setEarlyVehicleIncreaseDwellTime(false);
			place(simulator, Rail.newTurnBackRail(node(210), Angle.E, node(210 + pocketLength), Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
			Position from = junction;
			for (Position to : intermediateNodes) {
				connect(from, to);
				from = to;
			}
			connect(from, station);
			place(simulator, Rail.newPlatformRail(station, Angle.W, end, Angle.E, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
			destination = simulator.platforms.stream().filter(platform -> platform.containsPos(end)).findFirst().orElseThrow();
			destination.setDwellTime(10000);
		}

		void connect(Position from, Position to) {
			place(simulator, Rail.newRail(from, Angle.W, to, Angle.E, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					80, 80, false, false, true, false, true, TRAIN));
		}

		Rail rail(Position from, Position to) {
			return Data.tryGet(simulator.positionsToRail, from, to);
		}

		void color(Position from, Position to) {
			final SignalModification modification = new SignalModification(from, to, false);
			modification.putColorToAdd(5);
			rail(from, to).applyModification(modification);
		}

		void installSignals(Position... returnSignals) {
			simulator.railNodes.setSignal(new SignalLocation(node(130), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			simulator.railNodes.setSignal(new SignalLocation(junction, Angle.E), PathSignalConfiguration.EXCLUSIVE);
			simulator.railNodes.setSignal(new SignalLocation(junction, Angle.W), PathSignalConfiguration.EXCLUSIVE);
			for (Position position : returnSignals) simulator.railNodes.setSignal(new SignalLocation(position, Angle.W), PathSignalConfiguration.EXCLUSIVE);
		}

		double head() { return readVehicleNumber(train, "railProgress"); }
		TrainSignaling.MovementAuthority authority() { return simulator.trainSignaling.authorityFor(train); }
		PathData section(int index) { return train.getVehicleExtraData().immutablePath.get(index); }

		VehiclePosition body(int index) throws Exception {
			final PathData section = section(index);
			return Data.tryGet(trainPositionFrames(simulator).getLast(), section.getOrderedPosition1(), section.getOrderedPosition2());
		}

		void obstruct(int index, double fromStart) throws Exception {
			final PathData section = section(index);
			final double local = section.reversePositions ? section.getEndDistance() - section.getStartDistance() - fromStart - 1 : fromStart;
			final VehiclePosition obstacle = new VehiclePosition();
			obstacle.addSegment(local, local + 1, Long.MAX_VALUE);
			Data.put(trainPositionFrames(simulator).getLast(), section.getOrderedPosition1(), section.getOrderedPosition2(), old -> obstacle, Object2ObjectAVLTreeMap::new);
		}

		SidingSignalingPlan generatePlan() {
			if (reverseAtPlatform) line.findMainRoute(line.lastPlatform, destination);
			else line.findMainRoute(destination);
			line.siding.init();
			final SidingSignalingPlan plan = line.refresh(destination);
			line.siding.startGeneratingDepartures();
			((Data) simulator).setCurrentMillis(1000);
			return plan;
		}

		void arrive(long step) throws Exception {
			final var plan = generatePlan();
			assertTrue(line.siding.addDeparture(1050));
			train = line.spawn();
			train.simulate(50, trainPositionFrames(simulator), null);
			assertEquals(4, train.getVehicleExtraData().immutableVehicleCars.size());
			assertEquals(40, train.getVehicleExtraData().getTotalVehicleLength());
			final int incoming = reverseAtPlatform ? 5 : 6;
			assertEquals(reverseAtPlatform ? 10000 : 1, section(incoming).getDwellTime());
			assertTrue(plan.vehiclePath().isSupportedTurnback(incoming + 1));
			tickSimulator(simulator, step);
			assertTrue(train.isMoving());
			for (int i = 0; i < 1000 && head() < turn; i++) tickSimulator(simulator, step);
			assertEquals(turn, head());
			assertFalse(train.isMoving());
			assertFalse(train.getReversed());
			assertTrue(train.getVehicleExtraData().getDoorMultiplier() < 0);
			assertNotNull(body(incoming));
		}

		void finishRoundTrip(long step) throws Exception {
			final var authority = authority();
			int reversals = 1;
			boolean reversed = true;
			for (int i = 0; i < 2200 && train.getIsOnRoute(); i++) {
				tickSimulator(simulator, step);
				if (train.getIsOnRoute() && train.getReversed() != reversed) {
					reversals++;
					reversed = train.getReversed();
				}
			}
			assertEquals(3, reversals);
			assertFalse(train.getIsOnRoute());
			assertEquals(0, authority.activeUseCount());
			assertTrue(simulator.rails.stream().noneMatch(Rail::isPathProtected));
		}
	}

	@Test void fourCarsChangeEndsAndReachTheDepotAcrossBothLengthBoundaries() throws Exception {
		for (long step : new long[]{50, 1000}) {
			for (int length : new int[]{4, 39, 40, 48, 49}) {
				final Branch b = branch(length);
				b.installSignals();
				b.arrive(step);
				final Rail exit = b.rail(b.junction, b.station);
				assertFalse(exit.isPathProtected());
				tickSimulator(b.simulator, step);
				assertEquals(b.turn + 40 + SidingCommon.ACCELERATION_DEFAULT, b.head());
				assertTrue(b.train.getReversed());
				// At length 48 the 8 m setback leaves no room for startUp's first increment.
				assertEquals(length <= 48, exit.isPathProtected());
				assertEquals(length <= 48 ? 5 : 4, b.authority().grantedThrough());
				b.finishRoundTrip(step);
			}
		}
	}

	@Test void shortTurnbackMatchesLegacyPlacementAndPublishesTheNewBodyImmediately() throws Exception {
		for (boolean pbs : new boolean[]{false, true}) {
			final Branch b = branch(4);
			b.line.depot.setUsePathBasedSignaling(pbs);
			if (pbs) b.installSignals();
			b.arrive(50);
			assertNotNull(b.body(4));
			assertNotNull(b.body(5));
			assertNull(b.body(8));
			tickSimulator(b.simulator, 50);
			assertTrue(b.train.getReversed());
			assertEquals(254 + SidingCommon.ACCELERATION_DEFAULT, b.head());
			if (!pbs) tickSimulator(b.simulator, 50);
			assertNull(b.body(4));
			assertNull(b.body(5));
			assertNotNull(b.body(7));
			final PathData outgoing = b.section(8);
			final double length = outgoing.getEndDistance() - outgoing.getStartDistance();
			// The published head is trimmed by 1 cm. Legacy has already moved one extra step.
			final double overlap = b.body(8).getClosestOverlap(0, length, !outgoing.reversePositions, Long.MAX_VALUE);
			assertEquals(36, length - overlap, 0.02);
		}
	}

	@Test void blockedLastSectionLeavesTheEntireReturnUnclaimed() throws Exception {
		final Position first = new Position(197, 0, 4);
		final Position second = new Position(184, 0, 8);
		final Branch b = branch(4, first, second);
		b.installSignals(first, second);
		b.arrive(50);
		assertTrue(b.section(9).getEndDistance() < 254);
		assertTrue(b.section(10).getEndDistance() > 254);
		// Place the obstacle in the last section, beyond both the projected head and the gap.
		b.obstruct(10, 254 + 12 - b.section(10).getStartDistance());
		tickSimulator(b.simulator, 50);
		assertFalse(b.train.getReversed());
		assertEquals(214, b.head());
		assertEquals(3, b.authority().grantedThrough());
		for (int i = 4; i <= 6; i++) {
			assertTrue(b.section(i).getRail().isPathProtected());
			assertNotNull(b.body(i));
		}
		for (int i = 8; i <= 10; i++) assertFalse(b.section(i).getRail().isPathProtected());
		tickSimulator(b.simulator, 50);
		assertEquals(7, b.authority().grantedThrough());
		assertTrue(b.train.getReversed());
		assertEquals(254 + SidingCommon.ACCELERATION_DEFAULT, b.head());
		for (int i = 7; i <= 10; i++) {
			assertTrue(b.section(i).getRail().isPathProtected());
			assertNotNull(b.body(i));
		}
		b.finishRoundTrip(50);
	}

	@Test void bodyAndSimpleReservationOnTheNewBranchBothPreventTheTransfer() throws Exception {
		final Branch b = branch(4);
		b.installSignals();
		b.color(b.junction, b.station);
		b.arrive(50);
		final Rail exit = b.rail(b.junction, b.station);
		b.obstruct(8, 12);
		tickSimulator(b.simulator, 50);
		assertFalse(b.train.getReversed());
		assertEquals(214, b.head());
		assertFalse(exit.isPathProtected());
		assertNotNull(b.body(5));
		assertFalse(exit.isBlocked(73, Rail.BlockReservation.PRE_RESERVE));
		tickSimulator(b.simulator, 50);
		assertTrue(exit.hasSimpleReservation());
		assertFalse(b.train.getReversed());
		assertEquals(3, b.authority().grantedThrough());
		assertTrue(b.section(5).getRail().isPathProtected());
		tickSimulator(b.simulator, 50);
		assertTrue(b.train.getReversed());
		assertTrue(exit.isPathProtected());
		assertFalse(exit.hasSimpleReservation());
		assertFalse(b.section(5).getRail().isPathProtected());
		// The old body remains visible for the rest of this step to other requests.
		final Rail arrival = b.section(5).getRail();
		assertTrue(b.simulator.hasOtherTrainOnRail(arrival.getPosition1(), arrival.getPosition2(), 30, Long.MAX_VALUE));
		tickSimulator(b.simulator, 50);
		assertFalse(b.simulator.hasOtherTrainOnRail(arrival.getPosition1(), arrival.getPosition2(), 30, Long.MAX_VALUE));
	}

	@Test void colorSharedByArrivalAndExitSurvivesAnUncoloredPocket() throws Exception {
		final Branch b = branch(4);
		b.installSignals();
		b.color(node(180), b.junction);
		b.color(b.junction, b.station);
		b.arrive(50);
		final Rail exit = b.rail(b.junction, b.station);
		final Rail arrival = b.section(5).getRail();
		assertTrue(exit.isPathProtected());
		assertTrue(b.section(6).getRail().getSignalColors().isEmpty());
		tickSimulator(b.simulator, 50);
		assertTrue(b.train.getReversed());
		assertNull(b.body(5));
		assertNotNull(b.body(8));
		assertTrue(arrival.isPathProtected());
		assertTrue(arrival.isBlocked(73, Rail.BlockReservation.PRE_RESERVE));
		assertFalse(arrival.hasSimpleReservation());
		assertFalse(b.section(4).getRail().isPathProtected());
		b.finishRoundTrip(50);
	}

	@Test void leavingDuringAuthorizedClosureDoesNotRestartPlatformDwell() throws Exception {
		final Branch b = new Branch(temporaryDirectory.resolve("handover"), true, 40);
		b.installSignals();
		b.generatePlan();
		b.train = manualTrain(b.simulator, b.line.siding);
		driverAction(b.train, DriverAction.POWER);
		for (int i = 0; i < 600 && b.head() < b.turn; i++) tickSimulator(b.simulator, 50);
		assertEquals(b.turn, b.head());
		final var authority = b.authority();
		driverAction(b.train, DriverAction.DOORS_OR_ATO);
		tickSimulator(b.simulator, 50);
		assertTrue(b.train.getVehicleExtraData().getDoorMultiplier() > 0);
		driverAction(b.train, DriverAction.POWER);
		tickSimulator(b.simulator, 50);
		final Rail branch = b.rail(b.junction, b.station);
		assertTrue(branch.isPathProtected());
		driverAction(b.train, DriverAction.LEAVE);
		for (int i = 0; i < 240 && !b.train.getReversed(); i++) {
			assertTrue(b.train.getVehicleExtraData().getDoorMultiplier() < 0, "Doors reopened after departure was granted");
			assertTrue(branch.isPathProtected());
			assertNotNull(b.body(4));
			assertNull(b.body(7));
			tickSimulator(b.simulator, 50);
		}
		assertTrue(b.train.getReversed());
		assertSame(authority, b.authority());
		assertEquals(250 + SidingCommon.ACCELERATION_DEFAULT, b.head());
		assertNull(b.body(4));
		assertNotNull(b.body(7));
	}

	@Test void stationTurnbackKeepsTheOldBodyThroughClosingAndRechecksTheNewBranch() throws Exception {
		// The first turn is on a 30 m platform. The 40 m pocket is for the return trip.
		final Branch b = new Branch(temporaryDirectory.resolve("platform"), true, 40);
		b.installSignals();
		b.arrive(50);
		final Rail inbound = b.rail(node(140), node(180));
		final Rail branch = b.rail(b.junction, b.station);
		assertEquals(288, b.authority().requiredTurnbackPosition(6));
		for (int i = 0; i < 116; i++) tickSimulator(b.simulator, 50);
		assertTrue(b.train.getVehicleExtraData().getDoorMultiplier() > 0);
		b.obstruct(7, 4);
		tickSimulator(b.simulator, 50);
		assertTrue(b.train.getVehicleExtraData().getDoorMultiplier() > 0);
		assertFalse(branch.isPathProtected());
		tickSimulator(b.simulator, 50);
		assertTrue(b.train.getVehicleExtraData().getDoorMultiplier() < 0);
		assertTrue(inbound.isPathProtected());
		assertTrue(branch.isPathProtected());
		assertNull(b.body(7));
		for (int i = 0; i < 83; i++) tickSimulator(b.simulator, 50);
		b.obstruct(7, 4);
		tickSimulator(b.simulator, 50);
		assertFalse(b.train.getReversed());
		assertEquals(210, b.head());
		assertNotNull(b.body(4));
		assertTrue(inbound.isPathProtected());
		assertTrue(branch.isPathProtected());
		tickSimulator(b.simulator, 50);
		assertEquals(250 + SidingCommon.ACCELERATION_DEFAULT, b.head());
		assertTrue(b.train.getReversed());
		assertNull(b.body(4));
		assertNotNull(b.body(7));
		assertFalse(inbound.isPathProtected());
		assertTrue(branch.isPathProtected());
		b.finishRoundTrip(50);
	}

	@Test void technicalReversalCannotSkipAStopOrStartWithOnlyRoomForTheBody() throws Exception {
		final Branch b = branch(4);
		b.installSignals();
		b.arrive(50);
		final var authority = b.authority();
		final double firstHead = 254 + SidingCommon.ACCELERATION_DEFAULT;
		assertFalse(authority.tryTurnback(7, 240, Double.POSITIVE_INFINITY));
		assertFalse(authority.tryTurnback(7, 254, Double.POSITIVE_INFINITY));
		assertFalse(authority.tryTurnback(7, 300, 254));
		assertEquals(3, authority.grantedThrough());
		assertEquals(214, authority.reservedRouteLimit());
		assertTrue(authority.tryTurnback(7, firstHead, firstHead));
		assertEquals(5, authority.grantedThrough());
	}
}
