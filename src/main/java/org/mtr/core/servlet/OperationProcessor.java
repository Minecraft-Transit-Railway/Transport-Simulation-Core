package org.mtr.core.servlet;

import org.jspecify.annotations.Nullable;
import org.mtr.core.operation.*;
import org.mtr.core.simulation.Simulator;

/**
 * Dispatch table for the simulator's operation wire protocol.
 *
 * <p>Every {@code public static final String} on this class names a {@code lower_snake_case}
 * operation key (per CODE_STYLES §1.3). {@link #process(String, Object, Simulator)}
 * routes an incoming {@code (key, payload)} pair to the matching request DTO and returns the
 * response payload (or {@code null} for fire-and-forget operations).</p>
 */
public final class OperationProcessor {

	// Client to server
	/**
	 * Bulk-read entities by id.
	 */
	public static final String GET_DATA = "get_data";
	/**
	 * Create or update entities.
	 */
	public static final String UPDATE_DATA = "update_data";
	/**
	 * Delete entities by id.
	 */
	public static final String DELETE_DATA = "delete_data";
	/**
	 * List all entities for the dashboard.
	 */
	public static final String LIST_DATA = "list_data";
	/**
	 * Query upcoming arrivals at one or more platforms.
	 */
	public static final String ARRIVALS = "arrivals";
	/**
	 * Push the in-game time and day length into the simulator.
	 */
	public static final String SET_TIME = "set_time";
	/**
	 * Update which entities are riding which vehicles.
	 */
	public static final String UPDATE_RIDING_ENTITIES = "update_riding_entities";
	/**
	 * Mark a stretch of rail as blocked / unblocked.
	 */
	public static final String BLOCK_RAILS = "block_rails";
	/**
	 * Press a hall-call button on a lift.
	 */
	public static final String PRESS_LIFT = "press_lift";
	/**
	 * Find stations near a position.
	 */
	public static final String NEARBY_STATIONS = "nearby_stations";
	/**
	 * Find depots near a position.
	 */
	public static final String NEARBY_DEPOTS = "nearby_depots";
	/**
	 * Query rails near a position.
	 */
	public static final String RAILS = "rails";
	/**
	 * Trigger depot path generation by id list.
	 */
	public static final String GENERATE_BY_DEPOT_IDS = "generate_by_depot_ids";
	/**
	 * Trigger depot path generation by name filter.
	 */
	public static final String GENERATE_BY_DEPOT_NAME = "generate_by_depot_name";
	/**
	 * Trigger lift path generation.
	 */
	public static final String GENERATE_BY_LIFT = "generate_by_lift";
	/**
	 * Clear depot generation results by id list.
	 */
	public static final String CLEAR_BY_DEPOT_IDS = "clear_by_depot_ids";
	/**
	 * Clear depot generation results by name filter.
	 */
	public static final String CLEAR_BY_DEPOT_NAME = "clear_by_depot_name";
	/**
	 * Instantly fast-forward depots through one in-game day, by id list.
	 */
	public static final String INSTANT_DEPLOY_BY_DEPOT_IDS = "instant_deploy_by_depot_ids";
	/**
	 * Instantly fast-forward depots through one in-game day, by name filter.
	 */
	public static final String INSTANT_DEPLOY_BY_DEPOT_NAME = "instant_deploy_by_depot_name";

	// Server to client
	/**
	 * Server-pushed bulk update of vehicle and lift states.
	 */
	public static final String VEHICLES_LIFTS = "vehicles_lifts";
	/**
	 * Server-pushed depot path-generation status update.
	 */
	public static final String GENERATION_STATUS_UPDATE = "generation_status_update";

	/**
	 * Dispatches the payload for its operation key on the simulator thread, without copying it.
	 * Enqueuing a mutable request transfers exclusive ownership of its entire mutable object graph
	 * to one simulator. Handlers may retain request elements in live entities. A broadcast shares
	 * one payload across simulators, so every handler must treat it and its contents as read-only.
	 * Use separate requests for edits in multiple dimensions.
	 *
	 * <p>Responses may refer to live simulator entities. A caller needing a point-in-time snapshot
	 * must encode or copy it on the simulator thread before handing it off.
	 */
	@Nullable
	public static Object process(String key, Object data, Simulator simulator) {
		switch (key) {
			case GET_DATA -> { return ((DataRequest) data).getData(simulator); }
			case UPDATE_DATA -> { return ((UpdateDataRequest) data).update(simulator); }
			case DELETE_DATA -> { return ((DeleteDataRequest) data).delete(simulator); }
			case LIST_DATA -> { return ((ListDataRequest) data).list(simulator); }
			case ARRIVALS -> { return ((ArrivalsRequest) data).getArrivals(simulator); }
			case SET_TIME -> ((SetTime) data).setGameTime(simulator);
			case UPDATE_RIDING_ENTITIES -> ((UpdateVehicleRidingEntities.PlayerUpdate) data).update(simulator);
			case BLOCK_RAILS -> ((BlockRails) data).blockRails(simulator);
			case PRESS_LIFT -> ((PressLift) data).pressLift(simulator);
			case NEARBY_STATIONS -> { return ((NearbyAreasRequest) data).query(simulator.stations); }
			case NEARBY_DEPOTS -> { return ((NearbyAreasRequest) data).query(simulator.depots); }
			case RAILS -> { return ((RailsRequest) data).query(simulator); }
			case GENERATE_BY_DEPOT_IDS -> ((DepotOperationByIds) data).generate(simulator);
			case GENERATE_BY_DEPOT_NAME -> ((DepotOperationByName) data).generate(simulator);
			case GENERATE_BY_LIFT -> ((GenerateByLiftRequest) data).generate(simulator);
			case CLEAR_BY_DEPOT_IDS -> ((DepotOperationByIds) data).clear(simulator);
			case CLEAR_BY_DEPOT_NAME -> ((DepotOperationByName) data).clear(simulator);
			case INSTANT_DEPLOY_BY_DEPOT_IDS -> ((DepotOperationByIds) data).instantDeploy(simulator);
			case INSTANT_DEPLOY_BY_DEPOT_NAME -> ((DepotOperationByName) data).instantDeploy(simulator);
		}
		return null;
	}
}
