package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.SidingSignalingPlanTest.Line;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.Rail.BlockReservation.*;
import static org.mtr.core.data.TrainSimulationTestSupport.trainPositionFrames;

final class RouteLockingTest {
	@TempDir Path temporaryDirectory;
	private static final long SIMPLE_TRAIN = 70;
	private static final double CLEAR_STATION = 148;

	private static Position node(int x) { return new Position(x, 0, 0); }

	private final class Network {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory, false);
		final Line first = new Line(simulator, 0, 80, false, true);
		final Line second = new Line(simulator, 300, 80, false, false);

		Network() {
			SidingPathInputTest.placeOrdinaryRail(simulator, 210, 300);
			for (int x : new int[]{130, 140, 180, 210, 430}) simulator.railNodes.setSignal(new SignalLocation(node(x), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		}

		void color(int from, int to, int color) {
			final SignalModification modification = new SignalModification(node(from), node(to), false);
			modification.putColorToAdd(color);
			new UpdateDataRequest().addSignalModification(modification).update(simulator);
		}

		void connectConflict() {
			color(130, 140, 1);
			color(140, 180, 2);
			color(180, 210, 2);
			color(210, 300, 2);
			color(300, 380, 2);
			color(380, 400, 2);
		}

		Rail rail(int from, int to) {
			return Data.tryGet(simulator.positionsToRail, node(from), node(to));
		}

		MovementAuthority begin(Line line) {
			line.findMainRoute();
			line.siding.init();
			assertEquals(SidingSignalingPlan.SignalingMode.PATH_BASED, line.refresh().mode());
			return simulator.trainSignaling.beginRun(line.siding, line.spawn());
		}

		MovementAuthority arrive() {
			final MovementAuthority authority = begin(first);
			assertTrue(authority.tryNextBlock());
			assertEquals(130, authority.reservedRouteLimit());
			authority.reportHeadPosition(130);
			return authority;
		}

		void rotate() { simulator.rails.forEach(rail -> rail.tick1(simulator)); }
	}

	@Test void lateConflictLeavesOldAuthorityAndLegacyTablesUnchanged() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		final MovementAuthority second = network.begin(network.second);
		assertTrue(second.tryNextBlock());
		assertFalse(first.tryDeparture(130, 210, 210));
		assertEquals(1, first.grantedThrough());
		assertEquals(1, first.activeUseCount());
		assertEquals(130, first.reservedRouteLimit());
		assertTrue(network.rail(100, 130).isPathProtected());
		assertFalse(network.rail(130, 140).isPathProtected());
		assertFalse(network.rail(130, 140).hasSimpleReservation());
		assertFalse(network.rail(140, 180).hasSimpleReservation());
		assertFalse(network.rail(130, 140).isBlocked(SIMPLE_TRAIN, PRE_RESERVE));
	}

	@Test void exactTailClearanceEnablesOneAtomicCommitAndRefreshEndsOnlyItsRun() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		final MovementAuthority second = network.begin(network.second);
		assertTrue(second.tryNextBlock());
		second.reportHeadPosition(109.999);
		assertFalse(first.tryDeparture(130, 210, 210));
		assertThrows(IllegalArgumentException.class, () -> first.reportHeadPosition(131));
		second.reportHeadPosition(110);
		assertTrue(network.rail(400, 430).isPathProtected());
		assertFalse(network.rail(140, 180).isPathProtected());
		assertTrue(first.tryDeparture(130, 210, 210));
		assertEquals(3, first.grantedThrough());
		assertEquals(172, first.reservedRouteLimit());
		assertTrue(first.tryDeparture(130, 210, 210));
		assertEquals(3, first.activeUseCount());
		assertTrue(network.rail(210, 300).isBlocked(SIMPLE_TRAIN, PRE_RESERVE));
		assertFalse(network.rail(210, 300).hasSimpleReservation());
		network.first.siding.generateRoute(network.first.firstPlatform, network.first.lastPlatform, 1, 0);
		assertFalse(first.tryNextBlock());
		assertEquals(0, first.activeUseCount());
		assertTrue(network.rail(400, 430).isPathProtected());
		assertFalse(network.rail(210, 300).isBlocked(SIMPLE_TRAIN, PRE_RESERVE));
	}

	@Test void legacyPreAndCurrentReservationsRemainVisibleAcrossRotation() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		final Rail remote = network.rail(300, 380);
		for (final Rail.BlockReservation mode : List.of(PRE_RESERVE, CURRENTLY_RESERVE)) {
			assertFalse(remote.isBlocked(SIMPLE_TRAIN, mode));
			assertTrue(network.rail(140, 180).hasSimpleReservation());
			assertFalse(first.tryDeparture(130, 210, 210));
			network.rotate();
			assertTrue(network.rail(140, 180).hasSimpleReservation());
			assertFalse(first.tryDeparture(130, 210, 210));
			assertEquals(1, first.activeUseCount());
			assertFalse(network.rail(130, 140).hasSimpleReservation());
			network.rotate();
			assertFalse(network.rail(140, 180).hasSimpleReservation());
		}
		assertTrue(first.tryDeparture(130, 210, 210));
	}

	@Test void stopAndGapChecksHoldEvenWithAnEmptyBatch() {
		final Network network = new Network();
		final MovementAuthority first = network.arrive();
		assertFalse(first.tryDeparture(130, CLEAR_STATION - 0.01, 210));
		assertFalse(first.tryDeparture(130, 210, CLEAR_STATION - 0.01));
		assertFalse(first.tryDeparture(130, 210, Double.NaN));
		assertEquals(1, first.grantedThrough());
		assertFalse(network.rail(130, 140).isPathProtected());
		assertTrue(first.tryDeparture(130, CLEAR_STATION, CLEAR_STATION));
		assertEquals(3, first.grantedThrough());
		assertFalse(first.tryDeparture(130, CLEAR_STATION, 147));
		assertTrue(first.tryDeparture(130, CLEAR_STATION, CLEAR_STATION));
		assertEquals(3, first.activeUseCount());
	}

	@Test void manualBlockRespectsAnEarlierGrantAndRetryHonorsExistingCooldown() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		final Rail remote = network.rail(300, 380);
		remote.blockRail(LongArrayList.of(2));
		remote.tick2(50);
		assertFalse(remote.hasSimpleReservation());
		network.first.siding.clearActiveVehicles();
		remote.tick2(50);
		assertTrue(network.rail(140, 180).hasSimpleReservation());
	}

	@Test void oldManualBlockPreventsGrantEvenForVehicleIdZero() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		final Rail remote = network.rail(300, 380);
		remote.blockRail(LongArrayList.of(2));
		remote.tick2(1000);
		assertFalse(first.tryDeparture(130, 210, 210));
		network.rotate();
		assertFalse(first.tryDeparture(130, 210, 210));
		network.rotate();
		assertTrue(first.tryDeparture(130, 210, 210));
	}

	@Test void sameColorAcrossTwoBlocksSurvivesTheFirstReleaseAndStopsAtTurnback() {
		final Network network = new Network();
		network.connectConflict();
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		assertTrue(first.tryNextBlock());
		assertEquals(210, first.reservedRouteLimit());
		assertFalse(first.tryNextBlock());
		first.reportHeadPosition(190);
		assertEquals(1, first.activeUseCount());
		assertFalse(network.rail(140, 180).hasSimpleReservation());
		assertTrue(network.rail(300, 380).isPathProtected());
		assertTrue(network.rail(180, 210).isPathProtected());
		assertFalse(network.rail(130, 140).isPathProtected());
		assertThrows(IllegalArgumentException.class, () -> first.reportHeadPosition(211));
		network.first.siding.clearIdleVehicles();
		assertFalse(network.rail(300, 380).isPathProtected());
		assertFalse(first.tryNextBlock());
	}

	@Test void dummyLinkCarriesOnlyTheMatchingComponentAndFullColorKey() {
		final Network network = new Network();
		network.connectConflict();
		network.color(210, 300, 3);
		network.color(180, 210, 3);
		network.color(400, 430, 2 | 0x80000000);
		network.color(430, 480, 2);
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		assertTrue(network.rail(300, 380).isPathProtected());
		assertFalse(network.rail(400, 430).isPathProtected());
		assertFalse(network.rail(430, 480).isPathProtected());
		final Rail dummy = network.rail(210, 300);
		dummy.blockRail(LongArrayList.of(3));
		dummy.tick2(50);
		assertTrue(dummy.hasSimpleReservation());
		assertFalse(network.rail(140, 180).hasSimpleReservation());
		assertFalse(first.tryNextBlock());
	}

	@Test void realSimpleVehicleSeesRemotePbsOnTheFirstDeploymentProbe() {
		final Network network = new Network();
		network.connectConflict();
		network.second.depot.setUsePathBasedSignaling(false);
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		network.second.findMainRoute();
		network.second.siding.init();
		assertEquals(SidingSignalingPlan.SignalingMode.SIMPLE, network.second.refresh().mode());
		final Vehicle simple = network.second.spawn();
		final var positions = new ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>>();
		positions.add(new Object2ObjectAVLTreeMap<>());
		positions.add(new Object2ObjectAVLTreeMap<>());
		simple.simulate(50, positions, null);
		assertFalse(simple.tryStartUp(1, 0, positions));
		assertFalse(simple.getIsOnRoute());
		assertFalse(network.rail(300, 380).hasSimpleReservation());
		network.first.siding.clearActiveVehicles();
		assertTrue(simple.tryStartUp(1, 0, positions));
		assertTrue(network.rail(300, 380).hasSimpleReservation());
	}

	@Test void uncoloredPhysicalRailAlsoBlocksRealDeployment() {
		final Network network = new Network();
		final MovementAuthority first = network.begin(network.first);
		assertTrue(first.tryNextBlock());
		final Rail parking = network.rail(0, 80);
		assertTrue(parking.getSignalColors().isEmpty());
		final Vehicle other = simpleVehicle(network, parking);
		final var positions = new ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>>();
		positions.add(new Object2ObjectAVLTreeMap<>());
		positions.add(new Object2ObjectAVLTreeMap<>());
		other.simulate(50, positions, null);
		assertFalse(other.tryStartUp(0, 0, positions));
		assertFalse(other.getIsOnRoute());
		first.reportHeadPosition(90);
		assertFalse(parking.isPathProtected());
		assertTrue(other.tryStartUp(0, 0, positions));
	}

	@Test void firstSignalOnARingIsSharedByThePrefixAndTheCyclicPlan() {
		final Simulator simulator = new Simulator("ring", new String[]{"ring"}, temporaryDirectory, false);
		SidingPathInputTest.place(simulator, SidingPathInputTest.savedRail(0, 80, true));
		SidingPathInputTest.placeOrdinaryRail(simulator, 80, 100);
		final Position start = node(100);
		final Position[] nodes = {start, new Position(150, 0, 50), new Position(100, 0, 100), new Position(50, 0, 50), start};
		final Angle[] from = {Angle.E, Angle.S, Angle.W, Angle.N};
		final Angle[] to = {Angle.N, Angle.E, Angle.S, Angle.W};
		for (int i = 0; i < 4; i++) {
			SidingPathInputTest.place(simulator, Rail.newRail(nodes[i], from[i], nodes[i + 1], to[i], Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					80, 80, false, false, true, false, true, TransportMode.TRAIN));
		}
		final var departure = new ObjectArrayList<PathData>();
		departure.add(new PathData(Data.tryGet(simulator.positionsToRail, node(0), node(80)), 0, 0, 0, node(0), node(80)));
		departure.add(new PathData(Data.tryGet(simulator.positionsToRail, node(80), start), 0, 0, 0, node(80), start));
		final var ring = new ObjectArrayList<PathData>();
		for (int i = 0; i < 4; i++) {
			ring.add(new PathData(Data.tryGet(simulator.positionsToRail, nodes[i], nodes[i + 1]), 0, 0, 0, nodes[i], nodes[i + 1]));
		}
		org.mtr.core.path.SidingPathFinder.generatePathDataDistances(departure, 0);
		org.mtr.core.path.SidingPathFinder.generatePathDataDistances(ring, 100);
		final VehiclePathLayout layout = VehiclePathLayout.fromCompleteSegments(departure, ring, new ObjectArrayList<>(), true);
		simulator.railNodes.setSignal(new SignalLocation(node(80), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		assertEquals("no_repeat_boundary", SidingSignalingPlan.compile(simulator, layout, simulator.railNodes.signalSnapshot(true), departure.size(), layout.physicalRailCount()).errorKey());
		simulator.railNodes.clearSignals();
		final SignalLocation signal = new SignalLocation(nodes[1], Angle.S);
		simulator.railNodes.setSignal(signal, PathSignalConfiguration.EXCLUSIVE);
		final RouteSequence routes = SidingSignalingPlan.compile(simulator, layout, simulator.railNodes.signalSnapshot(true), departure.size(), layout.physicalRailCount()).routes();
		assertNotNull(routes);
		assertEquals(2, routes.blocks().size());
		assertEquals(3, routes.endingAt(1).rails().size());
		assertEquals(4, routes.endingAt(2).rails().size());
		assertEquals(signal, routes.endingAt(2).endpoints().entrance());
		assertEquals(signal, routes.endingAt(2).endpoints().exit());
		assertSame(routes.endingAt(2), routes.endingAt(1002));
		assertEquals(1000, routes.extraLapsAt(1002));
		final long first = routes.endingAt(1).lastTemplateRailOrdinal();
		final long next = routes.endingAt(2).lastTemplateRailOrdinal();
		assertEquals(layout.repeatLength(), layout.railEndDistance(next, 0) - layout.railEndDistance(first, 0), 1E-7);
		assertEquals(layout.railEndDistance(first, 0), layout.railEndDistance(next, 1));

		// The feeder joins upstream of S. The final arc into S is already reserved.
		final MovementAuthority run = startRing(simulator, departure, ring);
		assertTrue(run.tryNextBlock());
		run.reportHeadPosition(run.reservedRouteLimit());
		assertFalse(run.tryNextBlock());
		assertEquals(1, run.grantedThrough());
		assertFalse(Data.tryGet(simulator.positionsToRail, nodes[1], nodes[2]).isPathProtected());
	}

	private MovementAuthority startRing(Simulator simulator, ObjectArrayList<PathData> departure, ObjectArrayList<PathData> ring) {
		final Siding.Fields fields = new Siding.Fields();
		fields.id = 65;
		fields.position1 = node(0);
		fields.position2 = node(80);
		fields.transportMode = TransportMode.TRAIN;
		fields.railLength = 80;
		fields.maxVehicles = 1;
		fields.acceleration = fields.deceleration = Siding.ACCELERATION_DEFAULT;
		fields.pathSidingToMainRoute.addAll(departure);
		fields.vehicleCars.add(new VehicleCar("ring", 10, 2, 100, 0, 0, 0, 0));
		final Siding siding = new Siding(fields, simulator);
		final Depot.Fields depotFields = new Depot.Fields();
		depotFields.id = 66;
		depotFields.transportMode = TransportMode.TRAIN;
		depotFields.usePathBasedSignaling = true;
		final Depot depot = new Depot(depotFields, simulator);
		depot.setRepeatInfinitely(true);
		depot.getPath().addAll(ring);
		depot.writePathCache();
		((SidingCommon) siding).bindArea(depot);
		siding.init();
		siding.simulateVehicles(50, null);
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		return simulator.trainSignaling.beginRun(siding, vehicles.getFirst());
	}

	private Vehicle simpleVehicle(Network network, Rail parking) {
		final PathData defaultPath = new PathData(parking, network.first.siding.getId(), 0, -1, 0, 80,
				node(0), Angle.E, node(80), Angle.W);
		final VehicleExtraData data = VehicleExtraData.create(1, 2, 80, ObjectArrayList.of(new VehicleCar("simple", 10, 2, 100, 0, 0, 0, 0)),
				new ObjectArrayList<>(), new ObjectArrayList<>(), new ObjectArrayList<>(), defaultPath, false,
				Siding.ACCELERATION_DEFAULT, Siding.ACCELERATION_DEFAULT, false, 0, 0);
		return new Vehicle(data, null, TransportMode.TRAIN, network.simulator);
	}

	@Test void existingSimpleBodyOnUncoloredRailBlocksPbsForBothFrames() throws Exception {
		final Network network = new Network();
		final MovementAuthority first = network.begin(network.first);
		final Rail parking = network.rail(0, 80);
		final Vehicle other = simpleVehicle(network, parking);
		final var positions = trainPositionFrames(network.simulator);
		other.simulate(50, positions, null);
		assertTrue(other.tryStartUp(0, 0, positions));
		assertFalse(parking.hasSimpleReservation());
		assertNotNull(Data.tryGet(positions.get(1), node(0), node(80)));
		assertFalse(first.tryNextBlock(), "The current frame already contains a train");
		positions.removeFirst();
		positions.add(new Object2ObjectAVLTreeMap<>());
		assertFalse(first.tryNextBlock());
		positions.removeFirst();
		positions.add(new Object2ObjectAVLTreeMap<>());
		assertTrue(first.tryNextBlock());
	}

	@Test void separatedVisitsToOneGroupKeepProtectionAcrossTheUncoloredGap() {
		final Network network = new Network();
		// A much slower siding-to-platform connection is a dummy for the same color only.
		SidingPathInputTest.place(network.simulator, Rail.newRail(node(0), Angle.E, node(130), Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
				1, 1, false, false, true, false, true, TransportMode.TRAIN));
		network.color(0, 80, 7);
		network.color(0, 130, 7);
		network.color(100, 130, 7);
		final MovementAuthority first = network.begin(network.first);
		assertTrue(first.tryNextBlock());
		first.reportHeadPosition(95); // The entire ten-metre train is inside the uncolored 80-100 gap.
		assertTrue(network.rail(0, 80).isPathProtected());
		assertTrue(network.rail(0, 130).isBlocked(SIMPLE_TRAIN, DO_NOT_RESERVE));
		first.reportHeadPosition(130);
		assertEquals(3, network.first.siding.getSignalingPlan().routes().endingAt(1).rails().size());
		assertFalse(network.rail(80, 100).isPathProtected());
		assertTrue(network.rail(0, 80).isPathProtected());
		assertTrue(network.rail(0, 130).isBlocked(SIMPLE_TRAIN, PRE_RESERVE));
		assertTrue(first.tryDeparture(130, 210, 210));
		first.reportHeadPosition(140);
		assertFalse(network.rail(0, 130).isBlocked(SIMPLE_TRAIN, PRE_RESERVE));
	}

	private ObjectArrayList<PathData> path(Network network, int... points) {
		final var result = new ObjectArrayList<PathData>();
		for (int i = 1; i < points.length; i++) {
			final int from = points[i - 1], to = points[i];
			result.add(new PathData(network.rail(from, to), 0, 0, 0, node(from), node(to)));
		}
		return result;
	}

	private MovementAuthority startVia(Network network, int id, int... mainRoute) {
		final Siding.Fields fields = new Siding.Fields();
		fields.id = id;
		fields.position1 = node(0);
		fields.position2 = node(80);
		fields.transportMode = TransportMode.TRAIN;
		fields.railLength = 80;
		fields.maxVehicles = 1;
		fields.acceleration = fields.deceleration = Siding.ACCELERATION_DEFAULT;
		fields.pathSidingToMainRoute.addAll(path(network, 0, 80, 100));
		fields.pathMainRouteToSiding.addAll(path(network, 210, 180, 100, 80, 0));
		fields.vehicleCars.add(new VehicleCar("probe", 10, 2, 100, 0, 0, 0, 0));
		final Siding siding = new Siding(fields, network.simulator);
		final Depot.Fields depotFields = new Depot.Fields();
		depotFields.id = id + 1;
		depotFields.transportMode = TransportMode.TRAIN;
		depotFields.usePathBasedSignaling = true;
		final Depot depot = new Depot(depotFields, network.simulator);
		depot.getPath().addAll(path(network, mainRoute));
		depot.writePathCache();
		((SidingCommon) siding).bindArea(depot);
		siding.init();
		siding.simulateVehicles(50, null);
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		return network.simulator.trainSignaling.beginRun(siding, vehicles.getFirst());
	}

	@Test void matchingEndpointsExcludeDifferentRoutesEvenAfterAllCommonRailsAreClear() {
		final Network network = new Network();
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 100, 180);
		network.simulator.railNodes.clearSignals();
		network.simulator.railNodes.setSignal(new SignalLocation(node(100), Angle.E), PathSignalConfiguration.MOVING_BLOCK);
		network.simulator.railNodes.setSignal(new SignalLocation(node(180), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		final MovementAuthority direct = startVia(network, 71, 100, 180, 210);
		final MovementAuthority indirect = startVia(network, 73, 100, 130, 140, 180, 210);
		assertTrue(direct.tryNextBlock());
		assertTrue(direct.tryNextBlock());
		direct.reportHeadPosition(140);
		assertTrue(indirect.tryNextBlock());
		assertFalse(network.rail(100, 130).isPathProtected());
		assertFalse(network.rail(130, 140).isPathProtected());
		assertFalse(network.rail(140, 180).isPathProtected());
		assertFalse(indirect.tryNextBlock());
		assertTrue(direct.tryNextBlock());
		direct.reportHeadPosition(190);
		assertTrue(indirect.tryNextBlock());
	}

	// Characterization of an outstanding integration gap, not the desired dispatch policy.
	@Test void nullFrameInstantDeploymentCurrentlySkipsTheOrdinaryEntryCheck() {
		final Network network = new Network();
		network.connectConflict();
		network.second.depot.setUsePathBasedSignaling(false);
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		network.second.findMainRoute();
		network.second.siding.init();
		assertEquals(SidingSignalingPlan.SignalingMode.SIMPLE, network.second.refresh().mode());
		final Vehicle simple = network.second.spawn();
		simple.simulate(50, null, null);
		assertTrue(network.rail(300, 380).isPathProtected());
		assertFalse(simple.tryStartUp(1, 0, ObjectArrayList.of(new Object2ObjectAVLTreeMap<>(), new Object2ObjectAVLTreeMap<>())));
		assertTrue(simple.tryStartUp(1, 0, null), "Revisit this characterization once instant deployment participates in interlocking");
		assertTrue(simple.getIsOnRoute());
		assertTrue(network.rail(300, 380).isPathProtected());
	}

	@Test void shortSignalsNeedNoExtraStopAndNoIntermediateDepartureCommit() {
		final Network network = new Network();
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 100, 180);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 130, 134);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 134, 138);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 138, 140);
		network.simulator.railNodes.setSignal(new SignalLocation(node(134), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		network.simulator.railNodes.setSignal(new SignalLocation(node(138), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		final MovementAuthority first = startVia(network, 75, 100, 130, 134, 138, 140, 180, 210);
		assertTrue(first.tryNextBlock());
		first.reportHeadPosition(130);
		assertFalse(first.tryDeparture(130, 210, 147));
		assertEquals(1, first.grantedThrough());
		assertFalse(network.rail(130, 134).isPathProtected());
		assertTrue(first.tryDeparture(130, 210, 148));
		assertEquals(5, first.grantedThrough());
		assertEquals(172, first.reservedRouteLimit());
		assertTrue(network.rail(130, 134).isPathProtected());
		assertTrue(network.rail(134, 138).isPathProtected());
		assertTrue(network.rail(138, 140).isPathProtected());
		assertTrue(network.rail(140, 180).isPathProtected());
	}

	// Entry A coincides with the seam. The first arc of the ring is a straight of configurable length.
	private MovementAuthority ringWithSignals(int separation, boolean eastboundB, boolean platformAtA, boolean platformAtB) {
		return ringWithSignals(separation, eastboundB, platformAtA, platformAtB, false);
	}

	private MovementAuthority ringWithSignals(int separation, boolean eastboundB, boolean platformAtA, boolean platformAtB, boolean addC) {
		final Simulator simulator = new Simulator("loop", new String[]{"loop"}, temporaryDirectory, false);
		SidingPathInputTest.place(simulator, SidingPathInputTest.savedRail(0, 80, true));
		SidingPathInputTest.placeOrdinaryRail(simulator, 80, 100);
		final Position a = node(100);
		final Position b = node(100 + separation);
		final Position[] nodes = {a, b, new Position(150 + separation, 0, 50), new Position(100 + separation, 0, 100),
				new Position(100, 0, 100), new Position(50, 0, 50), a};
		final Angle[] from = {Angle.E, Angle.E, Angle.S, Angle.W, Angle.W, Angle.N};
		final Angle[] to = {Angle.W, Angle.N, Angle.E, Angle.E, Angle.S, Angle.W};
		for (int i = 0; i < from.length; i++) {
			final boolean platform = i == 0 && platformAtB || i == from.length - 1 && platformAtA;
			final Rail rail = platform ? Rail.newPlatformRail(nodes[i], from[i], nodes[i + 1], to[i], Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TransportMode.TRAIN)
					: Rail.newRail(nodes[i], from[i], nodes[i + 1], to[i], Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					80, 80, false, false, true, false, true, TransportMode.TRAIN);
			SidingPathInputTest.place(simulator, rail);
		}
		final var departure = new ObjectArrayList<PathData>();
		departure.add(new PathData(Data.tryGet(simulator.positionsToRail, node(0), node(80)), 0, 0, 0, node(0), node(80)));
		departure.add(new PathData(Data.tryGet(simulator.positionsToRail, node(80), a), 0, 0, 0, node(80), a));
		final var ring = new ObjectArrayList<PathData>();
		for (int i = 0; i < from.length; i++) {
			ring.add(new PathData(Data.tryGet(simulator.positionsToRail, nodes[i], nodes[i + 1]), 0, 0, 0, nodes[i], nodes[i + 1]));
		}
		simulator.railNodes.setSignal(new SignalLocation(a, Angle.E), PathSignalConfiguration.EXCLUSIVE);
		simulator.railNodes.setSignal(new SignalLocation(b, eastboundB ? Angle.E : Angle.W), PathSignalConfiguration.EXCLUSIVE);
		if (addC) simulator.railNodes.setSignal(new SignalLocation(nodes[2], Angle.S), PathSignalConfiguration.EXCLUSIVE);
		return startRing(simulator, departure, ring);
	}

	private void advanceToLimit(MovementAuthority run) {
		assertTrue(run.tryNextBlock());
		run.reportHeadPosition(run.reservedRouteLimit());
	}

	@Test void entryAtOnlySignalCanAcquireOneEmptyCircuitButCannotRenewIt() {
		final MovementAuthority run = ringWithSignals(50, false, false, false);
		advanceToLimit(run);
		advanceToLimit(run);
		assertFalse(run.tryNextBlock());
		assertEquals(2, run.grantedThrough());
		assertEquals(1, run.activeUseCount());
	}

	@Test void longRingWithOneShortArcCannotClearTheApproachToA() {
		final MovementAuthority run = ringWithSignals(17, true, false, false);
		for (int i = 0; i < 4; i++) advanceToLimit(run);
		assertFalse(run.tryNextBlock());
		assertEquals(4, run.grantedThrough());
		assertEquals(2, run.activeUseCount());
	}

	@Test void exactLengthPlusSetbackAllowsSuccessiveLaps() {
		final MovementAuthority run = ringWithSignals(18, true, false, false);
		for (int i = 0; i < 41; i++) advanceToLimit(run);
		assertEquals(41, run.grantedThrough());
	}

	@Test void platformExitUsesZeroSetback() {
		final MovementAuthority run = ringWithSignals(10, true, false, true);
		for (int i = 0; i < 41; i++) advanceToLimit(run);
	}

	@Test void enoughForThroughRunningCanBeTooShortForAtomicDeparture() {
		final MovementAuthority run = ringWithSignals(25, true, true, false);
		for (int i = 0; i < 3; i++) advanceToLimit(run);
		final double stop = run.reservedRouteLimit();
		assertFalse(run.tryDeparture(stop, stop + 300, Double.POSITIVE_INFINITY));
		assertEquals(3, run.grantedThrough());
		assertEquals(stop, run.reservedRouteLimit());
		assertTrue(run.tryNextBlock());
		assertEquals(17, run.reservedRouteLimit() - stop, 1E-7);
	}

	@Test void sufficientFirstArcEnablesAtomicDepartureWithoutReclaimingTheApproach() {
		final MovementAuthority run = ringWithSignals(26, true, true, false);
		for (int i = 0; i < 3; i++) advanceToLimit(run);
		final double stop = run.reservedRouteLimit();
		assertTrue(run.tryDeparture(stop, stop + 300, Double.POSITIVE_INFINITY));
		assertEquals(4, run.grantedThrough());
		assertEquals(18, run.reservedRouteLimit() - stop, 1E-7);
	}

	@Test void continuousColorCanBeCarriedThroughAPendingBoundary() {
		final Network network = new Network();
		network.color(130, 140, 9);
		network.color(140, 180, 9);
		final MovementAuthority first = network.arrive();
		assertTrue(first.tryDeparture(130, 210, 210));
		first.reportHeadPosition(150);
		assertEquals(1, first.activeUseCount());
		assertTrue(network.rail(130, 140).isPathProtected());
		network.first.siding.clearActiveVehicles();
		assertFalse(network.rail(130, 140).isPathProtected());
	}

	@Test void separatedClaimsWithinOneDepartureConflictEvenBeforeTheTrainMoves() {
		final Network network = new Network();
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 100, 180);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 130, 134);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 134, 138);
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 138, 140);
		network.simulator.railNodes.setSignal(new SignalLocation(node(134), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		network.simulator.railNodes.setSignal(new SignalLocation(node(138), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		network.color(130, 134, 9);
		network.color(130, 140, 9);
		network.color(138, 140, 9);
		final MovementAuthority first = startVia(network, 77, 100, 130, 134, 138, 140, 180, 210);
		advanceToLimit(first);
		assertFalse(first.tryDeparture(130, 210, 210));
		assertEquals(1, first.grantedThrough());
		assertFalse(network.rail(130, 134).isPathProtected());
		assertFalse(network.rail(134, 138).isPathProtected());
		assertTrue(first.tryNextBlock());
		assertTrue(first.tryNextBlock());
		assertFalse(first.tryNextBlock());
		assertEquals(130, first.reservedRouteLimit());
	}

	@Test void thirdSignalMakesAFourMetreFirstArcCompatibleWithAtomicDeparture() {
		final MovementAuthority run = ringWithSignals(4, true, true, false, true);
		for (int i = 0; i < 4; i++) advanceToLimit(run);
		for (int lap = 0; lap < 10; lap++) {
			final double stop = run.reservedRouteLimit();
			final long previous = run.grantedThrough();
			assertTrue(run.tryDeparture(stop, stop + 300, Double.POSITIVE_INFINITY));
			assertEquals(previous + 2, run.grantedThrough());
			assertTrue(run.reservedRouteLimit() >= stop + 18);
			run.reportHeadPosition(run.reservedRouteLimit());
			advanceToLimit(run);
		}
	}

	@Test void refusalDuringLookaheadNeedNotMeanSelfDeadlock() {
		final MovementAuthority run = ringWithSignals(18, true, false, false);
		for (int i = 0; i < 3; i++) advanceToLimit(run);
		assertTrue(run.tryNextBlock());
		final double limit = run.reservedRouteLimit();
		run.reportHeadPosition(limit - 0.001);
		assertFalse(run.tryNextBlock());
		assertEquals(4, run.grantedThrough());
		assertEquals(limit, run.reservedRouteLimit());
		run.reportHeadPosition(limit);
		assertTrue(run.tryNextBlock());
	}

	@Test void remoteColorStaysExclusiveAcrossTheChangeOfEndsAndUntilTheReturnTailClears() {
		final Network network = new Network();
		network.connectConflict();
		for (int x : new int[]{180, 140}) network.simulator.railNodes.setSignal(new SignalLocation(node(x), Angle.W), PathSignalConfiguration.EXCLUSIVE);
		final MovementAuthority first = network.arrive();
		final MovementAuthority other = network.begin(network.second);
		assertTrue(first.tryDeparture(130, 210, 210));
		assertTrue(first.tryNextBlock());
		assertFalse(first.tryTurnback(6, 385, 385));
		first.reportHeadPosition(210);
		assertFalse(other.tryNextBlock());
		assertFalse(first.tryTurnback(5, 385, 385));
		assertTrue(first.tryTurnback(6, 385, 385));
		assertTrue(first.tryTurnback(6, 385, 385));
		assertEquals(6, first.grantedThrough());
		assertFalse(other.tryNextBlock());
		first.reportHeadPosition(220);
		assertFalse(other.tryNextBlock());
		first.reportHeadPosition(250);
		assertFalse(other.tryNextBlock());
		assertTrue(first.tryNextBlock());
		first.reportHeadPosition(289.999);
		assertFalse(other.tryNextBlock());
		first.reportHeadPosition(290);
		assertTrue(other.tryNextBlock());
	}

	@Test void turnbackCannotTransferAnotherTrainsColorOnTheSecondBlock() {
		final Network network = new Network();
		SidingPathInputTest.placeOrdinaryRail(network.simulator, 180, 300);
		network.color(140, 180, 8);
		network.color(180, 300, 8);
		network.color(300, 380, 8);
		for (int x : new int[]{180, 140}) network.simulator.railNodes.setSignal(new SignalLocation(node(x), Angle.W), PathSignalConfiguration.EXCLUSIVE);
		final MovementAuthority first = network.arrive();
		final MovementAuthority other = network.begin(network.second);
		assertTrue(first.tryDeparture(130, 210, 210));
		assertTrue(first.tryNextBlock());
		first.reportHeadPosition(210);
		assertTrue(other.tryNextBlock());
		assertFalse(first.tryTurnback(6, 385, 385));
		assertEquals(4, first.grantedThrough());
		assertEquals(1, first.activeUseCount());
		assertTrue(network.rail(180, 210).isPathProtected());
		// The second train's path starts at x=300.
		other.reportHeadPosition(90);
		assertTrue(first.tryTurnback(6, 385, 385));
	}

	@Test void removingAnyApprovedUsePreservesEveryRemainingRailAndColor() {
		final Network network = new Network();
		network.color(0, 80, 5);
		network.color(80, 100, 5);
		final var owner = network.begin(network.first);
		final var block = network.first.siding.getSignalingPlan().routes().endingAt(1);
		assertEquals(3, block.rails().size());
		assertEquals(4, block.lastSectionByResource().size());
		final var locks = new TrainSignaling.ActiveRouteLocks();
		final int[] tailAt = {0, 80, 100};
		final int[][] orders = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
		// Exercise only the committed index. The owner is immaterial for these removal permutations.
		for (int a = 0; a <= 2; a++) for (int b = 0; b <= a; b++) for (int c = 0; c <= b; c++) {
			final int[] firstUnreleased = {a, b, c};
			for (int[] order : orders) {
				final var uses = new TrainSignaling.RouteLockUse[3];
				for (int i = 0; i < 3; i++) {
					uses[i] = new TrainSignaling.RouteLockUse(owner, 1, block);
					locks.register(uses[i]);
					assertFalse(uses[i].releaseThrough(tailAt[firstUnreleased[i]]));
				}
				for (int step = 0; step <= 3; step++) {
					assertEquals(step < 3, locks.contains(block.ordinaryPair()));
					for (final var resource : block.lastSectionByResource().entrySet()) {
						boolean expected = false;
						for (int i = step; i < 3; i++) expected |= firstUnreleased[order[i]] <= resource.getValue();
						assertEquals(expected, resource.getKey().isHeld());
					}
					if (step < 3) locks.release(uses[order[step]]);
				}
			}
		}
	}

	@Test void removingTheLastFollowerDoesNotTakeBackAReassignedPrefix() {
		final Network network = new Network();
		network.color(0, 80, 5);
		final var owner = network.begin(network.first);
		final var plan = network.first.siding.getSignalingPlan();
		final var block = plan.routes().endingAt(1);
		final var locks = new TrainSignaling.ActiveRouteLocks();
		final var leader = new TrainSignaling.RouteLockUse(owner, 1, block);
		final var follower = new TrainSignaling.RouteLockUse(owner, 1, block);
		locks.register(leader);
		assertFalse(leader.releaseThrough(100));
		assertFalse(network.rail(0, 80).isPathProtected());
		locks.register(follower);
		assertTrue(network.rail(0, 80).isPathProtected());
		assertFalse(follower.releaseThrough(80));
		// Compile a second block using just the cleared prefix, with a different exit.
		network.simulator.railNodes.setSignal(new SignalLocation(node(80), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		final var prefix = RouteSequence.compile(network.simulator, plan.vehiclePath(), network.simulator.railNodes.signals()).endingAt(1);
		assertEquals(1, prefix.rails().size());
		for (final var resource : prefix.lastSectionByResource().keySet()) assertFalse(resource.isHeld());
		final var other = new TrainSignaling.RouteLockUse(owner, 1, prefix);
		locks.register(other);
		locks.release(follower);
		assertTrue(network.rail(100, 130).isPathProtected());
		assertFalse(network.rail(80, 100).isPathProtected());
		for (final var resource : prefix.lastSectionByResource().keySet()) assertTrue(resource.isHeld());
		locks.release(leader);
		for (final var resource : prefix.lastSectionByResource().keySet()) assertTrue(resource.isHeld());
		locks.release(other);
		for (final var resource : block.lastSectionByResource().keySet()) assertFalse(resource.isHeld());
	}
}
