package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.data.TrainSignaling.RouteLockUse;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.trainPositionFrames;

final class DifferentSeamsTest {
	@TempDir Path temporaryDirectory;
	private static Position node(int x) { return new Position(x, 0, 0); }

	private static Object field(Object target, String name) throws Exception {
		final var f = target.getClass().getDeclaredField(name);
		f.setAccessible(true);
		return f.get(target);
	}

	// A starts its lap at 560, B at 240. C reaches the same line from a branch and leaves at 800.
	// The eastbound coordinates along the common straight measure metres in the test world.
	private int trial;
	private final class Circuit {
		final Simulator sim = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("trial" + trial++), false);
		final Position[] nodes;
		final Position[] feeders = {new Position(300, 0, 20), new Position(0, 0, 30), new Position(0, 0, -40)};
		final Position branchStop = new Position(170, 0, -40);
		final Vehicle[] services = new Vehicle[3];
		final double[] pathOffset = new double[3];
		final Map<RouteSequence.EndpointPair, List<RouteLockUse>> queues;
		final double circumference;
		final boolean dwell;
		final boolean stopBeyondSeam;
		final int blockedIndex;
		private SignalLocation east(int x) { return new SignalLocation(node(x), Angle.E); }
		final RouteSequence.EndpointPair shared;

		@SuppressWarnings("unchecked")
		Circuit(int merge, boolean dwell, int platformStart, int stopBeyondSeamAt) throws Exception {
			stopBeyondSeam = stopBeyondSeamAt != 0;
			final boolean shortApproach = stopBeyondSeamAt == 360;
			final int entrance = shortApproach ? 280 : 400;
			final int platformEnd = shortApproach ? 360 : 560;
			this.blockedIndex = stopBeyondSeam ? 5 : platformStart < 520 ? 4 : 6;
			this.shared = new RouteSequence.EndpointPair(east(entrance), false, east(blockedIndex == 4 ? platformStart : 800));
			this.dwell = dwell;
			nodes = new Position[]{node(200), node(240), node(merge), node(entrance), node(platformStart), node(platformEnd), node(800),
					new Position(850, 0, 50), new Position(800, 0, 100), new Position(140, 0, 100), new Position(90, 0, 50), node(140), node(200)};
			final Angle[] directions = {Angle.E, Angle.E, Angle.E, Angle.E, Angle.E, Angle.E, Angle.E, Angle.S, Angle.W, Angle.W, Angle.N, Angle.E, Angle.E};
			double length = 0;
			for (int i = 0; i < nodes.length - 1; i++) {
				if (i == 0 || i == 4) {
					SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(i == 0 ? 200 : platformStart, i == 0 ? 240 : platformEnd, false));
				} else {
					SidingPathInputTest.place(sim, Rail.newRail(nodes[i], directions[i], nodes[i + 1], directions[i + 1].getOpposite(), Rail.Shape.QUADRATIC,
							0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
							80, 80, false, false, true, false, true, TransportMode.TRAIN));
				}
				length += rail(i).railMath.getLength();
			}
			circumference = length;
			if (shortApproach) feeders[0] = new Position(130, 0, 20);
			feeder(feeders[0], new Position(shortApproach ? 210 : 380, 0, 20), nodes[4]);
			feeder(feeders[1], new Position(80, 0, 30), nodes[0]);
			TrainSimulationTestSupport.approach(sim, -40, 170);
			TrainSimulationTestSupport.connect(sim, branchStop, nodes[2]);
			TrainSimulationTestSupport.connect(sim, node(800), node(920));
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(920, 960, false));
			for (int i : stopBeyondSeam ? new int[]{5, 6, 7, 9, 11} : platformStart < 520 ? new int[]{3, 4, 6, 7, 9, 11} : new int[]{3, 6, 7, 9, 11}) {
				final SignalLocation signal = new SignalLocation(nodes[i], directions[i]);
				sim.railNodes.setSignal(signal, PathSignalConfiguration.MOVING_BLOCK);
			}
			final var color = new SignalModification(nodes[blockedIndex], nodes[blockedIndex + 1], false);
			color.putColorToAdd(11);
			rail(blockedIndex).applyModification(color);
			((Data) sim).setCurrentMillis(1000);
			queues = (Map<RouteSequence.EndpointPair, List<RouteLockUse>>) field(field(sim.trainSignaling, "activeRouteLocks"), "movingBlockSequences");
		}

		void feeder(Position start, Position end, Position merge) {
			SidingPathInputTest.place(sim, Rail.newSidingRail(start, Angle.E, end, Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TransportMode.TRAIN));
			TrainSimulationTestSupport.connect(sim, end, merge);
		}

		Platform platform(Position position) {
			return sim.platforms.stream().filter(p -> p.containsPos(position)).findFirst().orElseThrow();
		}

		Rail rail(int index) { return Data.tryGet(sim.positionsToRail, nodes[index], nodes[index + 1]); }

		Vehicle train(int service, long departure) throws Exception {
			final boolean repeat = service < 2;
			final int seam = service == 0 ? 5 : 1;
			final Position start = feeders[service];
			final Platform platform = platform(repeat ? nodes[seam] : branchStop);
			platform.setDwellTime(10000);
			final Siding siding = sim.sidings.stream().filter(s -> s.containsPos(start)).findFirst().orElseThrow();
			final Depot.Fields fields = new Depot.Fields();
			fields.id = service + 100;
			fields.transportMode = TransportMode.TRAIN;
			final Depot depot = new Depot(fields, sim);
			depot.setUsePathBasedSignaling(true);
			depot.setRepeatInfinitely(repeat);
			depot.setUseRealTime(true);
			((SidingCommon) siding).bindArea(depot);
			siding.setVehicleCars(TrainSimulationTestSupport.fourCarMTrainMini());
			siding.setMaxVehicles(1);
			siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDelayedVehicleReduceDwellTimePercentage(0);
			siding.setEarlyVehicleIncreaseDwellTime(false);
			final Platform terminal = platform(node(960));
			terminal.setDwellTime(1800000);
			if (repeat) {
				for (int j = 0; j < nodes.length - 1; j++) {
					final int i = (seam + j) % (nodes.length - 1);
					final boolean station = stopBeyondSeam ? i == 4 : i + 1 == seam;
					depot.getPath().add(new PathData(rail(i), station ? platform(nodes[i + 1]).getId() : 0,
							station && dwell ? 10000 : 0, station ? 1 : 0, nodes[i], nodes[i + 1]));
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
			assertEquals(SidingSignalingPlan.SignalingMode.PATH_BASED, siding.getSignalingPlan().mode());
			siding.startGeneratingDepartures();
			assertTrue(siding.addDeparture(departure));
			siding.simulateVehicles(50, null);
			final var vehicles = new ObjectArrayList<Vehicle>();
			siding.iterateVehicles(vehicles::add);
			final Vehicle train = vehicles.getFirst();
			train.simulate(50, trainPositionFrames(sim), null);
			services[service] = train;
			final var layout = siding.getSignalingPlan().vehiclePath();
			if (repeat) pathOffset[service] = layout.path().get(layout.repeatStartIndex()).getStartDistance() - nodes[seam].getX();
			else pathOffset[service] = layout.path().stream().filter(t -> t.getRail() == rail(3)).findFirst().orElseThrow().getStartDistance() - 400;
			return train;
		}

		double head(Vehicle train) { return TrainSimulationTestSupport.readVehicleNumber(train, "railProgress"); }
		MovementAuthority authority(Vehicle train) { return sim.trainSignaling.authorityFor(train); }

		double location(int service) {
			final double position = head(services[service]) - pathOffset[service];
			return service < 2 && position >= 140 + circumference ? position - circumference : position;
		}

		int index(RouteLockUse use) {
			for (int i = 0; i < services.length; i++) if (use.owner == authority(services[i])) return i;
			throw new AssertionError();
		}

		String order() {
			final StringBuilder text = new StringBuilder();
			for (RouteLockUse use : queues.getOrDefault(shared, List.of())) text.append("ABC".charAt(index(use))).append(use.exitBoundarySequenceNumber);
			return text.toString();
		}

		void tick(boolean holdExit) throws Exception {
			if (holdExit) rail(blockedIndex).blockRail(LongArrayList.of(11));
			TrainSimulationTestSupport.tickSimulator(sim, 50);
		}
	}

	@Test void branchTrainJoinsInTheMiddleOrAtTheBackAndClearsTheJunction() throws Exception {
		checkBranchTrainOrder(false);
	}

	@Test void aContinuousColorCanFollowThreeTrainsAcrossDifferentSeams() throws Exception {
		checkBranchTrainOrder(true);
	}

	private void checkBranchTrainOrder(boolean colored) throws Exception {
		for (boolean dwell : new boolean[]{false, true}) {
			for (long departure : new long[]{61050, 124050}) {
				final Circuit line = new Circuit(340, dwell, 520, 0);
				if (colored) {
					for (int section = 3; section <= 5; section++) {
						final var group = new SignalModification(line.nodes[section], line.nodes[section + 1], false);
						group.putColorToAdd(7);
						line.rail(section).applyModification(group);
					}
				}
				final Vehicle first = line.train(0, 1050);
				final Vehicle second = line.train(1, 21050);
				final Vehicle branch = line.train(2, departure);
				final boolean middle = departure == 61050;
				final String expected = middle ? "A6C3B7" : "A6B7C3";
				boolean early = false, queued = false, diverged = false, rejoined = false;
				final int lastBlockedTick = middle ? 3380 : 4100;
				for (int tick = 1; tick <= 6800; tick++) {
					line.tick(tick >= 1320 && tick <= lastBlockedTick);
					final String sequence = line.order();
					if (sequence.equals(expected)) {
						if (line.location(middle ? 1 : 2) < 400) early = true;
						if (tick == lastBlockedTick) {
							assertEquals(792, line.location(0), 1E-6);
							assertEquals(744, line.location(middle ? 2 : 1), 1E-6);
							assertEquals(696, line.location(middle ? 1 : 2), 1E-6);
							if (colored) assertTrue(line.rail(3).isPathProtected());
							queued = true;
						}
					}
					if (tick >= 1900) {
						for (int i = 0; i < 3; i++) for (int j = i + 1; j < 3; j++) {
							final double x = line.location(i), y = line.location(j);
							if (x >= 340 && x <= 800 && y >= 340 && y <= 800) assertTrue(Math.abs(x - y) >= 48 - 1E-6);
						}
					}
					if (line.authority(branch) != null && line.authority(branch).grantedThrough() >= 4) {
						assertTrue(queued);
						assertFalse(sequence.contains("A6"));
						if (!middle) assertFalse(sequence.contains("B7"));
						if (!diverged) assertTrue(line.location(0) >= 840);
						diverged = true;
					}
					if (middle && sequence.contains("C3") && sequence.contains("B7")) {
						assertEquals(7, line.authority(second).grantedThrough());
					}
					if (diverged && sequence.equals("A11B12")) {
						assertTrue(first.completedLaps() >= 1);
						if (second.completedLaps() >= 2) rejoined = true;
					}
				}
				assertTrue(early && queued && diverged && rejoined);
				assertEquals(960, line.location(2), 1E-6);
			}
		}
	}

	@Test void shortCommonApproachCountsTowardTheGapOnlyAfterTheTailEnters() throws Exception {
		// [merge node, signal after 400, branch grant, branch head].
		for (int[] example : new int[][]{{340, 447, 1, 0}, {340, 448, 3, 392}, {399, 454, 2, 392}, {399, 455, 3, 399}, {398, 454, 3, 398}}) {
			final Circuit line = new Circuit(example[0], false, example[1], 0);
			line.train(0, 1050);
			line.train(1, 21050);
			final Vehicle branch = line.train(2, 34050);
			for (int tick = 1; tick <= 2600; tick++) line.tick(tick >= 760);
			assertEquals(example[1] - 8, line.location(1), 1E-6);
			assertEquals(example[2], line.authority(branch).grantedThrough());
			assertEquals(example[2] == 3 ? "B2C3" : "B2", line.order());
			if (example[2] > 1) assertEquals(example[3], line.location(2), 1E-6);
			for (int tick = 0; tick < 1750; tick++) line.tick(false);
			assertEquals(960, line.location(2), 1E-6);
		}
	}

	@Test void plannedStopOnFirstSignalAfterSeamDoesNotAcquireDepartureEarlyOrStopShort() throws Exception {
		// An early request can come from either side of the seam. Exercise both station distances.
		for (int station : new int[]{560, 360}) for (boolean hold : new boolean[]{false, true}) {
			final Circuit line = station == 560 ? new Circuit(340, true, 520, 560) : new Circuit(260, true, 320, 360);
			final Vehicle train = line.train(1, 1050);
			final double platformEnd = train.getVehicleExtraData().immutablePath.stream()
					.filter(section -> section.getRail() == line.rail(4)).findFirst().orElseThrow().getEndDistance();
			int visits = 0, arrivalTick = 0;
			boolean atPlatform = false;
			for (int tick = 1; tick <= 31000; tick++) {
				final double position = line.location(1);
				final boolean approaching = !atPlatform && position > 240 && position < station && tick - arrivalTick > 220;
				line.tick(hold && (approaching || atPlatform && tick - arrivalTick <= 230));
				if (Math.abs(line.location(1) - station) < 1E-5) {
					if (!atPlatform) {
						atPlatform = true;
						arrivalTick = tick;
						assertEquals(platformEnd, line.head(train));
						assertEquals(platformEnd, line.authority(train).reservedRouteLimit());
						assertEquals(1 + 5L * visits, line.authority(train).grantedThrough());
						visits++;
					}
				} else atPlatform = false;
			}
			assertTrue(visits >= 15);
		}
	}

	@Test void sameTickMergeHasOneWinnerAndNoSubsequentQueueJump() throws Exception {
		for (boolean reverse : new boolean[]{false, true}) {
			final Circuit line = new Circuit(340, false, 520, 0);
			line.train(0, 1050);
			final Vehicle loop = line.train(1, 21050);
			final Vehicle branch = line.train(2, 90100);
			if (reverse) {
				final var order = List.copyOf(line.sim.sidings);
				line.sim.sidings.clear();
				line.sim.sidings.addAll(order.reversed());
			}
			for (int tick = 1; tick <= 4400; tick++) {
				line.tick(tick >= 1320 && tick <= 3380);
				if (tick == 2107) {
					assertEquals(reverse ? 5 : 6, line.authority(loop).grantedThrough());
					assertEquals(reverse ? 2 : 1, line.authority(branch).grantedThrough());
				}
				if (tick == 3300) assertEquals(reverse ? "A6C3B7" : "A6B7C3", line.order());
			}
			assertEquals(960, line.location(2), 1E-6);
		}
	}
}
