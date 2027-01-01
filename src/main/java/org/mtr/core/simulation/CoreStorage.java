package org.mtr.core.simulation;

import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.*;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.legacy.data.Migration40002;

import java.io.IOException;

/** Only the bindings know about specific railway entities. */
final class CoreStorage {
	private CoreStorage() {}

	static void register(StorageRegistry registry) {
		final var core = registry.namespace("mtr", 40002, Migration40002::migrate);
		core.deferredSingleton("settings", Simulator::captureClock, Simulator::restoreClock, Settings::decodeSavedEntity, Settings::encodeAlwaysDeferred);
		core.entities("rail_nodes", sim -> sim.pathSignals.nodes(), (sim, node) -> sim.pathSignals.addNode(node),
				(sim, key, in, plan, state) -> RailNode.decode(key, in), RailNode::encode, null, null);
		// The primary key is supplied by the file name. Rail derives its key from its two endpoints.
		core.entities("stations", sim -> sim.stations, (sim, key, in, plan, state) -> Station.decodeSavedEntity(id(key), in, sim),
				Station::encodeTracked, null, null);
		core.entities("platforms", sim -> sim.platforms, (sim, key, in, plan, state) -> Platform.decodeSavedEntity(id(key), in, sim),
				Platform::encodeTracked, null, null);
		core.entities("sidings", sim -> sim.sidings, CoreStorage::readSiding, Siding::encodeTracked,
				(siding, out) -> DeferredState.writeGroup(out, siding, Siding::encodeTrackedDeferred, TrainSimulationState.plan(siding)),
				(siding, out) -> DeferredState.writeGroup(out, siding, Siding::encodeAlwaysDeferred, TrainSimulationState.vehicles(siding)));
		core.entities("routes", sim -> sim.routes, (sim, key, in, plan, state) -> Route.decodeSavedEntity(id(key), in, sim),
				Route::encodeTracked, null, null);
		core.entities("depots", sim -> sim.depots, (sim, key, in, plan, state) -> Depot.decodeSavedEntity(id(key), in, plan, sim),
				Depot::encodeTracked, Depot::encodeTrackedDeferred, null);
		core.entities("lifts", sim -> sim.lifts, (sim, key, in, plan, state) -> Lift.decodeSavedEntity(id(key), in, state, sim),
				Lift::encodeTracked, null, Lift::encodeAlwaysDeferred);
		core.entities("rails", sim -> sim.rails, (sim, key, in, plan, state) -> Rail.decodeAllSaved(in),
				Rail::encodeAllSaved, null, null);
		core.entities("homes", sim -> sim.homes, (sim, key, in, plan, state) -> Home.decodeSavedEntity(id(key), in, state, sim),
				Home::encodeTracked, null, Home::encodeAlwaysDeferred);
		core.entities("landmarks", sim -> sim.landmarks, (sim, key, in, plan, state) -> Landmark.decodeSavedEntity(id(key), in, sim),
				Landmark::encodeTracked, null, null);
	}

	private static long id(String key) {
		return Long.parseUnsignedLong(key, 16);
	}

	private static Siding readSiding(Simulator simulator, String key, MessageUnpacker config,
			@Nullable MessageUnpacker plan, @Nullable MessageUnpacker fleet) throws IOException {
		final var paths = Group.read(plan);
		final var vehicles = Group.read(fleet);
		try (var pathInput = paths.open(); var fleetInput = vehicles.open()) {
			final Siding siding = Siding.decodeSavedEntity(id(key), config, pathInput, fleetInput, simulator);
			TrainSimulationState.stage(siding, paths.extra, vehicles.extra);
			return siding;
		}
	}

	private record Group(byte @Nullable [] map, byte @Nullable [] extra) {
		static Group read(@Nullable MessageUnpacker in) throws IOException {
			if (in == null) return new Group(null, null);
			MessagePackReadChecks.expectArray(in, 2);
			final byte[] map = DeferredState.readBinary(in);
			final byte[] extra = DeferredState.readBinary(in);
			MessagePackReadChecks.requireEnd(in);
			return new Group(map, extra.length == 0 ? null : extra);
		}

		@Nullable MessageUnpacker open() {
			return map == null ? null : MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(map);
		}
	}
}
