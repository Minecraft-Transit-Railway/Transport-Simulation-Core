package org.mtr.core.simulation;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.*;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.mtr.core.data.*;
import org.mtr.core.directions.DirectionsFinder;
import org.mtr.core.servlet.MessageQueue;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.servlet.QueueObject;
import org.mtr.core.tool.Utilities;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * <p>Automatic saves inspect only configuration. Shutdown also saves plans and runtime data.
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
		final Depot[] previousDepots = depotIdMap.values().toArray(Depot[]::new);
		mapIds(depotIdMap, depots);
		for (final Depot depot : previousDepots) {
			if (depotIdMap.get(depot.getId()) != depot) depot.cancelGeneration();
		}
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

		for (final Siding siding : previousSidings) {
			if (sidingIdMap.get(siding.getId()) != siding) siding.clearVehicles();
		}
		depots.forEach(Depot::onSidingsRebound);
	}

	private long lastMillis;
	private final AtomicBoolean saveRequested = new AtomicBoolean();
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

	private final DimensionStorage storage;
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
		this(dimension, dimensions, rootPath, threadedFileLoading, new StorageRegistry());
	}

	public Simulator(String dimension, String[] dimensions, Path rootPath, boolean threadedFileLoading, StorageRegistry registry) {
		this(SaveDataMigration.prepareDimension(registry, rootPath, dimension), dimension, dimensions, threadedFileLoading, registry);
	}

	/** Complete preflight and migration for the whole world before creating the first simulator. */
	public static ObjectImmutableList<Simulator> loadAll(Path rootPath, String[] dimensions, boolean threadedFileLoading) {
		return loadAll(rootPath, dimensions, threadedFileLoading, new StorageRegistry());
	}

	public static ObjectImmutableList<Simulator> loadAll(Path rootPath, String[] dimensions, boolean threadedFileLoading, StorageRegistry registry) {
		SaveDataMigration.prepare(registry, rootPath, dimensions);
		final ObjectArrayList<Simulator> simulators = new ObjectArrayList<>();
		for (final String dimension : dimensions) {
			simulators.add(new Simulator(rootPath.resolve(dimension), dimension, dimensions, threadedFileLoading, registry));
		}
		return new ObjectImmutableList<>(simulators);
	}

	private Simulator(Path savePath, String dimension, String[] dimensions, boolean threadedFileLoading, StorageRegistry registry) {
		this.dimension = dimension;
		this.dimensions = dimensions;
		setCurrentMillis(System.currentTimeMillis());
		storage = new DimensionStorage(savePath, this, registry, threadedFileLoading);

		// Initialize cache
		sync();
		storage.discardInvalidFleets(this);
		depots.forEach(Depot::init);
		TrainSimulationState.restore(this);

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
	}

	Settings captureClock() {
		return new Settings(getCurrentMillis(), gameMillis, gameMillisPerDay, isTimeMoving, lastSetGameMillisMidnight);
	}

	void restoreClock(Settings clock) {
		setCurrentMillis(clock.getLastSimulationMillis());
		gameMillis = clock.getGameMillis();
		gameMillisPerDay = clock.getGameMillisPerDay();
		isTimeMoving = clock.isTimeMoving();
		lastSetGameMillisMidnight = clock.getLastSetGameMillisMidnight(getCurrentMillis());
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
	 * Schedule an automatic configuration save on the next tick. Returns immediately.
	 */
	public void save() {
		saveRequested.set(true);
	}

	/**
	 * Include deferred changes in the final save.
	 */
	public void stop() {
		storage.save(false);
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

	/** Retained for existing callers. Instant Deploy is disabled for all depots. */
	public void instantDeployDepots(ObjectArrayList<Depot> depotsToInstantDeploy) {
		// The former replay bypassed occupancy and interlocking, even on simple signals.
	}

	/** Name-based counterpart of {@link #instantDeployDepots(ObjectArrayList)}. */
	public void instantDeployDepotsByName(Simulator simulator, String filter) {
		// Ignore the command without scanning the network.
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

	void advanceClock(long millisElapsed) {
		lastMillis = getCurrentMillis();
		setCurrentMillis(lastMillis + millisElapsed);
	}

	static void rotateVehiclePositions(ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> frames) {
		if (!frames.isEmpty()) frames.removeFirst();
		frames.add(new Object2ObjectAVLTreeMap<>());
	}

	// Finish rotating every rail before any manual block propagates to its neighbours.
	static void tickRailSignals(Iterable<Rail> rails, Client[] clients, long millisElapsed) {
		rails.forEach(rail -> rail.tick1(clients));
		rails.forEach(rail -> rail.tick2(millisElapsed));
	}

	void rotateRouteCongestion() {
		// Preserve the previous tick's result while sidings are simulated. Without this one-tick
		// hand-off, a depot that happens to be iterated before the stalled train cannot observe the
		// congestion and may dispatch another vehicle into the same route.
		previouslyJammedRouteIds.clear();
		previouslyJammedRouteIds.addAll(jammedRouteIds);
		jammedRouteIds.clear();
	}

	void simulateSidingVehicles(long millisElapsed, Iterable<Siding> sidings) {
		rotateRouteCongestion();
		trainSignaling.forEachSidingInSimulationOrder(sidings, siding -> siding.simulateVehicles(millisElapsed, vehiclePositions.get(siding.getTransportModeOrdinal())));
	}

	// Advance exactly once. The caller decides how a failed step should be reported.
	void step(long millisElapsed) {
		advanceClock(millisElapsed);
		currentPassengerDirectionsRequests = 0;
		vehiclePositions.forEach(Simulator::rotateVehiclePositions);
		tickRailSignals(rails, clients.isEmpty() ? EMPTY_CLIENTS : clients.toArray(new Client[clients.size()]), millisElapsed);
		depots.forEach(Depot::tick);

		// Try setting a siding's default path data
		// If a siding doesn't have a rail associated with it, it should be removed from the data set
		if (sidings.removeIf(Siding::tick)) {
			sync();
		}

		simulateSidingVehicles(millisElapsed, sidings);
		clients.forEach(client -> client.sendUpdates(this));

		if (saveRequested.getAndSet(false)) {
			storage.save(true);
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
}
