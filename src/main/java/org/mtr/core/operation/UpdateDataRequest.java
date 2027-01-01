package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.*;
import org.mtr.core.generated.data.NameColorDataBaseSchema;
import org.mtr.core.generated.operation.UpdateDataRequestSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/** Shallow edit projections. Encode on the source thread before handing the packet to another thread. */
public final class UpdateDataRequest extends UpdateDataRequestSchema {

	public UpdateDataRequest() {
	}

	public UpdateDataRequest(Fields fields) {
		super(fields);
	}

	public UpdateDataRequest(MessageUnpacker in) throws IOException {
		super(in);
	}

	public UpdateDataRequest addStation(Station value) {
		stations.add(new Station.Request(value));
		return this;
	}

	public UpdateDataRequest addPlatform(Platform value) {
		platforms.add(new Platform.Request(value));
		return this;
	}

	public UpdateDataRequest addSiding(SidingCommon value) {
		sidings.add(new SidingCommon.Request(value));
		return this;
	}

	public UpdateDataRequest addRoute(Route value) {
		routes.add(new Route.Request(value));
		return this;
	}

	public UpdateDataRequest addDepot(DepotCommon value) {
		depots.add(new DepotCommon.Request(value));
		return this;
	}

	public UpdateDataRequest addHome(HomeCommon value) {
		homes.add(new HomeCommon.Request(value));
		return this;
	}

	public UpdateDataRequest addLandmark(LandmarkCommon value) {
		landmarks.add(new LandmarkCommon.Request(value));
		return this;
	}

	public UpdateDataRequest addLift(Lift value) {
		lifts.add(new LiftCustomizationRequest(value));
		return this;
	}

	public UpdateDataRequest addRail(Rail value) {
		rails.add(new Rail.Request(value));
		return this;
	}

	public UpdateDataRequest addSignalModification(SignalModification value) {
		signalModifications.add(value);
		return this;
	}

	public UpdateDataResponse update(Simulator data) {
		final UpdateDataResponse response = new UpdateDataResponse(data);
		if (!signalModifications.isEmpty()) {
			if (rails.isEmpty()) {
				final var result = SignalModification.applyWithResult(data, signalModifications);
				if (result.rejection() != null) return response.reject(result.rejection());
				response.getRails().addAll(result.changedRails());
				// Color edits cannot change track geometry, saved rails, adjacency or object identities.
				if (stations.isEmpty() && platforms.isEmpty() && sidings.isEmpty() && routes.isEmpty() &&
						depots.isEmpty() && homes.isEmpty() && landmarks.isEmpty() && lifts.isEmpty()) return response;
			} else if (!isSeparateConstruction(data)) {
				return response.reject(new ParamMessage("signal_edit_requires_separate_request"));
			}
		}
		apply(stations, Station.Request::id, data.stationIdMap, data.stations,
				r -> new Station(identity(new Station.Fields(), r.id(), r.transportMode()), data), Station::applyRequestFields, response.getStations());
		apply(platforms, Platform.Request::id, data.platformIdMap, data.platforms,
				null, Platform::applyRequestFields, response.getPlatforms());
		apply(sidings, SidingCommon.Request::id, data.sidingIdMap, data.sidings,
				null, Siding::applyRequestFields, response.getSidings());
		apply(routes, Route.Request::id, data.routeIdMap, data.routes,
				r -> new Route(identity(new Route.Fields(), r.id(), r.transportMode()), data), Route::applyRequestFields, response.getRoutes());
		apply(depots, DepotCommon.Request::id, data.depotIdMap, data.depots,
				r -> new Depot(identity(new Depot.Fields(), r.id(), r.transportMode()), data), Depot::applyRequestFields, response.getDepots());
		apply(homes, HomeCommon.Request::id, data.homeIdMap, data.homes,
				r -> new Home(identity(new Home.Fields(), r.id(), r.transportMode()), data), Home::applyRequestFields, response.getHomes());
		apply(landmarks, LandmarkCommon.Request::id, data.landmarkIdMap, data.landmarks,
				r -> new Landmark(identity(new Landmark.Fields(), r.id(), r.transportMode()), data), Landmark::applyRequestFields, response.getLandmarks());
		lifts.forEach(request -> {
			final Lift lift = data.liftIdMap.get(request.id());
			if (lift != null) {
				lift.applyCustomization(request);
			}
		});

		final ObjectArrayList<Siding> sidingsToInit = new ObjectArrayList<>();
		updateRails(data, response, sidingsToInit);
		data.sync();
		sidingsToInit.forEach(Siding::init);
		response.getSidings().addAll(sidingsToInit);

		response.getStations().forEach(station -> station.savedRails.forEach(platform -> platform.routes.forEach(route -> SimplifiedRoute.addToList(response.getSimplifiedRoutes(), route))));
		response.getPlatforms().forEach(platform -> platform.routes.forEach(route -> SimplifiedRoute.addToList(response.getSimplifiedRoutes(), route)));
		response.getRoutes().forEach(route -> {
			SimplifiedRoute.addToList(response.getSimplifiedRoutes(), route);
			route.getRoutePlatforms().forEach(routePlatformData -> routePlatformData.platform.routes.forEach(platformRoute -> SimplifiedRoute.addToList(response.getSimplifiedRoutes(), platformRoute)));
		});

		return response;
	}

	// A construction batch may color its own new rails. An edit to an existing network
	// must not be validated against geometry replaced by that very request.
	private boolean isSeparateConstruction(Simulator data) {
		final LinkedHashSet<String> newRails = new LinkedHashSet<>();
		for (final Rail.Request request : rails) {
			if (data.positionsToRail.containsKey(request.position1()) || data.positionsToRail.containsKey(request.position2())) return false;
			final Rail rail = new Rail(request);
			if (!rail.isValid()) return false;
			newRails.add(rail.getHexId());
		}
		return signalModifications.stream().allMatch(edit -> newRails.contains(edit.getHexId()));
	}

	private void updateRails(Simulator data, UpdateDataResponse response, ObjectArrayList<Siding> sidingsToInit) {
		if (rails.isEmpty()) {
			return;
		}
		final LinkedHashSet<String> changed = new LinkedHashSet<>();
		final ObjectArrayList<Rail> additionalUpdates = new ObjectArrayList<>();
		for (final Rail.Request request : rails) {
			final Rail existing = Data.tryGet(data.positionsToRail, request.position1(), request.position2());
			if (existing != null && existing.tryApplyStyles(request)) {
				additionalUpdates.add(existing);
				continue;
			}
			final Rail rail = new Rail(request);
			if (rail.isValid()) {
				final Rail replacement = existing == null ? rail.getUpdatedRailTiltAnglesFromConnections(data) : rail;
				replacement.replace(data);
				changed.add(replacement.getHexId());
			}
		}
		for (final SignalModification modification : signalModifications) {
			final Rail rail = data.railIdMap.get(modification.getHexId());
			if (rail != null) rail.applyModification(modification);
		}
		for (final String id : changed) {
			data.railIdMap.get(id).checkOrCreateSavedRailAndUpdateTiltAngles(data, response.getPlatforms(), sidingsToInit, additionalUpdates);
		}
		// Style edits need no tilt propagation. A batch can still replace the same rail more than once.
		additionalUpdates.forEach(rail -> changed.add(rail.getHexId()));
		changed.forEach(id -> response.getRails().add(data.railIdMap.get(id)));
	}

	private static <F extends NameColorDataBaseSchema.Fields> F identity(F fields, long id, TransportMode transportMode) {
		fields.id = id;
		fields.transportMode = transportMode;
		return fields;
	}

	/**
	 * A null factory means the entity can only be created by placing a rail.
	 * An edit must reject before mutation. Publish a new entity only after its first accepted
	 * edit so later requests for the same ID see the last accepted state.
	 */
	private static <R, T> void apply(ObjectArrayList<R> requests, ToLongFunction<R> key, Long2ObjectMap<T> index, ObjectSet<T> entities,
			@Nullable Function<R, T> create, BiPredicate<T, R> edit, ObjectArrayList<? super T> result) {
		if (requests.isEmpty()) {
			return;
		}
		final LongOpenHashSet changed = new LongOpenHashSet();
		for (final R request : requests) {
			final long id = key.applyAsLong(request);
			T entity = index.get(id);
			final boolean isNew = entity == null;
			if (isNew) {
				if (create == null) {
					continue;
				}
				entity = create.apply(request);
			}
			if (!edit.test(entity, request)) {
				continue;
			}
			if (isNew) {
				index.put(id, entity);
				entities.add(entity);
			}
			if (changed.add(id)) {
				result.add(entity);
			}
		}
	}
}
