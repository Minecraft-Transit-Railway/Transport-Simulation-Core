package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.*;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.mtr.core.map.UpdateDynmap;
import org.mtr.core.map.UpdateSquaremap;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.simulation.Simulator;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * In-memory model shared between simulator-side ({@link Simulator}) and client-side
 * ({@link ClientData}) instances.
 *
 * <p>Holds the canonical {@link ObjectArraySet}s of every domain entity (stations, platforms,
 * sidings, routes, depots, lifts, rails, homes, landmarks) plus the cached {@code *IdMap} lookups
 * those entities expose to each other. {@code Simulator} is the single mutator on the simulation
 * thread; {@code ClientData} is fed by incoming wire updates.</p>
 */
@Log4j2
public abstract class Data {

	private long currentMillis;

	public final ObjectArraySet<Station> stations = new ObjectArraySet<>();
	public final ObjectArraySet<Platform> platforms = new ObjectArraySet<>();
	public final ObjectArraySet<Siding> sidings = new ObjectArraySet<>();
	public final ObjectArraySet<Route> routes = new ObjectArraySet<>();
	public final ObjectArraySet<Depot> depots = new ObjectArraySet<>();
	public final ObjectArraySet<Lift> lifts = new ObjectArraySet<>();
	public final ObjectArraySet<Rail> rails = new ObjectArraySet<>();
	public final ObjectArraySet<Home> homes = new ObjectArraySet<>();
	public final ObjectArraySet<Landmark> landmarks = new ObjectArraySet<>();

	public final Long2ObjectOpenHashMap<Station> stationIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Platform> platformIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Siding> sidingIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Route> routeIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Depot> depotIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Lift> liftIdMap = new Long2ObjectOpenHashMap<>();
	public final Object2ObjectOpenHashMap<String, Rail> railIdMap = new Object2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Home> homeIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Landmark> landmarkIdMap = new Long2ObjectOpenHashMap<>();

	public final Object2ObjectOpenHashMap<Position, Object2ObjectOpenHashMap<Position, Rail>> positionsToRail = new Object2ObjectOpenHashMap<>();
	public final Object2ObjectOpenHashMap<Position, Rail> runwaysInbound = new Object2ObjectOpenHashMap<>();
	public final ObjectOpenHashSet<Position> runwaysOutbound = new ObjectOpenHashSet<>();
	public final Long2ObjectOpenHashMap<Position> platformIdToPosition = new Long2ObjectOpenHashMap<>();
	public final PointsManager pointsManager = new PointsManager();

	public void sync() {
		try {
			// clear rail connections
			// write rail connections
			positionsToRail.clear();
			rails.forEach(rail -> rail.writePositionsToRailCache(positionsToRail));
			rails.forEach(rail -> rail.writeConnectedRailsCacheFromMap(positionsToRail));
			pointsManager.rebuild(positionsToRail);

			// clear runways
			// write runways
			runwaysInbound.clear();
			runwaysOutbound.clear();
			rails.forEach(rail -> {
				if (rail.canConnectRemotely()) {
					final Position position1 = rail.getPosition1();
					final Position position2 = rail.getPosition2();
					if (rail.speedLimit1MetersPerMillisecond > 0) {
						if (positionsToRail.get(position1).size() == 1) {
							runwaysInbound.put(position1, rail);
						}
						if (positionsToRail.get(position2).size() == 1) {
							runwaysOutbound.add(position2);
						}
					}
					if (rail.speedLimit2MetersPerMillisecond > 0) {
						if (positionsToRail.get(position2).size() == 1) {
							runwaysInbound.put(position2, rail);
						}
						if (positionsToRail.get(position1).size() == 1) {
							runwaysOutbound.add(position1);
						}
					}
				}
			});

			if (this instanceof Simulator) {
				platforms.removeIf(SavedRailBase::isInvalidSavedRail);
				sidings.removeIf(SavedRailBase::isInvalidSavedRail);
			}

			mapIds(stationIdMap, stations);
			mapIds(platformIdMap, platforms);
			mapIds(sidingIdMap, sidings);
			mapIds(routeIdMap, routes);
			mapIds(depotIdMap, depots);
			mapIds(liftIdMap, lifts);
			mapIds(railIdMap, rails);
			mapIds(homeIdMap, homes);
			mapIds(landmarkIdMap, landmarks);

			mapAreasAndSavedRails(platforms, stations);
			mapAreasAndSavedRails(sidings, depots);

			// clear platform routes
			// clear platform route colors
			// clear platform to position
			// write platform to position
			platformIdToPosition.clear();
			platforms.forEach(platform -> {
				platform.routes.clear();
				platform.routeColors.clear();
				platformIdToPosition.put(platform.getId(), platform.getMidPosition());
			});

			// clear route depots
			// write route platforms
			// write route platform routes
			// write route platform colors
			routes.forEach(route -> {
				route.depots.clear();
				route.getRoutePlatforms().forEach(routePlatformData -> routePlatformData.writePlatformCache(route, platformIdMap));
				route.getRoutePlatforms().removeIf(routePlatformData -> routePlatformData.platform == null);
			});

			// clear depot routes
			// write route depots
			// write depot routes
			// clear all platforms in route
			// write all platforms in route
			// write path data cache
			depots.forEach(depot -> {
				depot.writeRouteCache(routeIdMap);
				depot.writePathCache();
			});

			// clear station connections
			// write station connections using spatial grid for efficiency
			final long gridSize = 500;
			final Long2ObjectOpenHashMap<ObjectArrayList<Station>> stationGrid = new Long2ObjectOpenHashMap<>();
			stations.forEach(station -> {
				station.connectedStations.clear();
				if (!SimpleAreaBase.validCorners(station)) {
					return;
				}
				final long minCellX = Math.floorDiv(station.getMinX(), gridSize);
				final long maxCellX = Math.floorDiv(station.getMaxX(), gridSize);
				final long minCellZ = Math.floorDiv(station.getMinZ(), gridSize);
				final long maxCellZ = Math.floorDiv(station.getMaxZ(), gridSize);
				for (long cx = minCellX; cx <= maxCellX; cx++) {
					for (long cz = minCellZ; cz <= maxCellZ; cz++) {
						stationGrid.computeIfAbsent((cx << 32) | (cz & 0xFFFFFFFFL), key -> new ObjectArrayList<>()).add(station);
					}
				}
			});
			stations.forEach(station1 -> {
				if (!SimpleAreaBase.validCorners(station1)) {
					return;
				}
				final long minCellX = Math.floorDiv(station1.getMinX(), gridSize);
				final long maxCellX = Math.floorDiv(station1.getMaxX(), gridSize);
				final long minCellZ = Math.floorDiv(station1.getMinZ(), gridSize);
				final long maxCellZ = Math.floorDiv(station1.getMaxZ(), gridSize);
				for (long cx = minCellX; cx <= maxCellX; cx++) {
					for (long cz = minCellZ; cz <= maxCellZ; cz++) {
						final ObjectArrayList<Station> cell = stationGrid.get((cx << 32) | (cz & 0xFFFFFFFFL));
						if (cell != null) {
							cell.forEach(station2 -> {
								if (station1 != station2 && station1.intersecting(station2)) {
									station1.connectedStations.add(station2);
								}
							});
						}
					}
				}
			});

			if (this instanceof final Simulator simulator) {
				try {
					UpdateSquaremap.updateSquaremap(simulator);
				} catch (NoClassDefFoundError e) {
					// Squaremap is an optional compile-only dependency — ignore at debug level if absent.
					log.debug("Squaremap classes not on the classpath; skipping integration", e);
				} catch (Exception e) {
					log.error("Failed to update Squaremap integration", e);
				}
				try {
					UpdateDynmap.updateDynmap(simulator);
				} catch (NoClassDefFoundError e) {
					// Dynmap is an optional compile-only dependency — ignore at debug level if absent.
					log.debug("Dynmap classes not on the classpath; skipping integration", e);
				} catch (Exception e) {
					log.error("Failed to update Dynmap integration", e);
				}
			}
		} catch (Exception e) {
			log.error("Failed to sync data after simulation tick", e);
		}
	}

	public final long getCurrentMillis() {
		return currentMillis;
	}

	protected final void setCurrentMillis(long currentMillis) {
		this.currentMillis = currentMillis;
	}

	public static <T, U, V, W extends Map<T, X>, X extends Map<U, V>> V tryGet(W map, T key1, U key2, V defaultValue) {
		final V result = tryGet(map, key1, key2);
		return result == null ? defaultValue : result;
	}

	@Nullable
	public static <T, U, V, W extends Map<T, X>, X extends Map<U, V>> V tryGet(W map, T key1, U key2) {
		final Map<U, V> innerMap = map.get(key1);
		if (innerMap == null) {
			return null;
		} else {
			return innerMap.get(key2);
		}
	}

	public static <T, U, V extends Map<T, W>, W extends Collection<U>> void put(V map, T key, U newValue, Supplier<W> innerSetSupplier) {
		final W innerSet = map.get(key);
		final W newInnerSet;
		if (innerSet == null) {
			newInnerSet = innerSetSupplier.get();
			map.put(key, newInnerSet);
		} else {
			newInnerSet = innerSet;
		}
		newInnerSet.add(newValue);
	}

	public static <T, U, V extends Map<T, W>, W extends Collection<U>, X extends Collection<U>> void put(V map, T key, X newValue, Supplier<W> innerSetSupplier) {
		final W innerSet = map.get(key);
		final W newInnerSet;
		if (innerSet == null) {
			newInnerSet = innerSetSupplier.get();
			map.put(key, newInnerSet);
		} else {
			newInnerSet = innerSet;
		}
		newInnerSet.addAll(newValue);
	}

	public static <T, U, V, W extends Map<T, X>, X extends Map<U, V>> void put(W map, T key1, U key2, Function<@Nullable V, V> putValue, Supplier<X> innerMapSupplier) {
		final X innerMap = map.get(key1);
		final X newInnerMap;
		if (innerMap == null) {
			newInnerMap = innerMapSupplier.get();
			map.put(key1, newInnerMap);
		} else {
			newInnerMap = innerMap;
		}
		newInnerMap.put(key2, putValue.apply(newInnerMap.get(key2)));
	}

	private static <U extends NameColorDataBase> void mapIds(Long2ObjectMap<U> map, ObjectSet<U> source) {
		map.clear();
		source.forEach(data -> map.put(data.getId(), data));
	}

	private static <U extends SerializedDataBaseWithId> void mapIds(Object2ObjectMap<String, U> map, ObjectSet<U> source) {
		map.clear();
		source.forEach(data -> map.put(data.getHexId(), data));
	}

	private static <U extends SavedRailBase<U, V>, V extends AreaBase<V, U>> void mapAreasAndSavedRails(ObjectArraySet<U> savedRails, ObjectArraySet<V> areas) {
		areas.forEach(area -> area.savedRails.clear());
		savedRails.forEach(savedRail -> {
			savedRail.area = null;
			final Position pos = savedRail.getMidPosition();
			for (final V area : areas) {
				if (area.isTransportMode(savedRail) && area.inArea(pos)) {
					savedRail.area = area;
					area.savedRails.add(savedRail);
					break;
				}
			}
			savedRail.updateRailCache();
		});
	}
}
