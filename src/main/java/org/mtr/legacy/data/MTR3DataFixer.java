package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.value.Value;
import org.mtr.core.data.*;
import org.mtr.core.generated.data.AreaBaseSchema;
import org.mtr.core.generated.data.SavedRailBaseSchema;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import static org.msgpack.value.ValueFactory.newString;

/** Field conversions for unversioned MTR3 save files. */
public final class MTR3DataFixer {

	private MTR3DataFixer() {
	}

	static Station.Fields station(LegacyRow row) throws IOException {
		final Value exits = row.get("exits");
		if (exits.isMapValue()) {
			row.remove("exits");
		}
		final Station.Fields fields = row.decode(Station.Fields::decodeAllSaved);
		area(row, fields);
		row.integer("zone").ifPresent(zone -> fields.zone1 = zone);
		if (exits.isMapValue()) {
			exits.asMapValue().map().forEach((name, destinations) -> {
				if (name.isStringValue()) {
					// Exit names are user text, never snake_case field names.
					final StationExit exit = new StationExit();
					exit.setName(name.asStringValue().asString());
					fields.exits.add(exit);
					if (destinations.isArrayValue()) {
						for (final Value destination : destinations.asArrayValue()) {
							if (!destination.isStringValue()) {
								break;
							}
							exit.getDestinations().add(destination.asStringValue().asString());
						}
					}
				}
			});
		}
		return fields;
	}

	static Depot.Fields depot(LegacyRow row) throws IOException {
		row.filterArray("routeIds", LegacyRow::isLong);
		row.filterArray("frequencies", LegacyRow::isLong);
		final Depot.Fields fields = row.decode(Depot.Fields::decodeAllSaved);
		area(row, fields);
		if (row.has("departures")) {
			fields.realTimeDepartures.clear();
			for (final Value value : row.array("departures")) {
				if (value.isIntegerValue() && value.asIntegerValue().isInIntRange()) {
					fields.realTimeDepartures.add(value.asIntegerValue().asInt());
				}
			}
		}
		return fields;
	}

	private static void area(LegacyRow row, AreaBaseSchema.Fields fields) {
		final var xMin = row.integer("x_min");
		final var zMin = row.integer("z_min");
		final var xMax = row.integer("x_max");
		final var zMax = row.integer("z_max");
		if (xMin.isPresent() && zMin.isPresent() && xMax.isPresent() && zMax.isPresent()) {
			if (!row.has("position1")) {
				fields.position1 = new Position(xMin.getAsInt(), Long.MIN_VALUE, zMin.getAsInt());
			}
			if (!row.has("position2")) {
				fields.position2 = new Position(xMax.getAsInt(), Long.MAX_VALUE, zMax.getAsInt());
			}
		}
	}

	private static void savedRail(LegacyRow row, SavedRailBaseSchema.Fields fields) {
		row.number("pos_1").ifPresent(p -> fields.position1 = fromLong(p));
		row.number("pos_2").ifPresent(p -> fields.position2 = fromLong(p));
	}

	static Platform.Fields platform(LegacyRow row) throws IOException {
		final Platform.Fields fields = row.decode(Platform.Fields::decodeAllSaved);
		savedRail(row, fields);
		row.integer("dwell_time").ifPresent(value -> fields.dwellTime = value * 500);
		return fields;
	}

	static Siding.Fields siding(LegacyRow row) throws IOException {
		// The alias of the old speed ordinal is a number, but the current speed is a double.
		if (!row.get("maxManualSpeed").isFloatValue()) {
			row.remove("maxManualSpeed");
		}
		if (!row.get("railLength").isFloatValue()) {
			row.remove("railLength");
		}
		final Siding.Fields fields = row.decode(Siding.Fields::decodeAllSaved);
		savedRail(row, fields);
		row.integer("dwell_time").ifPresent(value -> fields.manualToAutomaticTime = value * 500L);
		if (row.get("acceleration_constant").isFloatValue()) {
			fields.acceleration = fields.deceleration = row.get("acceleration_constant").asFloatValue().toDouble() / 50D / 50D;
		}
		row.integer("max_manual_speed").ifPresent(speed -> {
			if (speed >= 0 && speed <= RailType.DIAMOND.ordinal()) {
				fields.maxManualSpeed = RailType.values()[speed].speedLimitMetersPerMillisecond;
			}
		});
		if (row.get("is_manual").isBooleanValue()) {
			if (row.get("is_manual").asBooleanValue().getBoolean()) {
				fields.maxVehicles = -1;
			} else if (row.get("unlimited_trains").isBooleanValue()) {
				if (row.get("unlimited_trains").asBooleanValue().getBoolean()) {
					fields.maxVehicles = 0;
				} else {
					row.integer("max_trains").ifPresent(count -> fields.maxVehicles = count + 1);
				}
			}
		}
		if (row.get("train_type").isStringValue() && row.get("train_custom_id").isStringValue()) {
			unpackSidingVehicleCars(row.get("train_type").asStringValue().asString(), row.get("train_custom_id").asStringValue().asString(), fields.transportMode, fields.railLength, fields.vehicleCars);
		}
		return fields;
	}

	static Route.Fields route(LegacyRow row) throws IOException {
		final Route.Fields fields = row.decode(Route.Fields::decodeAllSaved);
		final var ids = row.array("platform_ids").stream().filter(LegacyRow::isLong).toList();
		final var destinations = row.array("custom_destinations").stream().filter(Value::isStringValue).toList();
		if (!ids.isEmpty()) {
			fields.routePlatformData.clear();
			for (int i = 0; i < ids.size(); i++) {
				final RoutePlatformData.Fields stop = new RoutePlatformData.Fields();
				stop.platformId = ids.get(i).asIntegerValue().asLong();
				if (i < destinations.size()) {
					stop.customDestination = destinations.get(i).asStringValue().asString();
				}
				fields.routePlatformData.add(new RoutePlatformData(stop));
			}
		}
		if (row.get("light_rail_route_number").isStringValue()) {
			final Value light = row.get("is_light_rail_route");
			fields.routeNumber = light.isBooleanValue() && light.asBooleanValue().getBoolean() ? row.get("light_rail_route_number").asStringValue().asString() : "";
		}
		if (row.get("is_route_hidden").isBooleanValue()) {
			fields.hidden = row.get("is_route_hidden").asBooleanValue().getBoolean();
		}
		return fields;
	}

	static Lift.Fields lift(LegacyRow row) throws IOException {
		final var facing = row.integer("facing");
		final var floors = row.array("floors");
		if (facing.isPresent()) {
			row.remove("floors");
		} else {
			row.filterArray("floors", Value::isMapValue);
		}
		// MTR3 stored UUID strings, which cannot populate VehicleRidingEntity.
		row.filterArray("ridingEntities", MTR3DataFixer::hasClientId);
		final Lift.Fields fields = row.decode(Lift.Fields::decodeAllSaved);
		row.integer("lift_height").ifPresent(n -> fields.height = n / 2D);
		row.integer("lift_width").ifPresent(n -> fields.width = n);
		row.integer("lift_depth").ifPresent(n -> fields.depth = n);
		row.integer("lift_offset_x").ifPresent(n -> fields.offsetX = n / 2D);
		row.integer("lift_offset_y").ifPresent(n -> fields.offsetY = n);
		row.integer("lift_offset_z").ifPresent(n -> fields.offsetZ = n / 2D);
		if (row.get("lift_style").isStringValue()) {
			fields.style = row.get("lift_style").asStringValue().asString();
		}
		if (facing.isPresent()) {
			fields.angle = Angle.fromAngle(facing.getAsInt() - 90);
			for (final Value floor : floors) {
				if (LegacyRow.isLong(floor)) {
					fields.floors.add(new LiftFloor(fromLong(floor.asIntegerValue().asLong())));
				}
			}
		}
		return fields;
	}

	private static boolean hasClientId(Value rider) {
		if (rider.isMapValue()) {
			final Value id = rider.asMapValue().map().get(newString("clientId"));
			if (id != null && id.isStringValue()) {
				try {
					UUID.fromString(id.asStringValue().asString());
					return true;
				} catch (IllegalArgumentException ignored) {
				}
			}
		}
		return false;
	}

	private static void unpackSidingVehicleCars(String baseTrainType, String trainId, TransportMode transportMode, double railLength, ObjectArrayList<VehicleCar> vehicleCars) throws IOException {
		try {
			String newBaseTrainType = baseTrainType;
			try {
				newBaseTrainType = Enum.valueOf(TrainType.class, baseTrainType.toUpperCase(Locale.ENGLISH)).baseTrainType;
			} catch (IllegalArgumentException ignored) {
			}
			final String[] trainTypeSplit = newBaseTrainType.split("_");
			if (trainTypeSplit.length < 2) {
				return;
			}
			final int trainLength = Integer.parseInt(trainTypeSplit[trainTypeSplit.length - 2]) + 1;
			final int trainWidth = Integer.parseInt(trainTypeSplit[trainTypeSplit.length - 1]);
			if (trainLength <= 0 || railLength / trainLength > (1 << 20)) {
				throw new IOException("Invalid legacy consist length for " + baseTrainType);
			}
			final int trainCars = Math.min(transportMode.maxLength, (int) Math.floor(railLength / trainLength));
			final double bogiePosition = trainLength < 10 ? 0 : trainLength * 0.34;
			for (int i = 0; i < trainCars; i++) {
				final int type = trainCars == 1 ? 3 : (i == 0 ? 1 : (i == trainCars - 1 ? 2 : 0));
				final String vehicleId;
				if (transportMode == TransportMode.TRAIN) {
					if (trainId.startsWith("light_rail")) {
						vehicleId = trainId + (trainId.endsWith("_rht") ? "" : "_lht");
					} else {
						vehicleId = trainId + (type == 0 ? "_trailer" : "_cab_" + type);
					}
				} else if (transportMode == TransportMode.CABLE_CAR) {
					vehicleId = trainId + (trainId.endsWith("_rht") ? "" : "_lht");
				} else if (transportMode == TransportMode.BOAT) {
					vehicleId = trainId + "_small";
				} else {
					vehicleId = trainId;
				}
				vehicleCars.add(new VehicleCar(
					vehicleId.toLowerCase(Locale.ENGLISH),
					trainLength, trainWidth, 0,
					-bogiePosition, bogiePosition,
					(type & 0b01) == 0 ? 0 : 1, (type & 0b10) == 0 ? 0 : 1
				));
			}
		} catch (IllegalArgumentException ignored) {
		}
	}

	public enum RailType {
		WOODEN(20, false, true, true, Rail.Shape.QUADRATIC),
		STONE(40, false, true, true, Rail.Shape.QUADRATIC),
		EMERALD(60, false, true, true, Rail.Shape.QUADRATIC),
		IRON(80, false, true, true, Rail.Shape.QUADRATIC),
		OBSIDIAN(120, false, true, true, Rail.Shape.QUADRATIC),
		BLAZE(160, false, true, true, Rail.Shape.QUADRATIC),
		QUARTZ(200, false, true, true, Rail.Shape.QUADRATIC),
		DIAMOND(300, false, true, true, Rail.Shape.QUADRATIC),
		PLATFORM(80, true, false, true, Rail.Shape.QUADRATIC),
		SIDING(40, true, false, true, Rail.Shape.QUADRATIC),
		TURN_BACK(80, false, false, true, Rail.Shape.QUADRATIC),
		CABLE_CAR(30, false, true, true, Rail.Shape.CABLE),
		CABLE_CAR_STATION(2, false, true, true, Rail.Shape.QUADRATIC),
		RUNWAY(300, false, true, false, Rail.Shape.QUADRATIC),
		AIRPLANE_DUMMY(SidingPathFinder.AIRPLANE_SPEED, false, true, false, Rail.Shape.QUADRATIC),
		NONE(0, false, false, true, Rail.Shape.QUADRATIC);

		public final int speedLimitKilometersPerHour;
		public final double speedLimitMetersPerMillisecond;
		public final boolean hasSavedRail;
		public final boolean canAccelerate;
		public final boolean canHaveSignal;
		public final Rail.Shape shape;

		RailType(int speedLimitKilometersPerHour, boolean hasSavedRail, boolean canAccelerate, boolean canHaveSignal, Rail.Shape shape) {
			this.speedLimitKilometersPerHour = speedLimitKilometersPerHour;
			speedLimitMetersPerMillisecond = Utilities.kilometersPerHourToMetersPerMillisecond(speedLimitKilometersPerHour);
			this.hasSavedRail = hasSavedRail;
			this.canAccelerate = canAccelerate;
			this.canHaveSignal = canHaveSignal;
			this.shape = shape;
		}
	}

	private enum TrainType {
		SP1900("train_24_2"),
		SP1900_SMALL("train_20_2"),
		SP1900_MINI("train_12_2"),
		C1141A("train_24_2"),
		C1141A_SMALL("train_20_2"),
		C1141A_MINI("train_12_2"),
		M_TRAIN("train_24_2"),
		M_TRAIN_SMALL("train_19_2"),
		M_TRAIN_MINI("train_9_2"),
		CM_STOCK("train_24_2"),
		CM_STOCK_SMALL("train_19_2"),
		CM_STOCK_MINI("train_9_2"),
		MLR("train_24_2"),
		MLR_SMALL("train_20_2"),
		MLR_MINI("train_12_2"),
		MLR_CHRISTMAS("train_24_2"),
		MLR_CHRISTMAS_SMALL("train_20_2"),
		MLR_CHRISTMAS_MINI("train_12_2"),
		E44("train_24_2"),
		E44_MINI("train_12_2"),
		R_TRAIN("train_24_2"),
		R_TRAIN_SMALL("train_19_2"),
		R_TRAIN_MINI("train_9_2"),
		DRL("train_24_2"),
		K_TRAIN("train_24_2"),
		K_TRAIN_SMALL("train_19_2"),
		K_TRAIN_MINI("train_9_2"),
		K_TRAIN_TCL("train_24_2"),
		K_TRAIN_TCL_SMALL("train_19_2"),
		K_TRAIN_TCL_MINI("train_9_2"),
		K_TRAIN_AEL("train_24_2"),
		K_TRAIN_AEL_SMALL("train_19_2"),
		K_TRAIN_AEL_MINI("train_9_2"),
		C_TRAIN("train_24_2"),
		C_TRAIN_SMALL("train_19_2"),
		C_TRAIN_MINI("train_9_2"),
		S_TRAIN("train_24_2"),
		S_TRAIN_SMALL("train_19_2"),
		S_TRAIN_MINI("train_9_2"),
		A_TRAIN_TCL("train_24_2"),
		A_TRAIN_TCL_SMALL("train_19_2"),
		A_TRAIN_TCL_MINI("train_9_2"),
		A_TRAIN_AEL("train_24_2"),
		A_TRAIN_AEL_MINI("train_14_2"),
		LIGHT_RAIL_1("train_22_2"),
		LIGHT_RAIL_1_RHT("train_22_2"),
		LIGHT_RAIL_1R("train_22_2"),
		LIGHT_RAIL_1R_RHT("train_22_2"),
		LIGHT_RAIL_2("train_22_2"),
		LIGHT_RAIL_2R("train_22_2"),
		LIGHT_RAIL_2_RHT("train_22_2"),
		LIGHT_RAIL_2R_RHT("train_22_2"),
		LIGHT_RAIL_3("train_22_2"),
		LIGHT_RAIL_3_RHT("train_22_2"),
		LIGHT_RAIL_3R("train_22_2"),
		LIGHT_RAIL_3R_RHT("train_22_2"),
		LIGHT_RAIL_4("train_22_2"),
		LIGHT_RAIL_4_RHT("train_22_2"),
		LIGHT_RAIL_5("train_22_2"),
		LIGHT_RAIL_5_RHT("train_22_2"),
		LIGHT_RAIL_1R_OLD("train_22_2"),
		LIGHT_RAIL_1R_OLD_RHT("train_22_2"),
		LIGHT_RAIL_4_OLD("train_22_2"),
		LIGHT_RAIL_4_OLD_RHT("train_22_2"),
		LIGHT_RAIL_5_OLD("train_22_2"),
		LIGHT_RAIL_5_OLD_RHT("train_22_2"),
		LIGHT_RAIL_1_ORANGE("train_22_2"),
		LIGHT_RAIL_1_ORANGE_RHT("train_22_2"),
		LIGHT_RAIL_1R_ORANGE("train_22_2"),
		LIGHT_RAIL_1R_ORANGE_RHT("train_22_2"),
		LIGHT_RAIL_2_ORANGE("train_22_2"),
		LIGHT_RAIL_2_ORANGE_RHT("train_22_2"),
		LIGHT_RAIL_3_ORANGE("train_22_2"),
		LIGHT_RAIL_3_ORANGE_RHT("train_22_2"),
		LIGHT_RAIL_4_ORANGE("train_22_2"),
		LIGHT_RAIL_4_ORANGE_RHT("train_22_2"),
		LIGHT_RAIL_5_ORANGE("train_22_2"),
		LIGHT_RAIL_5_ORANGE_RHT("train_22_2"),
		LONDON_UNDERGROUND_D78("train_18_2"),
		LONDON_UNDERGROUND_D78_MINI("train_10_2"),
		LONDON_UNDERGROUND_1995("train_19_2"),
		LONDON_UNDERGROUND_1996("train_19_2"),
		R179("train_19_2"),
		R179_MINI("train_9_2"),
		R211("train_19_2"),
		R211_MINI("train_9_2"),
		R211T("train_19_2"),
		R211T_MINI("train_9_2"),
		CLASS_377_SOUTHERN("train_16_2"),
		CLASS_802_GWR("train_24_2"),
		CLASS_802_GWR_MINI("train_18_2"),
		CLASS_802_TPE("train_24_2"),
		CLASS_802_TPE_MINI("train_18_2"),
		MPL_85("train_21_2"),
		BR_423("train_15_2"),
		MINECART("train_1_1"),
		OAK_BOAT("boat_1_1"),
		SPRUCE_BOAT("boat_1_1"),
		BIRCH_BOAT("boat_1_1"),
		JUNGLE_BOAT("boat_1_1"),
		ACACIA_BOAT("boat_1_1"),
		DARK_OAK_BOAT("boat_1_1"),
		NGONG_PING_360_CRYSTAL("cable_car_1_1"),
		NGONG_PING_360_CRYSTAL_RHT("cable_car_1_1"),
		NGONG_PING_360_CRYSTAL_PLUS("cable_car_1_1"),
		NGONG_PING_360_CRYSTAL_PLUS_RHT("cable_car_1_1"),
		NGONG_PING_360_NORMAL_RED("cable_car_1_1"),
		NGONG_PING_360_NORMAL_RED_RHT("cable_car_1_1"),
		NGONG_PING_360_NORMAL_ORANGE("cable_car_1_1"),
		NGONG_PING_360_NORMAL_ORANGE_RHT("cable_car_1_1"),
		NGONG_PING_360_NORMAL_LIGHT_BLUE("cable_car_1_1"),
		NGONG_PING_360_NORMAL_LIGHT_BLUE_RHT("cable_car_1_1"),
		A320("airplane_30_3"),
		FLYING_MINECART("airplane_1_1");

		private final String baseTrainType;

		TrainType(String baseTrainType) {
			this.baseTrainType = baseTrainType;
		}
	}

	// Minecraft BlockPos uses signed 26/12/26-bit coordinates.
	public static Position fromLong(long packedPos) {
		return new Position(packedPos >> 38, packedPos << 52 >> 52, packedPos << 26 >> 38);
	}

	public static long asLong(Position position) {
		return position.getX() << 38 | (position.getZ() & 0x3FFFFFFL) << 12 | position.getY() & 0xFFFL;
	}
}
