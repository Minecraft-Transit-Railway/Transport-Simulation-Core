package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.operation.DynamicDataResponse;
import org.mtr.core.operation.VehicleUpdate;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

/** Exercise the real Client.update, outgoing queue, packet codec and client motion. */
final class RepeatingTrainSnapshotTest {
	@TempDir Path temporaryDirectory;

	private static final class Replay extends VehicleCommon {
		Replay(VehicleUpdate update, Simulator simulator) {
			super(update.getVehicleFields(), update.getVehicleExtraData(), simulator);
		}

		double head() {
			return railProgress;
		}
	}

	private static Replay receiveTrain(Simulator simulator) throws IOException {
		final var responses = new ObjectArrayList<DynamicDataResponse>();
		simulator.processMessagesS2C(message -> {
			if (message.data instanceof DynamicDataResponse response) responses.add(response);
		});
		final var updates = new ObjectArraySet<Replay>();
		for (final var response : responses) {
			try (var out = MessagePack.newDefaultBufferPacker()) {
				response.encodeNetwork(out);
				try (var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
					DynamicDataResponse.decodeNetwork(in).applyVehicles(updates, update -> new Replay(update, simulator), ignored -> {});
				}
			}
		}
		assertEquals(1, updates.size(), "Expected an authoritative update, not just a keep-alive");
		return updates.iterator().next();
	}

	private static void assertBody(Vehicle train, Replay replay) {
		final var full = train.getVehicleExtraData();
		final var snapshot = replay.getVehicleExtraData();
		assertEquals(train.headPosition(), replay.head());
		assertEquals(full.getStoppingPoint(), snapshot.getStoppingPoint());
		assertTrue(snapshot.immutablePath.getLast().getEndDistance() <= full.getTotalDistance());
		final double restart = full.immutablePath.get(full.getRepeatIndex1()).getStartDistance();
		for (int metres = 0; metres <= full.getTotalVehicleLength(); metres++) {
			final double local = replay.head() - metres;
			final double original = train.completedLaps() > 0 && local < restart ? local + (full.getTotalDistance() - restart) : local;
			final PathData expected = full.immutablePath.get(Utilities.getIndexFromConditionalList(full.immutablePath, original));
			final PathData actual = snapshot.immutablePath.get(Utilities.getIndexFromConditionalList(snapshot.immutablePath, local));
			assertTrue(actual.isSameRail(expected));
			assertEquals(original - expected.getStartDistance(), local - actual.getStartDistance(), 1E-6);
		}
	}

	private static void watch(RepeatingRouteTest.Circuit line) {
		final Client client = new Client(new UUID(0, 77));
		client.setPositionAndUpdateRadius(line.nodes[0], 10000);
		line.sim.clients.add(client);
	}

	@Test void clientUsesFeederOnlyOnTheFirstApproach() throws Exception {
		final RepeatingRouteTest fixture = new RepeatingRouteTest();
		fixture.temporaryDirectory = temporaryDirectory;
		for (boolean pbs : new boolean[]{false, true}) {
			final var line = fixture.new Circuit(20, pbs ? new int[]{2, 5} : new int[0]);
			final Vehicle train = line.train(20, 1050);
			for (int step = 0; step < 2000 && line.position(train) < 0; step++) line.tick();
			assertTrue(line.position(train) >= 0 && line.position(train) < 5);
			watch(line);
			line.tick();
			assertBody(train, receiveTrain(line.sim));
			for (int step = 0; step < 2400 && train.completedLaps() == 0; step++) {
				line.sim.processMessagesS2C(ignored -> {});
				line.tick();
			}
			assertEquals(1, train.completedLaps());
			assertBody(train, receiveTrain(line.sim));
			// Join again just after the tail leaves the previous lap, on the same first rail.
			line.sim.clients.clear();
			for (int step = 0; step < 600 && line.position(train) < 41; step++) line.tick();
			assertTrue(line.position(train) >= 41 && line.position(train) < 54);
			watch(line);
			line.tick();
			assertBody(train, receiveTrain(line.sim));
		}
	}

	@Test void anApproachingClientWaitsForTheNewLapWithoutChangingTheDriversTarget() throws Exception {
		final RepeatingRouteTest fixture = new RepeatingRouteTest();
		fixture.temporaryDirectory = temporaryDirectory;
		final var line = fixture.new Circuit(60, 2, 5);
		final Vehicle train = manualTrain(line.sim, line.generateSiding(20, true, true));
		driverAction(train, DriverAction.POWER);
		final double seam = train.getVehicleExtraData().getTotalDistance();
		for (int step = 0; step < 2000 && train.headPosition() < seam - 3; step++) line.tick();
		watch(line);
		line.tick();
		final Replay replay = receiveTrain(line.sim);
		assertBody(train, replay);
		final double target = replay.getVehicleExtraData().getStoppingPoint();
		assertTrue(target > seam);
		replay.replayMotion(1000);
		replay.replayMotion(1000);
		assertEquals(seam, replay.head());
		assertEquals(target, replay.getVehicleExtraData().getStoppingPoint());
		for (int step = 0; step < 5 && train.completedLaps() == 0; step++) {
			line.sim.processMessagesS2C(ignored -> {});
			line.tick();
		}
		assertEquals(1, train.completedLaps());
		assertBody(train, receiveTrain(line.sim));
	}
}
