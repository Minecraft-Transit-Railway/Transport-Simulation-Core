package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class SharedDepartureTest {
	@TempDir Path temporaryDirectory;
	private static final double LENGTH = 40;

	// Two platforms end at 130. The trains merge at 180 or 184 and stop behind a blocked exit.
	// Both approaches have the same color so the unused arm reveals whether the group is held.
	private final class Departure {
		final Simulator simulator;
		final Vehicle leader, departing;
		final Rail exit;
		final double offset;

		Departure(int junction, int end, int... signals) throws Exception {
			simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve(junction + "-" + end + "-" + Arrays.toString(signals)), false);
			for (int z : new int[]{0, 8}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(junction, 0));
				color(node(130, z), node(junction, 0), 7);
			}
			if (junction < 184) {
				connect(simulator, node(180, 0), node(182, 0));
				connect(simulator, node(182, 0), node(184, 0));
			}
			connect(simulator, node(184, 0), node(190, 0));
			connect(simulator, node(190, 0), node(196, 0));
			connect(simulator, node(196, 0), node(end, 0));
			connect(simulator, node(end, 0), node(300, 0));
			place(simulator, SidingPathInputTest.savedRail(300, 350, false));
			simulator.railNodes.setSignal(new SignalLocation(node(end, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			for (int x : signals) {
				final SignalLocation signal = new SignalLocation(node(x, 0), Angle.E);
				simulator.railNodes.setSignal(signal, PathSignalConfiguration.MOVING_BLOCK);
			}
			exit = rail(end, 300);
			color(node(end, 0), node(300, 0), 9);
			((Data) simulator).setCurrentMillis(1000);
			leader = schedule(simulator, 0, 1050);
			departing = schedule(simulator, 8, 26050);
			for (Vehicle train : new Vehicle[]{leader, departing}) train.simulate(50, trainPositionFrames(simulator), null);
			offset = departing.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == rail(184, 190))
					.findFirst().orElseThrow().getStartDistance() - 184;
			assertTrue(offset > 0 && offset < 2);
		}

		void color(Position start, Position end, int color) {
			final SignalModification modification = new SignalModification(start, end, false);
			modification.putColorToAdd(color);
			Data.tryGet(simulator.positionsToRail, start, end).applyModification(modification);
		}

		double tail() { return readVehicleNumber(leader, "railProgress") - LENGTH; }
		MovementAuthority authority() { return simulator.trainSignaling.authorityFor(departing); }
		Rail rail(int start, int end) { return Data.tryGet(simulator.positionsToRail, node(start, 0), node(end, 0)); }
		void tick() throws Exception {
			exit.blockRail(LongArrayList.of(9));
			tickSimulator(simulator, 50);
		}
	}

	@Test void theGapStartsAtTheMergeEvenAcrossSeveralShortBlocks() throws Exception {
		for (int[] signals : new int[][]{{180}, {180, 184}, {180, 182, 184}, {184}}) {
			verifyDeparture(180, 187, false, signals);
			verifyDeparture(180, 188, true, signals);
		}
		// Same signal and same tail as above, but a genuinely different approach to 184.
		verifyDeparture(184, 188, false, 184);
		verifyDeparture(184, 192, true, 184);
	}

	private void verifyDeparture(int junction, int tail, boolean mayDepart, int... signals) throws Exception {
		final Departure line = new Departure(junction, tail + 48, signals);
		for (int i = 0; i < 1200; i++) line.tick();
		assertEquals(tail, line.tail(), 1E-6);
		// The 48 m departure requirement alone is met in every case.
		assertTrue(tail + line.offset - 8 >= 178);
		assertEquals(mayDepart ? signals.length + 2 : 1, line.authority().grantedThrough());
		assertEquals(mayDepart, line.departing.getVehicleExtraData().getDoorMultiplier() < 0);
		assertEquals(mayDepart ? tail + line.offset - 8 : 130, readVehicleNumber(line.departing, "railProgress"), 1E-6);
	}

	@Test void aBlockedSharedDestinationLeavesNoPartialDepartureGrant() throws Exception {
		final Departure line = new Departure(180, 252, 180, 184);
		for (int i = 0; i < 740; i++) line.tick();
		final var authority = line.authority();
		assertEquals(1, authority.grantedThrough());
		assertEquals(130, authority.reservedRouteLimit());
		assertEquals(204, line.tail(), 1E-6);
		final var approach = Data.tryGet(line.simulator.positionsToRail, node(130, 8), node(180, 0));
		final var otherApproach = line.rail(130, 180);
		final var common = line.rail(180, 182);
		final var released = line.rail(184, 190);
		final var held = line.rail(196, 252);
		final int usesBefore = authority.activeUseCount();

		// 191..193 is beyond the departure scan (178 + 8) but in the released part of BC.
		final var frames = trainPositionFrames(line.simulator);
		for (int i = 0; i < 300; i++) {
			Data.put(frames.getLast(), node(190, 0), node(196, 0), ignored -> {
				final var other = new VehiclePosition();
				other.addSegment(1, 3, Long.MAX_VALUE);
				return other;
			}, Object2ObjectAVLTreeMap::new);
			line.tick();
			assertTrue(line.departing.getVehicleExtraData().getDoorMultiplier() > 0);
			assertEquals(1, authority.grantedThrough());
			assertEquals(130, authority.reservedRouteLimit());
			assertEquals(usesBefore, authority.activeUseCount());
			assertFalse(approach.isPathProtected());
			assertFalse(otherApproach.isPathProtected());
			assertFalse(common.isPathProtected());
			assertFalse(released.isPathProtected());
			assertTrue(held.isPathProtected());
		}
		for (int i = 0; i < 4 && authority.grantedThrough() == 1; i++) line.tick();
		assertEquals(4, authority.grantedThrough());
		assertEquals(usesBefore + 3, authority.activeUseCount());
		assertTrue(line.departing.getVehicleExtraData().getDoorMultiplier() < 0);
		assertEquals(130, readVehicleNumber(line.departing, "railProgress"));
		assertTrue(approach.isPathProtected());
		assertTrue(otherApproach.isPathProtected());
		assertTrue(common.isPathProtected());
		assertTrue(released.isPathProtected());
		assertTrue(held.isPathProtected());

		line.simulator.trainSignaling.endRun(line.departing);
		assertFalse(approach.isPathProtected());
		assertFalse(otherApproach.isPathProtected());
		assertFalse(common.isPathProtected());
		assertFalse(released.isPathProtected());
		assertTrue(held.isPathProtected());
	}
}
