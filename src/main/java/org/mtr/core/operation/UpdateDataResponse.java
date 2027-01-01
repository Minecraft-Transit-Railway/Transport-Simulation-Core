package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.*;
import org.mtr.core.generated.operation.UpdateDataResponseSchema;

import java.io.IOException;

public final class UpdateDataResponse extends UpdateDataResponseSchema {

	private final Data data;
	// Only the server callback knows the initiating player. This is never part of the broadcast.
	private @Nullable ParamMessage rejection;

	public UpdateDataResponse(Data data) {
		this.data = data;
	}

	public UpdateDataResponse(Fields fields, Data data) {
		super(fields);
		this.data = data;
	}

	public UpdateDataResponse(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
		this.data = data;
	}

	UpdateDataResponse reject(ParamMessage reason) {
		rejection = reason;
		return this;
	}

	public @Nullable ParamMessage getRejection() {
		return rejection;
	}

	public void write() {
		if (!(this.data instanceof final ClientData data)) {
			throw new IllegalStateException("Apply decoded entities to client data only");
		}
		stations.forEach(station -> update(station, data.stations, data.stationIdMap.get(station.getId())));
		platforms.forEach(platform -> update(platform, data.platforms, data.platformIdMap.get(platform.getId())));
		sidings.forEach(siding -> update(siding, data.sidings, data.sidingIdMap.get(siding.getId())));
		final LongArrayList hiddenRouteIds = new LongArrayList();
		routes.forEach(route -> {
			update(route, data.routes, data.routeIdMap.get(route.getId()));
			if (route.getHidden()) {
				hiddenRouteIds.add(route.getId());
			}
		});
		depots.forEach(depot -> update(depot, data.depots, data.depotIdMap.get(depot.getId())));
		rails.forEach(rail -> update(rail, data.rails, data.railIdMap.get(rail.getHexId())));
		simplifiedRoutes.forEach(simplifiedRoute -> update(simplifiedRoute, data.simplifiedRoutes, data.simplifiedRoutes.stream().filter(existingSimplifiedRoute -> existingSimplifiedRoute.getId() == simplifiedRoute.getId()).findFirst().orElse(null)));
		data.simplifiedRoutes.removeIf(simplifiedRoute -> hiddenRouteIds.contains(simplifiedRoute.getId()));
		homes.forEach(home -> update(home, data.homes, data.homeIdMap.get(home.getId())));
		landmarks.forEach(landmark -> update(landmark, data.landmarks, data.landmarkIdMap.get(landmark.getId())));
		data.sync();
	}

	public void addDepot(Depot depot) {
		// The simulator can start another generation before the client thread encodes this batch.
		final var fields = new DepotCommon.Fields(depot);
		fields.routeIds = fields.routeIds.clone();
		fields.frequencies = fields.frequencies.clone();
		fields.realTimeDepartures = fields.realTimeDepartures.clone();
		fields.generationErrors = fields.generationErrors.clone();
		depots.add(new DepotCommon(fields, data));
	}

	ObjectArrayList<Station> getStations() {
		return stations;
	}

	ObjectArrayList<Platform> getPlatforms() {
		return platforms;
	}

	ObjectArrayList<SidingCommon> getSidings() {
		return sidings;
	}

	ObjectArrayList<Route> getRoutes() {
		return routes;
	}

	ObjectArrayList<SimplifiedRoute> getSimplifiedRoutes() {
		return simplifiedRoutes;
	}

	ObjectArrayList<DepotCommon> getDepots() {
		return depots;
	}

	ObjectArrayList<Rail> getRails() {
		return rails;
	}

	ObjectArrayList<HomeCommon> getHomes() {
		return homes;
	}

	ObjectArrayList<LandmarkCommon> getLandmarks() {
		return landmarks;
	}

	private static <T> void update(T newData, ObjectSet<T> dataSet, @Nullable T existingData) {
		if (existingData != null) {
			dataSet.remove(existingData);
		}
		dataSet.add(newData);
	}
}
