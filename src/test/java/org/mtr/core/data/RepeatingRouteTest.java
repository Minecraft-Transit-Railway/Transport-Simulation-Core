package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class RepeatingRouteTest {
	@TempDir Path temporaryDirectory;
	private static Position node(int x) { return new Position(x, 0, 0); }

	private int ringTrial;

	final class Circuit {
		final Simulator sim;
		final int platformStart;
		final SidingSignalingPlan.SignalingMode expectedMode;
		final Position[] nodes;
		final Angle[] directions = {Angle.E, Angle.E, Angle.E, Angle.S, Angle.W, Angle.W, Angle.N, Angle.E, Angle.E, Angle.E};
		final Platform platform;
		final double circumference;
		boolean through;
		boolean unrollFirstLap;

		Circuit(int platformLength, int... signals) {
			sim = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("ring" + ringTrial++), false);
			platformStart = 240 - platformLength;
			expectedMode = signals.length == 0 ? SidingSignalingPlan.SignalingMode.SIMPLE : SidingSignalingPlan.SignalingMode.PATH_BASED;
			nodes = new Position[]{node(240), node(295), node(500), new Position(550, 0, 50), new Position(500, 0, 100),
					new Position(140, 0, 100), new Position(90, 0, 50), node(140), node(platformStart), node(240)};
			for (int i = 0; i < 8; i++) placeTrack(i, 80);
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(platformStart, 240, false));
			platform = sim.platforms.iterator().next();
			platform.setDwellTime(10000);

			feeder(20);
			feeder(40);
			TrainSimulationTestSupport.connect(sim, node(500), node(620));
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(620, 660, false));
			for (int i : signals) {
				final SignalLocation signal = new SignalLocation(nodes[i], directions[i]);
				sim.railNodes.setSignal(signal, PathSignalConfiguration.MOVING_BLOCK);
			}
			double distance = 0;
			for (int i = 0; i < 9; i++) distance += rail(i).railMath.getLength();
			circumference = distance;
			((Data) sim).setCurrentMillis(1000);
		}

		void placeTrack(int index, int speedKilometersPerHour) {
			SidingPathInputTest.place(sim, Rail.newRail(nodes[index], directions[index], nodes[index + 1], directions[index + 1].getOpposite(), Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					speedKilometersPerHour, speedKilometersPerHour, false, false, true, false, true, TransportMode.TRAIN));
		}

		// These spacing tests need a fixed obstruction beyond the seam, even in busy traffic.
		void makeExitExclusive() {
			color(1);
			sim.railNodes.setSignal(new SignalLocation(nodes[1], directions[1]), PathSignalConfiguration.EXCLUSIVE);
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

		Siding generateSiding(int z, boolean repeat, boolean usePathBasedSignaling) {
			final Position start = new Position(0, 0, z);
			final Siding siding = sim.sidings.stream().filter(s -> s.containsPos(start)).findFirst().orElseThrow();
			final Depot.Fields fields = new Depot.Fields();
			fields.id = z + 100;
			fields.transportMode = TransportMode.TRAIN;
			final Depot depot = new Depot(fields, sim);
			depot.setUsePathBasedSignaling(usePathBasedSignaling);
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
				// Keep the same track geometry but move the wrap to the end of a second lap.
				if (unrollFirstLap) depot.getPath().addAll(new ObjectArrayList<>(depot.getPath()));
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
			return siding;
		}

		Vehicle train(int z, long departure, boolean repeat) throws Exception {
			final Siding siding = generateSiding(z, repeat, expectedMode == SidingSignalingPlan.SignalingMode.PATH_BASED);
			assertEquals(expectedMode, siding.getSignalingPlan().mode());
			siding.startGeneratingDepartures();
			assertTrue(siding.addDeparture(departure));
			siding.simulateVehicles(50, null);
			final var vehicles = new ObjectArrayList<Vehicle>();
			siding.iterateVehicles(vehicles::add);
			final Vehicle train = vehicles.getFirst();
			train.simulate(50, trainPositionFrames(sim), null);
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
				final var block = one.blockAt(n);
				if (!block.allowsFollowing()) continue;
				for (long m = two.grantedThrough(); active(follower, m); m--) {
					final var other = two.blockAt(m);
					if (block.endpoints().equals(other.endpoints()) && block.hasSameRailsAndResources(other)) return true;
				}
			}
			return false;
		}

		// Only the colored dummy link connects the two services. Their trains never share a rail.
		void connectRemoteSiding(Position from, Position to) {
			final Position start = new Position(0, 0, -40);
			final Position end = new Position(80, 0, -40);
			TrainSimulationTestSupport.approach(sim, -40);
			TrainSimulationTestSupport.connect(sim, new Position(130, 0, -40), node(1080));
			SidingPathInputTest.place(sim, SidingPathInputTest.savedRail(1080, 1120, false));
			TrainSimulationTestSupport.connect(sim, start, from);
			sim.railNodes.setSignal(new SignalLocation(end, Angle.E), PathSignalConfiguration.EXCLUSIVE);
			for (Position[] pair : new Position[][]{{start, end}, {start, from}, {from, to}}) {
				final SignalModification color = new SignalModification(pair[0], pair[1], false);
				color.putColorToAdd(7);
				Data.tryGet(sim.positionsToRail, pair[0], pair[1]).applyModification(color);
			}
		}

		Vehicle remoteTrain(int departureStep) throws Exception {
			final Vehicle train = TrainSimulationTestSupport.schedule(sim, -40, 1000L + 50L * departureStep, 130, 1120);
			train.simulate(50, trainPositionFrames(sim), null);
			return train;
		}

		void tick() throws Exception { TrainSimulationTestSupport.tickSimulator(sim, 50); }
	}

	@Test void automaticThroughTrainIgnoresTheEndMarkerAtBothStepSizes() throws Exception {
		for (int stepMillis : new int[]{50, 1000}) {
			final Circuit line = new Circuit(40, 2, 5);
			line.through = true;
			final Vehicle train = line.train(20, 1050);
			for (int time = 0; time < 120000 && train.completedLaps() == 0; time += stepMillis) tickSimulator(line.sim, stepMillis);
			assertEquals(1, train.completedLaps());
			assertEquals(80, train.speedMetersPerMillisecond() * 3600, 1E-6);
		}
	}

	@Test void realSpeedRestrictionsMatchTheSameLineWithoutASeam() throws Exception {
		for (int stepMillis : new int[]{50, 1000}) {
			compareApproachToSpeedRestriction(stepMillis, 0, 40);
			// The second rail begins 55 m past the seam. Braking from 80 to 20 km/h takes about 58 m.
			compareApproachToSpeedRestriction(stepMillis, 1, 20);
		}
	}

	private void compareApproachToSpeedRestriction(int stepMillis, int slowRail, int speedLimit) throws Exception {
		final Circuit loop = new Circuit(40, 2, 5);
		final Circuit control = new Circuit(40, 2, 5);
		control.unrollFirstLap = true;
		for (Circuit line : new Circuit[]{loop, control}) {
			line.through = true;
			line.placeTrack(slowRail, speedLimit);
		}
		final Vehicle train = loop.train(20, 1050);
		final Vehicle reference = control.train(20, 1050);
		boolean brakingBeforeSeam = false;
		for (int time = 0; time < 150000; time += stepMillis) {
			tickSimulator(loop.sim, stepMillis);
			tickSimulator(control.sim, stepMillis);
			final double progress = loop.position(train) + train.completedLaps() * loop.circumference;
			assertEquals(control.position(reference), progress, 1E-6);
			assertEquals(reference.speedMetersPerMillisecond(), train.speedMetersPerMillisecond(), 1E-9);
			if (progress < loop.circumference - 65) continue;
			final double target = train.getVehicleExtraData().getSpeedTarget();
			assertEquals(reference.getVehicleExtraData().getSpeedTarget(), target, 1E-9);
			if (train.completedLaps() == 0 && train.getVehicleExtraData().getPowerLevel() < 0) {
				assertEquals(speedLimit, target * 3600, 1E-6);
				brakingBeforeSeam = true;
			}
			if (progress >= loop.circumference + (slowRail == 0 ? 0 : loop.rail(0).railMath.getLength())) {
				assertEquals(1, train.completedLaps());
				assertEquals(0, reference.completedLaps());
				assertEquals(speedLimit, target * 3600, 1E-6);
				if (stepMillis == 50) assertTrue(brakingBeforeSeam);
				return;
			}
		}
		fail("Train did not reach the restriction");
	}

	@Test void driverCanPassTheSeamPlatformAndHandBackTheNextStopToAto() throws Exception {
		final Circuit line = new Circuit(40, 2, 5);
		final var train = manualTrain(line.sim, line.generateSiding(20, true, true));
		driverAction(train, DriverAction.POWER);
		line.tick();
		final var authority = line.authority(train);
		assertNotNull(authority);
		for (int i = 0; i < 2000 && train.completedLaps() == 0; i++) {
			line.tick();
			assertTrue(train.isMoving(), "Unexpected stop at " + train.headPosition());
		}
		assertEquals(1, train.completedLaps());
		assertTrue(train.getVehicleExtraData().getIsCurrentlyManual());
		driverAction(train, DriverAction.DOORS_OR_ATO);
		for (int i = 0; i < 2000 && train.isMoving(); i++) line.tick();
		assertFalse(train.isMoving());
		assertEquals(train.getVehicleExtraData().getTotalDistance(), train.headPosition());
		assertEquals(1, train.completedLaps());
		assertSame(authority, line.authority(train));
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
		line.makeExitExclusive();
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
		assertTrue(second.completedLaps() >= 1);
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
				assertEquals(2, loop.completedLaps());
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

	@Test void aFeederSignalCannotDispatchAnUnsignaledRepeat() throws Exception {
		final Circuit line = new Circuit(40);
		line.sim.railNodes.setSignal(new SignalLocation(new Position(80, 0, 20), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		final Siding siding = line.generateSiding(20, true, true);
		final var plan = siding.getSignalingPlan();
		assertEquals(1, plan.signalPassages().size());
		assertEquals("no_repeat_boundary", plan.errorKey());
		assertEquals(SidingSignalingPlan.SignalingMode.PATH_BASED, plan.mode());
		assertEquals("no_repeat_boundary", siding.getArea().getGenerationErrors().getFirst().getKey());
		assertEquals(DepotCommon.GenerationResult.FAILED, siding.getArea().getGenerationResult());
		assertFalse(siding.addDeparture(1050));
		siding.simulateVehicles(50, null);
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		final Vehicle train = vehicles.getFirst();
		assertFalse(train.tryStartUp(0, 1050, trainPositionFrames(line.sim)));
		line.tick();
		assertFalse(train.getIsOnRoute());
		assertNull(line.authority(train));
	}

	@Test void simpleTrainReportsThePreviousLapInsteadOfTheDepotApproach() throws Exception {
		final Circuit line = new Circuit(20);
		line.color(7);
		final Vehicle train = line.train(20, 1050);
		int returns = 0;
		for (int i = 0; i < 3500; i++) {
			final double before = line.head(train);
			line.tick();
			if (line.head(train) >= before) continue;
			returns++;
			assertEquals(returns, train.completedLaps());
			final var frame = trainPositionFrames(line.sim).getLast();
			final var tail = Data.tryGet(frame, line.nodes[7], line.nodes[8]);
			assertNotNull(tail);
			assertEquals(60 + line.position(train), tail.getClosestOverlap(0, 80, false, -1), 1E-5);
			assertNull(Data.tryGet(frame, new Position(80, 0, 20), line.nodes[8]));
			line.tick(); // The old reservation alone would hide the loss on the wrap step.
			assertTrue(line.rail(7).isBlocked(-1, Rail.BlockReservation.DO_NOT_RESERVE));
		}
		assertTrue(returns >= 2);
	}

	@Test void remoteColorFollowsTheRealTailOnly() throws Exception {
		for (boolean onLoop : new boolean[]{true, false}) {
			final Circuit line = new Circuit(20);
			line.connectRemoteSiding(onLoop ? line.nodes[7] : new Position(80, 0, 20), line.nodes[8]);
			final Vehicle train = line.train(20, 1050);
			final Vehicle remote = line.remoteTrain(1711);
			for (int step = 1; step <= 1800; step++) {
				line.tick();
				if (step == 1711) {
					assertEquals(1, train.completedLaps());
					assertTrue(line.position(train) < 20);
					assertEquals(onLoop, line.authority(remote) == null);
				}
				if (onLoop && train.completedLaps() > 0 && line.position(train) < 20) assertNull(line.authority(remote));
			}
			assertNotNull(line.authority(remote));
		}
	}

	@Test void simpleRestartWaitsAtTheSeamForAnExistingRemoteLock() throws Exception {
		final Circuit line = new Circuit(60);
		line.connectRemoteSiding(line.nodes[1], line.nodes[0]);
		final Vehicle train = line.train(20, 1050);
		final Vehicle remote = line.remoteTrain(1597);
		boolean waited = false;
		for (int step = 1; step <= 1900; step++) {
			line.tick();
			if (step == 1597) assertNotNull(line.authority(remote));
			if (line.rail(0).isPathProtected()) {
				assertEquals(0, train.completedLaps());
				assertEquals(line.circumference, line.position(train), 1E-7);
				if (step > 1707) waited = true;
			}
		}
		assertTrue(waited);
		assertEquals(1, train.completedLaps());
		assertTrue(line.position(train) > 0);
	}

	@Test void simpleRestartProtectsTheFirstRailInTheSameStepWithoutDwell() throws Exception {
		final Circuit line = new Circuit(20);
		line.through = true;
		line.connectRemoteSiding(line.nodes[1], line.nodes[0]);
		final Vehicle train = line.train(20, 1050);
		final Vehicle remote = line.remoteTrain(1516);
		for (int step = 1; step <= 1750; step++) {
			line.tick();
			if (step == 1516) {
				assertEquals(1, train.completedLaps());
				assertTrue(line.position(train) > 0 && line.position(train) < 0.01);
			}
			// 55 m first rail + 40 m train length.
			if (train.completedLaps() > 0 && line.position(train) < 95) assertNull(line.authority(remote));
		}
		assertNotNull(line.authority(remote));
	}

	@Test void onlyARealBoundaryCutsAContinuousColorAtTheSeam() throws Exception {
		for (boolean signal : new boolean[]{false, true}) for (boolean colored : new boolean[]{false, true}) {
			final Circuit line = new Circuit(20, signal ? new int[]{0, 1, 2, 5} : new int[]{1, 2, 5});
			line.through = true;
			line.makeExitExclusive();
			if (colored) for (int section : new int[]{8, 0}) {
				final SignalModification color = new SignalModification(line.nodes[section], line.nodes[section + 1], false);
				color.putColorToAdd(7);
				line.rail(section).applyModification(color);
			}
			final Vehicle first = line.train(20, 1050);
			final Vehicle second = line.train(40, 13050);
			double closest = Double.POSITIVE_INFINITY;
			for (int step = 1; step <= 5700; step++) {
				if (step > 2000 && step < 4200) line.rail(1).blockRail(LongArrayList.of(11));
				line.tick();
				final double a = line.position(first), b = line.position(second);
				if (a >= 0 && b >= 0) {
					final double separation = Math.abs(a - b);
					closest = Math.min(closest, Math.min(separation, line.circumference - separation) - 40);
					assertTrue(closest >= 8 - 1E-6);
				}
				if (step == 4000) {
					assertEquals(47, a, 1E-6);
					if (colored && signal) {
						double distanceToSignal = 0;
						for (int i = 0; i < 5; i++) distanceToSignal += line.rail(i).railMath.getLength();
						assertEquals(distanceToSignal - 8, b, 1E-6);
						assertFalse(line.sharing(first, second));
					} else {
						assertEquals(line.circumference - 1, b, 1E-6);
						assertTrue(line.sharing(first, second));
					}
				}
			}
			assertTrue(first.completedLaps() >= 3 && second.completedLaps() >= 3);
		}
	}

	@Test void aRemoteManualBlockTakesEffectOnceTheSharedGroupClears() throws Exception {
		final Circuit line = new Circuit(20, 0, 1, 2, 5);
		line.color(1);
		line.through = true;
		final Position remote = new Position(100, 0, -40);
		TrainSimulationTestSupport.connect(line.sim, remote, line.nodes[1]);
		final Rail dummy = Data.tryGet(line.sim.positionsToRail, remote, line.nodes[1]);
		final SignalModification group = new SignalModification(remote, line.nodes[1], false);
		group.putColorToAdd(11);
		dummy.applyModification(group);
		final Vehicle first = line.train(20, 1050);
		final Vehicle second = line.train(40, 13050);
		int clearedAt = 0;
		for (int step = 1; step <= 3300; step++) {
			// Renew every 850 ms. A request on a busy group does not preempt a new follower.
			if (step >= 1304 && (step - 1304) % 17 == 0) dummy.blockRail(LongArrayList.of(11));
			line.tick();
			if (step < 1304) continue;
			if (step == 1304) {
				assertTrue(line.active(second, 3));
				assertTrue(line.active(first, 7));
			}
			if (clearedAt == 0) {
				assertFalse(dummy.hasSimpleReservation());
				if (!dummy.isPathProtected()) clearedAt = step;
			} else {
				assertFalse(dummy.isPathProtected());
				assertTrue(line.rail(1).hasSimpleReservation());
			}
		}
		assertTrue(clearedAt > 1304 && clearedAt < 3300);
		final long firstGrant = line.authority(first).grantedThrough();
		final long secondGrant = line.authority(second).grantedThrough();
		// Last renewal at 3293. Twenty steps plus the previous occupancy frame.
		for (int step = 3301; step <= 3314; step++) {
			line.tick();
			assertEquals(step < 3314, dummy.hasSimpleReservation());
			assertEquals(step == 3314, dummy.isPathProtected());
		}
		for (int i = 0; i < 1800; i++) line.tick();
		assertTrue(line.authority(first).grantedThrough() > firstGrant);
		assertTrue(line.authority(second).grantedThrough() > secondGrant);
	}

	@Test void simpleExitSearchAndTailClearanceBothCrossTheSeam() throws Exception {
		for (boolean coloredPlatform : new boolean[]{false, true}) {
			final Circuit line = new Circuit(20);
			line.color(7);
			if (coloredPlatform) {
				final var color = new SignalModification(line.nodes[8], line.nodes[9], false);
				color.putColorToAdd(17);
				line.rail(8).applyModification(color);
			}
			final Vehicle train = line.train(20, 1050);
			final double entrance = line.circumference - 100;
			for (int step = 0; step < 2000 && line.position(train) < 600; step++) line.tick();
			assertTrue(line.position(train) >= 600);
			// The exit is either 20 m before the seam or at the seam. Place a tail 47 m beyond it.
			for (int step = 0; step < 1000; step++) {
				final VehiclePosition body = new VehiclePosition();
				final double tail = coloredPlatform ? 47 : 27;
				body.addSegment(tail, tail + 5, Long.MAX_VALUE);
				trainPositionFrames(line.sim).getLast().computeIfAbsent(line.nodes[0], unused ->
						new Object2ObjectAVLTreeMap<>()).put(line.nodes[1], body);
				line.tick();
			}
			assertEquals(0, train.completedLaps());
			assertEquals(entrance, line.position(train), 1E-6);
			assertFalse(line.rail(7).hasSimpleReservation());
			for (int step = 0; step < 1000 && train.completedLaps() == 0; step++) line.tick();
			assertEquals(1, train.completedLaps());
		}
	}

	@Test void aUniformlyColoredLoopHonorsTheReservationWithoutAnExit() throws Exception {
		final Circuit line = new Circuit(60);
		for (int i = 0; i < 9; i++) {
			final var color = new SignalModification(line.nodes[i], line.nodes[i + 1], false);
			color.putColorToAdd(7);
			line.rail(i).applyModification(color);
		}
		final Vehicle train = line.train(20, 1050);
		for (int step = 0; step < 600; step++) {
			if (step % 15 == 0) line.rail(0).blockRail(LongArrayList.of(7));
			line.tick();
		}
		assertTrue(line.rail(8).hasSimpleReservation());
		assertEquals(-60, line.position(train), 1E-6);
		for (int step = 0; step < 2500 && train.completedLaps() == 0; step++) line.tick();
		assertEquals(1, train.completedLaps());
	}

	@Test void onlyTheFeederChangesEndsBeforeJoiningTheCircuit() throws Exception {
		final Circuit line = new Circuit(60, 1, 4, 7);
		final Position start = new Position(80, 0, -80), end = new Position(0, 0, -80);
		final Position junction = new Position(-80, 0, -80), tip = new Position(-84, 0, -80);
		SidingPathInputTest.place(line.sim, Rail.newSidingRail(start, Angle.W, end, Angle.E, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TransportMode.TRAIN));
		TrainSimulationTestSupport.connect(line.sim, junction, end);
		SidingPathInputTest.place(line.sim, Rail.newTurnBackRail(junction, Angle.W, tip, Angle.E, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TransportMode.TRAIN));
		final Position platformEntry = node(line.platformStart);
		TrainSimulationTestSupport.connect(line.sim, junction, platformEntry);
		final var link = Data.tryGet(line.sim.positionsToRail, junction, platformEntry);
		final var color = new SignalModification(junction, platformEntry, false);
		color.putColorToAdd(7);
		link.applyModification(color);
		final Vehicle train = line.train(-80, 1050);
		int reversals = 0;
		for (int step = 0; step < 6500 && train.completedLaps() < 3; step++) {
			final boolean reversed = train.getReversed();
			line.tick();
			if (reversed != train.getReversed()) {
				reversals++;
				assertEquals(0, train.completedLaps());
				assertTrue(link.isPathProtected());
				final var current = trainPositionFrames(line.sim).getLast();
				assertNotNull(Data.tryGet(current, junction, platformEntry));
				assertNull(Data.tryGet(current, junction, end));
			}
		}
		assertEquals(1, reversals);
		assertEquals(3, train.completedLaps());
		assertFalse(link.isPathProtected());
	}

	@Test void editSimpleTailOnPreviousLap() throws Exception {
		final Circuit line = new Circuit(20);
		final var train = line.train(20, 1050);
		final var sim = line.sim;
		final var edit = colorEdit(line.rail(7), 7, true);
		for (int i = 0; i < 3000 && train.completedLaps() == 0; i++) line.tick();
		assertEquals(1, train.completedLaps());
		assertFalse(applyColors(sim, edit));
		for (int i = 0; i < 200 && !canEditColors(sim, edit); i++) line.tick();
		assertTrue(applyColors(sim, edit));
	}

	@Test void colorEditFollowsChangesOfDriverWhileApproaching() throws Exception {
		for (int stepMillis : new int[]{50, 1000}) {
			final Circuit line = new Circuit(40);
			final Vehicle train = manualTrain(line.sim, line.generateSiding(20, true, false));
			driverAction(train, DriverAction.POWER);
			for (int time = 0; time < 60000 && line.position(train) < 20; time += stepMillis) tickSimulator(line.sim, stepMillis);
			assertTrue(train.getVehicleExtraData().getIsCurrentlyManual());
			assertTrue(line.position(train) >= 20 && line.position(train) < 50);
			// Ahead at 260 m, inside the driver's B1 range but beyond the automatic braking range.
			final var ahead = colorEdit(line.rail(2), 7, true);
			final var underTrain = colorEdit(line.rail(0), 7, true);
			assertFalse(canEditColors(line.sim, ahead));
			driverAction(train, DriverAction.DOORS_OR_ATO);
			tickSimulator(line.sim, stepMillis);
			assertFalse(train.getVehicleExtraData().getIsCurrentlyManual());
			assertFalse(canEditColors(line.sim, underTrain));
			assertTrue(canEditColors(line.sim, ahead));
			driverAction(train, DriverAction.DOORS_OR_ATO);
			tickSimulator(line.sim, stepMillis);
			assertTrue(train.getVehicleExtraData().getIsCurrentlyManual());
			assertFalse(applyColors(line.sim, ahead));
		}
	}
}
