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

final class SidingDispatchTest {
	@TempDir Path temporaryDirectory;
	private int sequence;

	private static Position node(int x) { return new Position(x, 0, 0); }

	private final class Dispatch {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("network" + sequence++), false);
		final Line line = new Line(simulator, 0, 80, false, true);
		final Siding siding = line.siding;
		final Vehicle train;

		Dispatch(boolean pathBased, long... departures) throws Exception {
			line.depot.setUsePathBasedSignaling(pathBased);
			if (pathBased) {
				for (final int x : new int[]{130, 140, 180}) simulator.railNodes.setSignal(new SignalLocation(node(x), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			}
			siding.setUnlimitedVehicles(true);
			assertTrue(siding.getIsUnlimited());
			line.findMainRoute();
			siding.init();
			line.refresh();
			simulator.depots.add(line.depot);
			line.depot.savedRails.add(siding);
			setClock(1000);
			schedule(departures);
			train = line.spawn();
			train.simulate(50, trainPositionFrames(simulator), null);
			assertEquals(45, head());
		}

		void schedule(long... departures) {
			line.depot.getRealTimeDepartures().clear();
			for (long departure : departures) line.depot.getRealTimeDepartures().add(departure);
			line.depot.generatePlatformDirectionsAndWriteDeparturesToSidings();
		}

		void setClock(long millis) {
			((Data) simulator).setCurrentMillis(millis);
		}

		void gameSchedule() {
			line.depot.setUseRealTime(false);
			line.depot.setFrequency(0, 4);
			setClock(1201000);
			simulator.setGameTime(1199950, 1200000, true);
		}

		double head() { return readVehicleNumber(train, "railProgress"); }

		void assertParked() {
			assertEquals(45, head());
			assertEquals(-1, train.getDepartureIndex());
			assertNull(simulator.trainSignaling.authorityFor(train));
			assertFalse(Data.tryGet(simulator.positionsToRail, node(0), node(80)).isPathProtected());
		}

		void assertDeparted(int index, long scheduled) {
			assertTrue(train.getIsOnRoute());
			assertEquals(index, train.getDepartureIndex());
			assertEquals(scheduled, train.getSidingDepartureTime());
			assertNotNull(simulator.trainSignaling.authorityFor(train));
		}

		void tick(long millis, boolean blocked) throws Exception {
			if (blocked) {
				final VehiclePosition obstacle = new VehiclePosition();
				obstacle.addSegment(12, 22, Long.MAX_VALUE);
				Data.put(trainPositionFrames(simulator).getLast(), node(100), node(130), old -> obstacle, Object2ObjectAVLTreeMap::new);
			}
			tickSimulator(simulator, millis);
		}
	}

	@Test
	void oneLongStepTakesTheLatestSlotOnlyForPbs() throws Exception {
		for (boolean pbs : new boolean[]{false, true}) {
			final Dispatch s = new Dispatch(pbs, 1050, 1550, 1950);
			s.tick(1000, false);
			assertTrue(s.train.getIsOnRoute());
			assertEquals(pbs ? 2 : 0, s.train.getDepartureIndex());
			assertEquals(pbs ? 1950 : 1050, s.train.getSidingDepartureTime());
		}
	}

	@Test
	void aLaterSlotSupersedesAWaitingTrainEvenWhenAccessReturnsInTheSameStep() throws Exception {
		final Dispatch s = new Dispatch(true, 1050, 1550, 1950);
		s.tick(50, true);
		s.assertParked();
		s.tick(500, true);
		s.assertParked();
		s.tick(400, false);
		s.assertDeparted(2, 1950);
		for (int i = 0; i < 180; i++) s.tick(50, false);
		final int[] running = {0};
		s.siding.iterateVehicles(vehicle -> {
			if (vehicle.getIsOnRoute()) running[0]++;
		});
		assertEquals(1, running[0]);
	}

	@Test
	void noRetrospectiveDispatchWithoutAnActualFailedAttempt() throws Exception {
		final Dispatch s = new Dispatch(true, 1000);
		s.tick(50, false);
		s.assertParked();
		s.setClock(20000);
		s.schedule(19000);
		s.tick(50, false);
		s.assertParked();
	}

	@Test
	void lateStartUsesScheduledTimeAcrossRealTimeCalendarBoundaries() throws Exception {
		final Dispatch s = new Dispatch(true, 86399950, 250);
		s.setClock(86399900);
		s.tick(50, true);
		s.assertParked();
		s.tick(100, false);
		s.assertDeparted(1, 86399950);
		final Dispatch next = new Dispatch(true, 86399950, 250);
		next.setClock(86399900);
		next.tick(50, true);
		next.tick(300, false);
		next.assertDeparted(0, 86400250);
	}

	@Test
	void anIdenticalTimetableRebuildKeepsTheRequestAndItsOriginalDueTime() throws Exception {
		final Dispatch s = new Dispatch(true, 1050, 91050);
		s.tick(50, true);
		for (int i = 0; i < 25; i++) s.tick(1000, true);
		s.assertParked();
		s.simulator.setGameTime(12345, 1200000, true);
		s.tick(50, false);
		s.assertDeparted(0, 1050);
	}

	@Test
	void recalibratingTheGameClockPreservesTheSameGameDaySlot() throws Exception {
		final Dispatch s = new Dispatch(true);
		s.gameSchedule();
		s.tick(50, true);
		s.assertParked();
		s.tick(1000, true);
		s.simulator.setGameTime(900, 1200000, true);
		assertEquals(1150, s.simulator.getMillisOfGameMidnight());
		s.tick(50, false);
		s.assertDeparted(0, 1201050);
	}

	@Test
	void changedTimingAtTheSameIndexDoesNotInheritTheGrantRequest() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.tick(50, true);
		s.schedule(1000);
		s.tick(50, false);
		s.assertParked();
		s.schedule(1150);
		s.tick(50, false);
		s.assertDeparted(0, 1150);
	}

	@Test
	void replacingTheCalendarModeCancelsTheOldWait() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.tick(50, true);
		s.line.depot.setUseRealTime(false);
		s.line.depot.setFrequency(0, 4);
		s.simulator.setGameTime(50, 1200000, true);
		s.tick(50, false);
		s.assertParked();
	}

	@Test
	void clearingIdleVehiclesDoesNotTransferTheWaitToAReplacement() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.tick(50, true);
		s.siding.clearIdleVehicles();
		s.tick(50, false);
		s.tick(50, false);
		assertNull(s.siding.getVehicleById(s.train.getId()));
		assertFalse(Data.tryGet(s.simulator.positionsToRail, node(0), node(80)).isPathProtected());
		s.siding.iterateVehicles(vehicle -> assertFalse(vehicle.getIsOnRoute()));
	}

	@Test
	void regeneratingThePathCancelsAWaitEvenIfTheSameTrainCanBeRecreated() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.tick(50, true);
		s.line.refresh();
		final Vehicle replacement = s.line.spawn();
		s.tick(50, false);
		assertNotSame(s.train, replacement);
		assertFalse(replacement.getIsOnRoute());
		assertNull(s.simulator.trainSignaling.authorityFor(replacement));
	}

	@Test
	void retryLimitIsExclusiveAndCountsSkippedTime() throws Exception {
		for (int delay : new int[]{59999, 60000, 65000}) {
			final Dispatch s = new Dispatch(true, 1050);
			s.tick(50, true);
			s.setClock(1050 + delay - 50);
			s.tick(50, false);
			if (delay < 60000) s.assertDeparted(0, 1050);
			else s.assertParked();
		}
	}

	@Test
	void aSkippedNewerSlotDiscardsTheOlderRequestWithoutCreatingANewOne() throws Exception {
		final Dispatch s = new Dispatch(true, 1050, 1550);
		s.tick(50, true);
		s.setClock(2000);
		s.tick(50, false);
		s.assertParked();
	}

	@Test
	void oneWaitPerSidingDoesNotGuaranteeOneDeparturePerDepot() throws Exception {
		for (boolean signalAtMerge : new boolean[]{false, true}) {
			final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("merge" + signalAtMerge), false);
			final Line line = new Line(simulator, 0, 80, false, true);
			final Position far = new Position(60, 0, 120);
			final Position exit = new Position(60, 0, 40);
			place(simulator, Rail.newSidingRail(far, Angle.N, exit, Angle.S, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
			place(simulator, Rail.newRail(exit, Angle.N, node(100), Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					80, 80, false, false, true, false, true, TRAIN));
			assertEquals(2, simulator.sidings.size());
			if (signalAtMerge) simulator.railNodes.setSignal(new SignalLocation(node(100), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			simulator.railNodes.setSignal(new SignalLocation(node(130), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			simulator.railNodes.setSignal(new SignalLocation(node(180), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			line.findMainRoute();
			final ObjectArrayList<Vehicle> trains = new ObjectArrayList<>();
			for (Siding siding : simulator.sidings) {
				((SidingCommon) siding).bindArea(line.depot);
				siding.setMaxVehicles(1);
				siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
				siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
				siding.setVehicleCars(ObjectArrayList.of(new VehicleCar("probe", 10, 2, 100, 0, 0, 0, 0)));
				siding.init();
				siding.generateRoute(line.firstPlatform, line.lastPlatform, 1, 0);
				for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) assertFalse(siding.tick());
				assertNotNull(siding.getSignalingPlan());
				assertEquals(SidingSignalingPlan.SignalingMode.PATH_BASED, siding.getSignalingPlan().mode());
				line.depot.savedRails.add(siding);
				siding.simulateVehicles(50, null);
				siding.iterateVehicles(trains::add);
			}
			assertEquals(2, trains.size());
			simulator.depots.add(line.depot);
			line.depot.getRealTimeDepartures().add(1050);
			line.depot.getRealTimeDepartures().add(2050);
			line.depot.generatePlatformDirectionsAndWriteDeparturesToSidings();
			((Data) simulator).setCurrentMillis(1000);
			for (long millis : new long[]{50, 1000}) {
				for (Siding siding : simulator.sidings) {
					final PathData entry = siding.getSignalingPlan().vehiclePath().path().getFirst();
					final VehiclePosition blocked = new VehiclePosition();
					blocked.addSegment(60, 70, Long.MAX_VALUE);
					Data.put(trainPositionFrames(simulator).getLast(), entry.getOrderedPosition1(), entry.getOrderedPosition2(), old -> blocked, Object2ObjectAVLTreeMap::new);
				}
				tickSimulator(simulator, millis);
				assertTrue(trains.stream().noneMatch(Vehicle::getIsOnRoute));
			}
			tickSimulator(simulator, 50);
			assertEquals(signalAtMerge ? 2 : 1, trains.stream().filter(Vehicle::getIsOnRoute).count());
			final Rail platform = Data.tryGet(simulator.positionsToRail, node(100), node(130));
			assertEquals(!signalAtMerge, platform.isPathProtected());
			long lastDispatch = simulator.getCurrentMillis();
			double smallestWaitingGap = Double.POSITIVE_INFINITY;
			for (int i = 0; i < 600; i++) {
				tickSimulator(simulator, 50);
				if (!trains.stream().allMatch(Vehicle::getIsOnRoute)) lastDispatch = simulator.getCurrentMillis() + 50;
				int onPlatform = 0;
				for (Vehicle train : trains) {
					if (!train.getIsOnRoute()) continue;
					final VehicleExtraData data = train.getVehicleExtraData();
					final double entrance = data.immutablePath.stream().filter(section -> section.getRail() == platform).findFirst().orElseThrow().getStartDistance();
					final double head = readVehicleNumber(train, "railProgress");
					if (head > entrance && head - data.getTotalVehicleLength() < entrance + 30) onPlatform++;
					if (!train.isMoving() && head < entrance) smallestWaitingGap = Math.min(smallestWaitingGap, entrance - head);
				}
				assertTrue(onPlatform <= 1);
				if (onPlatform > 0) assertTrue(platform.isPathProtected());
			}
			assertTrue(trains.stream().allMatch(Vehicle::getIsOnRoute));
			if (signalAtMerge) {
				assertEquals(2100, lastDispatch);
				assertEquals(8, smallestWaitingGap, 1E-6);
			} else {
				assertTrue(lastDispatch > 2100);
			}
		}
	}

	@Test
	void aClockCorrectionDoesNotExtendTheOriginalWaitBudget() throws Exception {
		final Dispatch s = new Dispatch(true);
		s.gameSchedule();
		s.tick(50, true);
		s.setClock(1201050 + 59950);
		s.simulator.setGameTime(59850, 1200000, true);
		assertEquals(1150, s.simulator.getMillisOfGameMidnight());
		s.tick(50, false);
		s.assertParked();
	}

	@Test
	void aShortRepeatPeriodExpiresAtHalfACycle() throws Exception {
		final Dispatch s = new Dispatch(true);
		s.line.depot.setUseRealTime(false);
		s.line.depot.setFrequency(0, 4);
		s.setClock(101000);
		s.simulator.setGameTime(99950, 100000, true);
		assertEquals(100000, s.siding.getRepeatInterval(0));
		s.tick(50, true);
		s.assertParked();
		s.setClock(151000);
		s.tick(50, false);
		s.assertParked();
	}

	@Test
	void aTrainFirstSpawnedAfterTheDispatchWindowCannotUseThatSlot() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.siding.clearIdleVehicles();
		s.tick(50, false);
		s.tick(50, false);
		final ObjectArrayList<Vehicle> replacements = new ObjectArrayList<>();
		s.siding.iterateVehicles(replacements::add);
		assertEquals(1, replacements.size());
		assertNotSame(s.train, replacements.getFirst());
		assertFalse(replacements.getFirst().getIsOnRoute());
	}

	@Test
	void aSlotReassignedToADifferentIndexIsNotAssumedToBeTheSameRun() throws Exception {
		final Dispatch s = new Dispatch(true, 1050);
		s.tick(50, true);
		s.schedule(500, 1050);
		s.tick(50, false);
		s.assertParked();
	}
}
