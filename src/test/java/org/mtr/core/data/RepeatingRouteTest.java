package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.trainPositionFrames;

final class RepeatingRouteTest {
	@TempDir Path temporaryDirectory;
	private static Position node(int x) { return new Position(x, 0, 0); }

	private int ringTrial;

	private final class Circuit {
		final Simulator sim;
		final int platformStart;
		final Position[] nodes;
		final Angle[] directions = {Angle.E, Angle.E, Angle.E, Angle.S, Angle.W, Angle.W, Angle.N, Angle.E, Angle.E, Angle.E};
		final Platform platform;
		final double circumference;
		boolean through;
		final java.util.Map<Vehicle, RouteSequence> publishedRoutes = new java.util.IdentityHashMap<>();

		Circuit(int platformLength, int... signals) {
			sim = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("ring" + ringTrial++), false);
			platformStart = 240 - platformLength;
			nodes = new Position[]{node(240), node(295), node(500), new Position(550, 0, 50), new Position(500, 0, 100),
					new Position(140, 0, 100), new Position(90, 0, 50), node(140), node(platformStart), node(240)};
			for (int i = 0; i < 8; i++) {
				SidingPathInputTest.place(sim, Rail.newRail(nodes[i], directions[i], nodes[i + 1], directions[i + 1].getOpposite(), Rail.Shape.QUADRATIC,
						0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
						80, 80, false, false, true, false, true, TransportMode.TRAIN));
			}
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(platformStart, 240, false));
			platform = sim.platforms.iterator().next();
			platform.setDwellTime(10000);

			feeder(20);
			feeder(40);
			TrainSimulationTestSupport.connect(sim, node(500), node(620));
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(620, 660, false));
			for (int i : signals) {
				final SignalLocation signal = new SignalLocation(nodes[i], directions[i]);
				sim.pathSignals.add(signal);
				sim.movingBlockEntrances.add(signal);
			}
			double distance = 0;
			for (int i = 0; i < 9; i++) distance += rail(i).railMath.getLength();
			circumference = distance;
			((Data) sim).setCurrentMillis(1000);
		}

		void color(int index) {
			final var color = new SignalModification(nodes[index], nodes[index + 1], false);
			color.putColorToAdd(index + 10);
			rail(index).applyModification(color);
		}

		Rail rail(int index) { return Data.tryGet(sim.positionsToRail, nodes[index], nodes[index + 1]); }

		void feeder(int z) {
			final Position start = new Position(0, 0, z);
			final Position end = new Position(80, 0, z);
			SidingPathInputTest.place(sim, Rail.newSidingRail(start, Angle.E, end, Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TransportMode.TRAIN));
			TrainSimulationTestSupport.connect(sim, end, node(platformStart));
		}

		Vehicle train(int z, long departure) throws Exception {
			return train(z, departure, true);
		}

		Vehicle train(int z, long departure, boolean repeat) throws Exception {
			final Position start = new Position(0, 0, z);
			final Siding siding = sim.sidings.stream().filter(s -> s.containsPos(start)).findFirst().orElseThrow();
			final Depot.Fields fields = new Depot.Fields();
			fields.id = z + 100;
			fields.transportMode = TransportMode.TRAIN;
			final Depot depot = new Depot(fields, sim);
			depot.setRepeatInfinitely(repeat);
			depot.setUseRealTime(true);
			((SidingCommon) siding).bindArea(depot);
			siding.setVehicleCars(TrainSimulationTestSupport.fourCarMTrainMini());
			siding.setMaxVehicles(1);
			siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDelayedVehicleReduceDwellTimePercentage(0);
			siding.setEarlyVehicleIncreaseDwellTime(false);
			final Platform terminal = sim.platforms.stream().filter(p -> p.containsPos(node(660))).findFirst().orElseThrow();
			terminal.setDwellTime(30000);
			if (repeat) {
				for (int i = 0; i < 9; i++) {
					depot.getPath().add(new PathData(rail(i), i == 8 ? platform.getId() : 0,
							i == 8 && !through ? 10000 : 0, i == 8 ? 1 : 0, nodes[i], nodes[i + 1]));
				}
			} else {
				final var search = ObjectArrayList.of(new SidingPathFinder<>(sim, platform, terminal, 0));
				for (int j = 0; j < 100 && !search.isEmpty(); j++) {
					SidingPathFinder.findPathTick(depot.getPath(), search, 0, () -> {}, (startSaved, endSaved) -> fail("No finite path"));
				}
				assertTrue(search.isEmpty());
			}
			depot.writePathCache();
			siding.init();
			siding.generateRoute(platform, repeat ? null : terminal, 1, 0);
			for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) siding.tick();
			assertNotNull(siding.getSignalingPlan());
			assertEquals(SidingSignalingPlan.Status.PATH_BASED, siding.getSignalingPlan().status());
			siding.startGeneratingDepartures();
			assertTrue(siding.addDeparture(departure));
			siding.simulateVehicles(50, null);
			final var vehicles = new ObjectArrayList<Vehicle>();
			siding.iterateVehicles(vehicles::add);
			final Vehicle train = vehicles.getFirst();
			train.simulate(50, trainPositionFrames(sim), null);
			publishedRoutes.put(train, siding.getSignalingPlan().routes());
			return train;
		}

		double head(Vehicle train) { return TrainSimulationTestSupport.readVehicleNumber(train, "railProgress"); }
		MovementAuthority authority(Vehicle train) { return sim.trainSignaling.authorityFor(train); }
		double position(Vehicle train) {
			return head(train) - train.getVehicleExtraData().immutablePath.get(2).getEndDistance();
		}

		boolean active(Vehicle vehicle, long number) {
			final MovementAuthority run = authority(vehicle);
			return run != null && run.grantedThrough() >= number && run.grantedThrough() - run.activeUseCount() < number;
		}

		boolean sharing(Vehicle leader, Vehicle follower) {
			final MovementAuthority one = authority(leader);
			final MovementAuthority two = authority(follower);
			if (one == null || two == null) return false;
			for (long n = one.grantedThrough(); active(leader, n); n--) {
				final var block = publishedRoutes.get(leader).endingAt(n);
				if (!block.allowsFollowing()) continue;
				for (long m = two.grantedThrough(); active(follower, m); m--) {
					final var other = publishedRoutes.get(follower).endingAt(m);
					if (block.endpoints().equals(other.endpoints()) && block.sameRails(other)) return true;
				}
			}
			return false;
		}

		void tick() throws Exception { TrainSimulationTestSupport.tickSimulator(sim, 50); }
	}

	@Test void actualTailAndSharedOccupancySurviveRepeatedReturns() throws Exception {
		for (int[] signals : new int[][]{{0, 2, 5}, {2, 5}, {0, 2}}) {
			final Circuit line = new Circuit(20, signals);
			final Vehicle first = line.train(20, 1050);
			final Vehicle second = line.train(40, 13050);
			int firstLaps = 0, secondLaps = 0;
			boolean sharedAfterWrap = false;
			for (int i = 1; i <= 7200; i++) {
				final double before = line.head(first), behind = line.head(second);
				line.tick();
				if (line.head(first) < before) {
					firstLaps++;
					// The platform accounts for only half the body. The rest must be on the loop.
					final var frame = trainPositionFrames(line.sim).getLast();
					final var tail = Data.tryGet(frame, line.nodes[7], line.nodes[8]);
					assertNotNull(tail);
					assertEquals(60 + line.position(first), tail.getClosestOverlap(0, 80, false, second.getId()), 1E-5);
					final var feeder = Data.tryGet(frame, new Position(80, 0, 20), node(220));
					assertTrue(feeder == null || feeder.getClosestOverlap(0, 200, false, second.getId()) < 0);
				}
				if (line.head(second) < behind) secondLaps++;
				if (line.position(first) >= 0 && line.position(second) >= 0) {
					final double distance = Math.abs(line.position(first) - line.position(second));
					assertTrue(Math.min(distance, line.circumference - distance) >= 48 - 1E-6);
				}
				if (firstLaps >= 2 && secondLaps >= 2 && line.sharing(first, second)) sharedAfterWrap = true;
			}
			assertTrue(firstLaps >= 4 && secondLaps >= 4);
			assertTrue(sharedAfterWrap);
		}
	}

	@Test void followingDistanceMustSeeThroughTheSeam() throws Exception {
		final Circuit line = new Circuit(20, 0, 1, 2, 5);
		line.color(1);
		line.through = true;
		final Vehicle first = line.train(20, 1050);
		final Vehicle second = line.train(40, 13050);
		for (int i = 1; i <= 3000; i++) {
			if (i > 1000) line.rail(1).blockRail(LongArrayList.of(11));
			line.tick();
		}
		assertTrue(line.sharing(first, second));
		assertEquals(47, line.position(first), 1E-6);
		assertEquals(line.circumference - 1, line.position(second), 1E-6);
		for (int i = 0; i < 2100; i++) line.tick();
		assertTrue(line.authority(second).completedLaps() >= 1);
	}

	@Test void aFiniteRunCanFollowTheThirdPassAndLeaveAtTheJunction() throws Exception {
		final Circuit line = new Circuit(20, 0, 2, 5);
		line.color(2);
		final Vehicle loop = line.train(20, 1050);
		final Vehicle finite = line.train(40, 119050, false);
		boolean joined = false, cleared = false;
		for (int i = 1; i <= 4300; i++) {
			if (i >= 2640 && i <= 3760) line.rail(2).blockRail(LongArrayList.of(12));
			line.tick();
			if (line.active(loop, 8) && line.active(finite, 2)) {
				assertTrue(line.sharing(loop, finite));
				assertEquals(2, line.authority(finite).grantedThrough());
				assertEquals(2, line.authority(loop).completedLaps());
				joined = true;
			}
			if (joined && line.authority(finite).grantedThrough() > 2) {
				// The finite run cannot take its own exit until the leader has cleared the common track.
				assertFalse(line.active(loop, 8));
				if (line.position(finite) > 301) {
					cleared = true;
					break;
				}
			}
		}
		assertTrue(joined && cleared);
	}

	@Test void enablingSharingNeverAllowsASecondClaimOnOnesOwnCircuit() throws Exception {
		final Circuit line = new Circuit(20, 0);
		final Vehicle first = line.train(20, 1050);
		for (int i = 0; i < 2200; i++) line.tick();
		assertEquals(1, line.authority(first).grantedThrough());
		assertEquals(0, line.position(first), 1E-6);
		assertFalse(line.authority(first).tryNextBlock());
		assertFalse(line.rail(0).isPathProtected());
	}
}
