package org.mtr.core.simulation;

import it.unimi.dsi.fastutil.ints.IntIntImmutablePair;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.*;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.mtr.core.data.*;
import org.mtr.core.directions.DirectionsFinder;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.servlet.MessageQueue;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.servlet.QueueObject;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Per-dimension simulation engine — one {@link Simulator} per Minecraft world / dimension.
 *
 * <p>The simulator owns the in-memory graph of stations, platforms, sidings, routes, depots,
 * lifts, rails, homes, landmarks and clients for its dimension, and ticks them forward in
 * one-second slices via {@link #tickUntilCaughtUp()}. State mutation is single-threaded: any
 * cross-thread work (HTTP servlets, embedding mod callbacks) must be marshalled through
 * {@link #run(Runnable)} so it executes on the simulator's own thread.</p>
 *
 * <p>Persistence is delegated to {@link FileLoader} — one per top-level entity type. Saves are
 * incremental. Shutdown also considers deferred changes.</p>
 */
@Log4j2
public class Simulator extends Data implements Utilities {

	public final TrainSignaling trainSignaling = new TrainSignaling(this);
	public final PathSignalConfiguration pathSignals = new PathSignalConfiguration();
	public final ObjectArraySet<Siding> sidings = new ObjectArraySet<>();
	public final ObjectArraySet<Depot> depots = new ObjectArraySet<>();
	public final ObjectArraySet<Home> homes = new ObjectArraySet<>();
	public final ObjectArraySet<Landmark> landmarks = new ObjectArraySet<>();

	public final Long2ObjectOpenHashMap<Siding> sidingIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Depot> depotIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Home> homeIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<Landmark> landmarkIdMap = new Long2ObjectOpenHashMap<>();

	public boolean hasOtherTrainOnRail(Position first, Position second, double length, long vehicleId) {
		return anyTrainPositionMatches(first, second, positions -> positions.getClosestOverlap(0, length, false, vehicleId) >= 0);
	}

	public boolean anyTrainPositionMatches(Position first, Position second, Predicate<VehiclePosition> matches) {
		final boolean reversed = first.compareTo(second) > 0;
		for (final var frame : vehiclePositions.get(TransportMode.TRAIN.ordinal())) {
			final VehiclePosition positions = Data.tryGet(frame, reversed ? second : first, reversed ? first : second);
			if (positions != null && matches.test(positions)) return true;
		}
		return false;
	}

	@Override
	protected void syncLocalData() {
		sidings.removeIf(SavedRailBase::isInvalidSavedRail);
		// Direct deletion, invalid rails and failed siding ticks all converge here.
		final Siding[] previousSidings = sidingIdMap.values().toArray(Siding[]::new);
		mapIds(sidingIdMap, sidings);
		mapIds(depotIdMap, depots);
		mapIds(homeIdMap, homes);
		mapIds(landmarkIdMap, landmarks);
		depots.forEach(depot -> depot.savedRails.clear());
		sidings.forEach(siding -> {
			final Depot depot = bindSiding(siding, depots);
			if (depot != null) {
				depot.savedRails.add(siding);
			}
		});
		depots.forEach(depot -> {
			depot.writeRouteCache(routeIdMap);
			depot.writePathCache();
		});

		// Finish pending generation only after the surviving sidings have been rebound.
		for (final Siding siding : previousSidings) {
			if (sidingIdMap.get(siding.getId()) != siding) {
				siding.clearVehicles();
				final Depot depot = siding.getArea();
				if (depot != null && depotIdMap.get(depot.getId()) == depot) depot.onSidingRemoved(siding);
			}
		}
	}

	private long lastMillis;
	private boolean autoSave = false;
	private long gameMillis;
	/**
	 * Real-time milliseconds per in-game day or {@code 0} if unknown / paused; default = 20 in-game minutes ≈ Minecraft's vanilla rate.
	 */
	@Getter
	private long gameMillisPerDay = DEFAULT_GAME_MILLIS_PER_DAY;
	/**
	 * Whether the daylight cycle (and therefore the in-game clock) is currently advancing.
	 */
	@Getter
	private boolean isTimeMoving;
	private long lastSetGameMillisMidnight;
	private int currentPassengerDirectionsRequests;

	/**
	 * Connected dashboard / mod clients for this dimension.
	 */
	public final ObjectArraySet<Client> clients = new ObjectArraySet<>();
	/**
	 * Stable dimension identifier (e.g. {@code "minecraft/overworld"}).
	 */
	public final String dimension;
	/**
	 * Identifiers of every dimension hosted in the same process — used for cross-dimension routing.
	 */
	public final String[] dimensions;
	/**
	 * Background path-finder for passenger directions queries.
	 */
	public final DirectionsFinder directionsFinder = new DirectionsFinder(this);

	private final FileLoader<Station> fileLoaderStations;
	private final FileLoader<Platform> fileLoaderPlatforms;
	private final FileLoader<Siding> fileLoaderSidings;
	private final FileLoader<Route> fileLoaderRoutes;
	private final FileLoader<Depot> fileLoaderDepots;
	private final FileLoader<Lift> fileLoaderLifts;
	private final FileLoader<Rail> fileLoaderRails;
	private final FileLoader<Home> fileLoaderHomes;
	private final FileLoader<Landmark> fileLoaderLandmarks;
	private final FileLoader<Settings> fileLoaderSettings;
	private final PathSignalStorage pathSignalStorage;
	private final Consumer<Settings> writeSettings;
	private final MessageQueue<Runnable> queuedRuns = new MessageQueue<>();
	private final ObjectImmutableList<ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>>> vehiclePositions;
	private final Object2LongOpenHashMap<UUID> ridingVehicleIds = new Object2LongOpenHashMap<>();
	private final MessageQueue<QueueObject<?>> messageQueueC2S = new MessageQueue<>();
	private final MessageQueue<QueueObject<?>> messageQueueS2C = new MessageQueue<>();
	private final LongOpenHashSet jammedRouteIds = new LongOpenHashSet();
	private final LongOpenHashSet previouslyJammedRouteIds = new LongOpenHashSet();

	private static final Client[] EMPTY_CLIENTS = new Client[0];

	/**
	 * If the simulation falls more than this many milliseconds behind wall clock, log a notice and
	 * fast-forward in one-second slices until caught up. Picked at two minutes as a balance between
	 * "noisy log on a sluggish host" and "silent multi-hour drift".
	 */
	private static final int SIMULATION_DIFFERENCE_LOGGING_THRESHOLD = 120000;
	private static final int MAX_CATCH_UP_TICKS = 5;
	private static final int MAX_PASSENGER_DIRECTIONS_REQUESTS = 512;
	/**
	 * Default in-game day length in real-time milliseconds (20 in-game minutes).
	 */
	private static final long DEFAULT_GAME_MILLIS_PER_DAY = 20L * 60 * MILLIS_PER_SECOND;

	/**
	 * Load a dimension from disk and bring its in-memory graph up to a tickable state.
	 *
	 * @param dimension           identifier of the dimension being loaded
	 * @param dimensions          identifiers of every dimension hosted in the same process
	 * @param rootPath            root data directory; per-dimension state lives under {@code rootPath/<dimension>}
	 * @param threadedFileLoading if {@code true}, fan file reads out across a thread pool
	 */
	public Simulator(String dimension, String[] dimensions, Path rootPath, boolean threadedFileLoading) {
		this(SaveDataMigration.prepareDimension(rootPath, dimension), dimension, dimensions, threadedFileLoading);
	}

	/** Complete preflight and migration for the whole world before creating the first simulator. */
	public static ObjectImmutableList<Simulator> loadAll(Path rootPath, String[] dimensions, boolean threadedFileLoading) {
		SaveDataMigration.prepare(rootPath, dimensions);
		final ObjectArrayList<Simulator> simulators = new ObjectArrayList<>();
		for (final String dimension : dimensions) {
			simulators.add(new Simulator(rootPath.resolve(dimension), dimension, dimensions, threadedFileLoading));
		}
		return new ObjectImmutableList<>(simulators);
	}

	private Simulator(Path savePath, String dimension, String[] dimensions, boolean threadedFileLoading) {
		this.dimension = dimension;
		this.dimensions = dimensions;

		// Load directed signals before depot initialization compiles siding plans.
		pathSignalStorage = new PathSignalStorage(savePath, pathSignals);

		// Load data
		final ObjectLongImmutablePair<FileLoaderHolder> fileLoaderHolderAndDuration = Utilities.measureDuration(() ->
			new FileLoaderHolder(
				new FileLoader<>(stations, savePath, "stations", threadedFileLoading, in -> Station.decodeAllSaved(in, this), Station::encodeAllSaved, Station::encodeTracked),
				new FileLoader<>(platforms, savePath, "platforms", threadedFileLoading, in -> Platform.decodeAllSaved(in, this), Platform::encodeAllSaved, Platform::encodeTracked),
				new FileLoader<>(sidings, savePath, "sidings", threadedFileLoading, in -> Siding.decodeAllSaved(in, this), Siding::encodeAllSaved, Siding::encodeTracked, Siding::encodeTrackedDeferred, FileLoader.Frequency.ALWAYS_DEFERRED),
				new FileLoader<>(routes, savePath, "routes", threadedFileLoading, in -> Route.decodeAllSaved(in, this), Route::encodeAllSaved, Route::encodeTracked),
				new FileLoader<>(depots, savePath, "depots", threadedFileLoading, in -> Depot.decodeAllSaved(in, this), Depot::encodeAllSaved, Depot::encodeTracked, Depot::encodeTrackedDeferred, FileLoader.Frequency.ON_CHANGE),
				new FileLoader<>(lifts, savePath, "lifts", threadedFileLoading, in -> Lift.decodeAllSaved(in, this), Lift::encodeAllSaved, Lift::encodeTracked),
				new FileLoader<>(rails, savePath, "rails", threadedFileLoading, Rail::decodeAllSaved, Rail::encodeAllSaved, Rail::encodeTracked),
				new FileLoader<>(homes, savePath, "homes", threadedFileLoading, in -> Home.decodeAllSaved(in, this), Home::encodeAllSaved, Home::encodeTracked),
				new FileLoader<>(landmarks, savePath, "landmarks", threadedFileLoading, in -> new Landmark(Landmark.Fields.decodeAllSaved(in), this), Landmark::encodeAllSaved, Landmark::encodeTracked)
			)
		);
		fileLoaderStations = fileLoaderHolderAndDuration.left().fileLoaderStations;
		fileLoaderPlatforms = fileLoaderHolderAndDuration.left().fileLoaderPlatforms;
		fileLoaderSidings = fileLoaderHolderAndDuration.left().fileLoaderSidings;
		fileLoaderRoutes = fileLoaderHolderAndDuration.left().fileLoaderRoutes;
		fileLoaderDepots = fileLoaderHolderAndDuration.left().fileLoaderDepots;
		fileLoaderLifts = fileLoaderHolderAndDuration.left().fileLoaderLifts;
		fileLoaderRails = fileLoaderHolderAndDuration.left().fileLoaderRails;
		fileLoaderHomes = fileLoaderHolderAndDuration.left().fileLoaderHomes;
		fileLoaderLandmarks = fileLoaderHolderAndDuration.left().fileLoaderLandmarks;
		log.info("Data loading complete for {} in {} second(s)", dimension, (float) fileLoaderHolderAndDuration.rightLong() / MILLIS_PER_SECOND);

		// Initialize cache
		sync();
		depots.forEach(Depot::init);

		final ObjectArrayList<ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>>> tempVehiclePositions = new ObjectArrayList<>();
		for (int i = 0; i < TransportMode.values().length; i++) {
			final ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositionsForTransportMode = new ObjectArrayList<>();
			vehiclePositionsForTransportMode.add(new Object2ObjectAVLTreeMap<>());
			vehiclePositionsForTransportMode.add(new Object2ObjectAVLTreeMap<>());
			tempVehiclePositions.add(vehiclePositionsForTransportMode);
		}
		vehiclePositions = new ObjectImmutableList<>(tempVehiclePositions);
		sidings.forEach(siding -> siding.initVehiclePositions(vehiclePositions.get(siding.getTransportModeOrdinal()).get(1)));
		homes.forEach(Home::writeVehicleCache);

		// Load settings
		final ObjectArraySet<Settings> settings = new ObjectArraySet<>();
		fileLoaderSettings = new FileLoader<>(settings, savePath, "settings", threadedFileLoading, Settings::decodeAllSaved, Settings::encodeAllSaved, Settings::encodeTracked);
		writeSettings = newSettings -> {
			settings.clear();
			settings.add(newSettings);
		};

		// Set the last simulated millis
		setCurrentMillis(Utilities.getElement(new ObjectArrayList<>(settings), 0, new Settings(0)).getLastSimulationMillis());
	}

	/**
	 * Catch the simulation up to wall clock and log a notice if it had drifted by more than
	 * {@link #SIMULATION_DIFFERENCE_LOGGING_THRESHOLD} milliseconds. If the drift exceeds an hour,
	 * deployed vehicles are cleared and only the bounded catch-up window is replayed.
	 */
	public void tick() {
		final long totalDifference = System.currentTimeMillis() - getCurrentMillis();
		if (totalDifference >= SIMULATION_DIFFERENCE_LOGGING_THRESHOLD) {
			if (totalDifference > MILLIS_PER_HOUR) {
				// Replaying an hour synchronously can permanently trap an overloaded simulation worker.
				setCurrentMillis(System.currentTimeMillis() - (long) MAX_CATCH_UP_TICKS * MILLIS_PER_SECOND);
				sidings.forEach(Siding::clearActiveVehicles);
			}
			final ObjectLongImmutablePair<Integer> ticksAndDuration = Utilities.measureDuration(this::tickUntilCaughtUp);
			log.info(
				"Simulation difference of {}h{}m for {} caught up with {} ticks in {} second(s)",
				totalDifference / MILLIS_PER_SECOND / (MILLIS_PER_HOUR / MILLIS_PER_SECOND), (totalDifference / MILLIS_PER_SECOND / (MILLIS_PER_MINUTE / MILLIS_PER_SECOND)) % (MILLIS_PER_MINUTE / MILLIS_PER_SECOND),
				dimension,
				ticksAndDuration.left(),
				(float) ticksAndDuration.rightLong() / MILLIS_PER_SECOND
			);
		} else {
			tickUntilCaughtUp();
		}
	}

	/**
	 * Schedule an automatic save on the next tick. Returns immediately.
	 */
	public void save() {
		autoSave = true;
	}

	/**
	 * Include deferred changes in the final save.
	 */
	public void stop() {
		save(false);
	}

	/**
	 * Compare {@code millis} to the last-tick / current-tick window, accounting for day-wrap.
	 *
	 * @param millis Milliseconds to check
	 * @return 1 if upcoming, 0 if current, -1 if passed
	 */
	public int matchMillis(long millis) {
		if (Utilities.circularDifference(getCurrentMillis(), millis, MILLIS_PER_DAY) < 0) {
			return 1;
		} else {
			return Utilities.circularDifference(millis, lastMillis, MILLIS_PER_DAY) > 0 ? 0 : -1;
		}
	}

	/**
	 * Fast-forward the listed depots through one full in-game day in one-second slices, leaving
	 * the simulator's clock unchanged. Used by the dashboard "instant deploy" button so depot
	 * vehicles are immediately spawned on every siding.
	 *
	 * <p>Jam state is rotated once per synthetic second and restored afterwards. This mirrors a
	 * normal tick's one-tick hand-off, while preventing congestion encountered during the replay
	 * from suppressing deployment for the whole day or leaking into the live simulation.</p>
	 */
	public void instantDeployDepots(ObjectArrayList<Depot> depotsToInstantDeploy) {
		final long oldLastMillis = lastMillis;
		final long oldCurrentMillis = getCurrentMillis();
		final LongOpenHashSet oldJammedRouteIds = new LongOpenHashSet(jammedRouteIds);
		final LongOpenHashSet oldPreviouslyJammedRouteIds = new LongOpenHashSet(previouslyJammedRouteIds);

		try {
			for (int i = 0; i < MILLIS_PER_DAY; i += MILLIS_PER_SECOND) {
				lastMillis = getCurrentMillis();
				setCurrentMillis(lastMillis + MILLIS_PER_SECOND);
				previouslyJammedRouteIds.clear();
				previouslyJammedRouteIds.addAll(jammedRouteIds);
				jammedRouteIds.clear();
				depotsToInstantDeploy.forEach(depot -> depot.savedRails.forEach(siding -> siding.simulateVehicles(MILLIS_PER_SECOND, null)));
			}
		} finally {
			lastMillis = oldLastMillis;
			setCurrentMillis(oldCurrentMillis);
			jammedRouteIds.clear();
			jammedRouteIds.addAll(oldJammedRouteIds);
			previouslyJammedRouteIds.clear();
			previouslyJammedRouteIds.addAll(oldPreviouslyJammedRouteIds);
		}
	}

	/**
	 * Convenience overload of {@link #instantDeployDepots(ObjectArrayList)} that selects depots by
	 * a name {@code filter} via {@link NameColorDataBase#getDataByName}.
	 *
	 * @param simulator simulator whose depots are scanned (typically {@code this} — kept as a
	 *                  parameter so the method matches the embedding mod's existing signature)
	 * @param filter    case-insensitive name filter
	 */
	public void instantDeployDepotsByName(Simulator simulator, String filter) {
		instantDeployDepots(NameColorDataBase.getDataByName(simulator.depots, filter));
	}

	/**
	 * @param gameMillis       the number of real-time milliseconds since midnight of the in-game time
	 * @param gameMillisPerDay the total number of real-time milliseconds of one in-game day
	 * @param isTimeMoving     whether the daylight cycle is on
	 */
	public void setGameTime(long gameMillis, long gameMillisPerDay, boolean isTimeMoving) {
		this.gameMillis = gameMillisPerDay > 0 ? gameMillis % gameMillisPerDay : gameMillis;
		this.gameMillisPerDay = gameMillisPerDay;
		this.isTimeMoving = isTimeMoving;
		lastSetGameMillisMidnight = getCurrentMillis() - gameMillis;
		depots.forEach(Depot::generatePlatformDirectionsAndWriteDeparturesToSidings);
	}

	/**
	 * @return milliseconds after epoch of the first midnight in-game
	 */
	public long getMillisOfGameMidnight() {
		return gameMillisPerDay > 0 && isTimeMoving ? Math.max(0, lastSetGameMillisMidnight - lastSetGameMillisMidnight / gameMillisPerDay * gameMillisPerDay) : 0;
	}

	/**
	 * @return the game hour (0-23)
	 */
	public int getGameHour() {
		return getGameHourAt(getCurrentMillis());
	}

	/**
	 * @param simulationMillis target simulation timestamp
	 * @return normalized in-game milliseconds in [0, gameMillisPerDay), projected from current
	 * simulator time if game time is moving
	 */
	public long getGameMillisAt(long simulationMillis) {
		if (gameMillisPerDay <= 0) {
			return 0;
		}

		final long projectedGameMillis = isTimeMoving ? gameMillis + (simulationMillis - getCurrentMillis()) : gameMillis;
		return Math.floorMod(projectedGameMillis, gameMillisPerDay);
	}

	/**
	 * @param simulationMillis target simulation timestamp
	 * @return projected in-game hour (0-23) at {@code simulationMillis}
	 */
	public int getGameHourAt(long simulationMillis) {
		return gameMillisPerDay > 0 ? (int) (getGameMillisAt(simulationMillis) * HOURS_PER_DAY / gameMillisPerDay) : 0;
	}

	/**
	 * Map an in-game day offset (0..{@link Utilities#MILLIS_PER_DAY}) to an absolute simulation
	 * timestamp using the current game-day scale.
	 */
	public long getSimulationMillisAtGameDayOffset(long gameDayOffsetMillis) {
		if (gameMillisPerDay <= 0) {
			return getCurrentMillis();
		}

		return getMillisOfGameMidnight() + Math.floorMod(gameDayOffsetMillis, (long) MILLIS_PER_DAY) * gameMillisPerDay / MILLIS_PER_DAY;
	}

	/**
	 * For in-game schedules, when game time is paused we pin frequency lookup to the current game
	 * hour; when moving, use the iterated schedule hour.
	 */
	public int getScheduleFrequencyHour(int iteratedHour) {
		return isTimeMoving ? iteratedHour : getGameHour();
	}

	/**
	 * Limit how many new passenger direction requests enter CSA per simulation tick to keep latency
	 * stable on very large maps.
	 */
	public boolean tryConsumePassengerDirectionsRequestBudget() {
		if (currentPassengerDirectionsRequests >= MAX_PASSENGER_DIRECTIONS_REQUESTS) {
			return false;
		} else {
			currentPassengerDirectionsRequests++;
			return true;
		}
	}

	/**
	 * Queue a {@link Runnable} to execute on the simulator thread at the start of the next tick.
	 * Used by HTTP servlets and the embedding mod to safely mutate simulator state without
	 * crossing threads.
	 */
	public void run(Runnable runnable) {
		queuedRuns.put(runnable);
	}

	/**
	 * Enqueue a client-to-server message; processed during the next tick.
	 */
	public void sendMessageC2S(QueueObject<?> queueObject) {
		messageQueueC2S.put(queueObject);
	}

	/**
	 * Push a server-to-client message into the outgoing queue. The optional {@code consumer} is
	 * invoked on the simulator thread when the matching response payload of type
	 * {@code responseDataClass} arrives back from the client.
	 */
	public <T> void sendMessageS2C(String key, Object data, @Nullable Consumer<T> consumer, @Nullable Class<T> responseDataClass) {
		messageQueueS2C.put(new QueueObject<>(key, data, consumer == null ? null : responseData -> run(() -> consumer.accept(responseData)), responseDataClass));
	}

	/**
	 * Drain all pending S2C messages and feed each into {@code callback}.
	 */
	public void processMessagesS2C(Consumer<QueueObject<?>> callback) {
		messageQueueS2C.process(callback);
	}

	/**
	 * @return whether the entity {@code uuid} is currently riding {@code vehicleId}
	 */
	public boolean isRiding(UUID uuid, long vehicleId) {
		return ridingVehicleIds.getLong(uuid) == vehicleId;
	}

	/**
	 * Record that the entity {@code uuid} has boarded {@code vehicleId}.
	 */
	public void ride(UUID uuid, long vehicleId) {
		ridingVehicleIds.put(uuid, vehicleId);
	}

	/**
	 * Record that the entity {@code uuid} has dismounted whatever vehicle it was riding.
	 */
	public void stopRiding(UUID uuid) {
		ridingVehicleIds.removeLong(uuid);
	}

	/**
	 * @return whether the route is currently considered jammed for pathfinding purposes.
	 */
	public boolean isRouteJammed(long routeId) {
		return routeId != 0 && (jammedRouteIds.contains(routeId) || previouslyJammedRouteIds.contains(routeId));
	}

	/**
	 * Mark a route as jammed for the current tick so CSA/path searches avoid it.
	 */
	public void markRouteJammed(long routeId) {
		if (routeId != 0) {
			jammedRouteIds.add(routeId);
		}
	}

	/**
	 * @param uuid riding entity to look up
	 * @return the next platform of the vehicle being ridden by {@code uuid}, or {@code null} if
	 * the entity is not riding anything or its vehicle has no upcoming platform.
	 */
	@Nullable
	public Platform getNextPlatformOfRidingVehicle(UUID uuid) {
		final @Nullable Platform[] platform = {null};
		sidings.forEach(siding -> siding.iterateVehiclesAndRidingEntities((vehicleExtraData, vehicleRidingEntity) -> {
			if (vehicleRidingEntity.uuid.equals(uuid)) {
				final Platform checkPlatform = platformIdMap.get(vehicleExtraData.getNextPlatformId());
				if (checkPlatform != null) {
					platform[0] = checkPlatform;
				}
			}
		}));
		return platform[0];
	}

	/**
	 * Simulates the system in one-second intervals until caught up, subject to a bounded work budget.
	 * If simulation work itself is slower than wall clock, remaining elapsed time is skipped instead
	 * of trapping the scheduler in an unbounded catch-up loop.
	 *
	 * @return the number of ticks it took
	 */
	private int tickUntilCaughtUp() {
		int ticks = 0;
		while (ticks < MAX_CATCH_UP_TICKS) {
			ticks++;
			final long totalDifference = System.currentTimeMillis() - getCurrentMillis();
			if (totalDifference > MILLIS_PER_SECOND) {
				tick(MILLIS_PER_SECOND);
			} else {
				tick(Math.max(0, totalDifference));
				return ticks;
			}
		}

		final long currentWallTime = System.currentTimeMillis();
		final long skippedMillis = currentWallTime - getCurrentMillis();
		if (skippedMillis > MILLIS_PER_SECOND) {
			sidings.forEach(siding -> siding.iterateVehicles(vehicle -> vehicle.skipSimulationTime(skippedMillis)));
			lastMillis = currentWallTime;
			setCurrentMillis(currentWallTime);
			log.warn("Simulation {} skipped {}ms after reaching the {}-tick catch-up budget", dimension, skippedMillis, MAX_CATCH_UP_TICKS);
		}

		return ticks;
	}

	/**
	 * The main simulation tick loop
	 *
	 * @param millisElapsed the number of milliseconds since the last tick
	 */
	private void tick(long millisElapsed) {
		try {
			step(millisElapsed);
		} catch (Throwable e) {
			log.fatal("", e);
		}
	}

	ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> trainPositionFrames() {
		return vehiclePositions.get(TransportMode.TRAIN.ordinal());
	}

	// Advance exactly once. The caller decides how a failed step should be reported.
	void step(long millisElapsed) {
		lastMillis = getCurrentMillis();
		setCurrentMillis(lastMillis + millisElapsed);
		currentPassengerDirectionsRequests = 0;

		vehiclePositions.forEach(vehiclePositionsForTransportMode -> {
			if (!vehiclePositionsForTransportMode.isEmpty()) {
				vehiclePositionsForTransportMode.removeFirst();
			}
			vehiclePositionsForTransportMode.add(new Object2ObjectAVLTreeMap<>());
		});

		final Client[] clientsSnapshot = clients.isEmpty() ? EMPTY_CLIENTS : clients.toArray(new Client[clients.size()]);
		rails.forEach(rail -> rail.tick1(clientsSnapshot));
		rails.forEach(rail -> rail.tick2(millisElapsed));
		depots.forEach(Depot::tick);

		// Try setting a siding's default path data
		// If a siding doesn't have a rail associated with it, it should be removed from the data set
		if (sidings.removeIf(Siding::tick)) {
			sync();
		}

		// Preserve the previous tick's result while sidings are simulated. Without this one-tick
		// hand-off, a depot that happens to be iterated before the stalled train cannot observe the
		// congestion and may dispatch another vehicle into the same route.
		previouslyJammedRouteIds.clear();
		previouslyJammedRouteIds.addAll(jammedRouteIds);
		jammedRouteIds.clear();
		trainSignaling.forEachSidingInSimulationOrder(siding -> siding.simulateVehicles(millisElapsed, vehiclePositions.get(siding.getTransportModeOrdinal())));
		clients.forEach(client -> client.sendUpdates(this));

		if (autoSave) {
			save(true);
			autoSave = false;
		}

		lifts.forEach(lift -> lift.tick(millisElapsed));
		landmarks.forEach(Landmark::tick);
		homes.forEach(Home::tick);

		// Process queued runs
		queuedRuns.process(Runnable::run);

		// Directions
		directionsFinder.tick();

		// Process messages
		messageQueueC2S.process(queueObject -> queueObject.runCallback(OperationProcessor.process(queueObject.key, queueObject.data, this)));
	}

	private void save(boolean autoSave) {
		// Save all data
		final ObjectLongImmutablePair<Boolean> changedAndDuration = Utilities.measureDuration(() -> {
			final boolean changed1 = save(fileLoaderStations, autoSave);
			final boolean changed2 = save(fileLoaderPlatforms, autoSave);
			final boolean changed3 = save(fileLoaderSidings, autoSave);
			final boolean changed4 = save(fileLoaderRoutes, autoSave);
			final boolean changed5 = save(fileLoaderDepots, autoSave);
			final boolean changed6 = save(fileLoaderLifts, autoSave);
			final boolean changed7 = save(fileLoaderRails, autoSave);
			final boolean changed8 = save(fileLoaderHomes, autoSave);
			final boolean changed9 = save(fileLoaderLandmarks, autoSave);
			return changed1 || changed2 || changed3 || changed4 || changed5 || changed6 || changed7 || changed8 || changed9;
		});
		if (changedAndDuration.left() || !autoSave) {
			log.info("Save complete for {} in {} second(s)", dimension, (float) changedAndDuration.rightLong() / MILLIS_PER_SECOND);
		}

		// Save settings
		writeSettings.accept(new Settings(getCurrentMillis()));
		if (autoSave) {
			fileLoaderSettings.save(false);
		} else {
			save(fileLoaderSettings, false);
		}

		try {
			pathSignalStorage.save(pathSignals);
		} catch (IOException e) {
			// Keep the last successful baseline so a later save can retry.
			if (!autoSave) throw new UncheckedIOException("Cannot save path signals for " + dimension, e);
			log.error("Cannot save path signals for {}", dimension, e);
		}
	}

	private <T extends SerializedDataBaseWithId> boolean save(FileLoader<T> fileLoader, boolean autoSave) {
		final IntIntImmutablePair saveCounts = fileLoader.save(autoSave);
		final int changedCount = saveCounts.leftInt();
		if (changedCount > 0) {
			log.info("- Changed {}: {}", fileLoader.key, changedCount);
		}
		final int deletedCount = saveCounts.rightInt();
		if (deletedCount > 0) {
			log.info("- Deleted {}: {}", fileLoader.key, deletedCount);
		}
		return changedCount > 0 || deletedCount > 0;
	}

	private record FileLoaderHolder(
		FileLoader<Station> fileLoaderStations,
		FileLoader<Platform> fileLoaderPlatforms,
		FileLoader<Siding> fileLoaderSidings,
		FileLoader<Route> fileLoaderRoutes,
		FileLoader<Depot> fileLoaderDepots,
		FileLoader<Lift> fileLoaderLifts,
		FileLoader<Rail> fileLoaderRails,
		FileLoader<Home> fileLoaderHomes,
		FileLoader<Landmark> fileLoaderLandmarks
	) {
	}
}
