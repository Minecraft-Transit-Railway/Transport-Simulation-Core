package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageBufferPacker;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessageUnpacker;
import org.msgpack.value.Value;
import org.msgpack.value.ValueFactory;
import org.msgpack.value.ValueType;
import org.mtr.core.data.*;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.EnumHelper;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.msgpack.value.ValueFactory.*;

public final class DataFixer {

	private static final int PACKED_X_LENGTH = 26;
	private static final int PACKED_Z_LENGTH = PACKED_X_LENGTH;
	private static final int PACKED_Y_LENGTH = 64 - PACKED_X_LENGTH - PACKED_Z_LENGTH;
	private static final int Z_OFFSET = PACKED_Y_LENGTH;
	private static final int X_OFFSET = PACKED_Y_LENGTH + PACKED_Z_LENGTH;

	/**
	 * Old worlds mix snake_case maps, packed positions and two generations of rail files.
	 * Only legacy inputs need a value tree. The generated reader owns all current defaults.
	 */
	public static @Nullable MessageUnpacker open(String type, byte[] bytes) throws IOException {
		boolean convert = false;
		boolean node = false;
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(bytes)) {
			for (int remaining = MessagePackReadChecks.readMapSize(in); remaining > 0; remaining--) {
				final String key = in.unpackString();
				node |= key.equals("node_pos") || key.equals("rail_connections");
				convert |= key.contains("_") || key.equals("zone") || key.equals("departures") || key.equals("facing")
						|| key.equals("exits") && in.getNextFormat().getValueType() == ValueType.MAP;
				in.skipValue();
			}
		}
		if (type.equals("rail-nodes") != node) {
			return null;
		}
		if (!convert) {
			return MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(bytes);
		}

		final Object2ObjectArrayMap<String, Value> map = new Object2ObjectArrayMap<>();
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(bytes)) {
			for (int remaining = MessagePackReadChecks.readMapSize(in); remaining > 0; remaining--) {
				final String key = in.unpackString();
				final Value value = in.unpackValue();
				// In a legacy station the map keys are literal exit names, not field names.
				readerBaseConvertKey(key, key.equals("exits") && value.isMapValue() ? value : withAliases(value), map);
			}
		}
		if (type.equals("stations") || type.equals("depots")) {
			if (map.containsKey("x_min") && map.containsKey("z_min") && map.containsKey("x_max") && map.containsKey("z_max")) {
				map.put("position1", position(new Position(number(map, "x_min"), Long.MIN_VALUE, number(map, "z_min"))));
				map.put("position2", position(new Position(number(map, "x_max"), Long.MAX_VALUE, number(map, "z_max"))));
			}
		}
		if (type.equals("platforms") || type.equals("sidings")) {
			if (map.containsKey("pos_1")) {
				map.put("position1", position(convertPosition(number(map, "pos_1"))));
			}
			if (map.containsKey("pos_2")) {
				map.put("position2", position(convertPosition(number(map, "pos_2"))));
			}
			if (map.containsKey("dwell_time")) {
				map.put(type.equals("platforms") ? "dwellTime" : "manualToAutomaticTime", newInteger(number(map, "dwell_time") * 500));
			}
		}
		switch (type) {
			case "stations" -> {
				if (map.containsKey("zone")) {
					map.put("zone1", map.get("zone"));
				}
				if (map.containsKey("exits") && map.get("exits").isMapValue()) {
					final List<Value> exits = new ArrayList<>();
					map.get("exits").asMapValue().map().forEach((name, destinations) ->
							exits.add(newMap(newString("name"), name, newString("destinations"), destinations)));
					map.put("exits", newArray(exits));
				}
			}
			case "depots" -> {
				if (map.containsKey("departures")) {
					map.put("realTimeDepartures", map.get("departures"));
				}
			}
			case "sidings" -> convertSiding(map);
			case "routes" -> convertRoute(map);
			case "lifts" -> convertLift(map);
		}

		try (final MessageBufferPacker out = MessagePack.newDefaultBufferPacker()) {
			out.packMapHeader(map.size());
			for (final var entry : map.entrySet()) {
				out.packString(entry.getKey());
				out.packValue(entry.getValue());
			}
			return MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(out.toByteArray());
		}
	}

	private static Value withAliases(Value value) {
		if (value.isArrayValue()) {
			return newArray(value.asArrayValue().list().stream().map(DataFixer::withAliases).toList());
		}
		if (value.isMapValue()) {
			final Object2ObjectArrayMap<String, Value> fields = new Object2ObjectArrayMap<>();
			value.asMapValue().map().forEach((key, child) -> readerBaseConvertKey(key.asStringValue().asString(), withAliases(child), fields));
			final var builder = ValueFactory.newMapBuilder();
			fields.forEach((key, child) -> builder.put(newString(key), child));
			return builder.build();
		}
		return value;
	}

	private static long number(Map<String, Value> map, String key) {
		return map.get(key).asIntegerValue().toLong();
	}

	private static Value position(Position position) {
		return newMap(newString("x"), newInteger(position.getX()), newString("y"), newInteger(position.getY()), newString("z"), newInteger(position.getZ()));
	}

	private static void convertRoute(Map<String, Value> map) {
		if (map.containsKey("platform_ids")) {
			final var ids = map.get("platform_ids").asArrayValue();
			final var destinations = map.getOrDefault("custom_destinations", newArray()).asArrayValue();
			final List<Value> platforms = new ArrayList<>();
			for (int i = 0; i < ids.size(); i++) {
				platforms.add(newMap(newString("platformId"), ids.get(i), newString("customDestination"), i < destinations.size() ? destinations.get(i) : newString("")));
			}
			if (!platforms.isEmpty()) {
				map.put("routePlatformData", newArray(platforms));
			}
		}
		if (map.containsKey("light_rail_route_number")) {
			map.put("routeNumber", map.getOrDefault("is_light_rail_route", newBoolean(false)).asBooleanValue().getBoolean() ? map.get("light_rail_route_number") : newString(""));
		}
		if (map.containsKey("is_route_hidden")) {
			map.put("hidden", map.get("is_route_hidden"));
		}
	}

	private static void convertLift(Map<String, Value> map) {
		for (final String key : List.of("height", "width", "depth", "offsetX", "offsetY", "offsetZ", "style")) {
			final Value value = map.get("lift" + Character.toUpperCase(key.charAt(0)) + key.substring(1));
			if (value != null) {
				map.put(key, switch (key) {
					case "height", "offsetX", "offsetZ" -> newFloat(value.asNumberValue().toDouble() / 2);
					case "style" -> value;
					default -> newFloat(value.asNumberValue().toDouble());
				});
			}
		}
		if (map.containsKey("facing")) {
			map.put("angle", newString(Angle.fromAngle(number(map, "facing") - 90).toString()));
			final List<Value> floors = new ArrayList<>();
			for (final Value floor : map.getOrDefault("floors", newArray()).asArrayValue()) {
				floors.add(newMap(newString("position"), position(convertPosition(floor.asIntegerValue().toLong()))));
			}
			map.put("floors", newArray(floors));
		}
	}

	private static void convertSiding(Map<String, Value> map) throws IOException {
		if (map.containsKey("acceleration_constant")) {
			final Value acceleration = newFloat(map.get("acceleration_constant").asNumberValue().toDouble() / 2500);
			map.put("acceleration", acceleration);
			map.put("deceleration", acceleration);
		}
		if (map.containsKey("max_manual_speed")) {
			final int speed = (int) number(map, "max_manual_speed");
			if (speed >= 0 && speed <= RailType.DIAMOND.ordinal()) {
				map.put("maxManualSpeed", newFloat(RailType.values()[speed].speedLimitMetersPerMillisecond));
			}
		}
		if (map.containsKey("is_manual")) {
			if (map.get("is_manual").asBooleanValue().getBoolean()) {
				map.put("maxVehicles", newInteger(-1));
			} else if (map.containsKey("unlimited_trains")) {
				if (map.get("unlimited_trains").asBooleanValue().getBoolean()) {
					map.put("maxVehicles", newInteger(0));
				} else if (map.containsKey("max_trains")) {
					map.put("maxVehicles", newInteger(number(map, "max_trains") + 1));
				}
			}
		}
		if (map.containsKey("train_type") && map.containsKey("train_custom_id")) {
			final TransportMode mode = EnumHelper.valueOf(TransportMode.TRAIN, map.getOrDefault("transportMode", newString("TRAIN")).asStringValue().asString());
			final double length = map.getOrDefault("railLength", newInteger(0)).asNumberValue().toDouble();
			final ObjectArrayList<VehicleCar> cars = new ObjectArrayList<>();
			unpackSidingVehicleCars(map.get("train_type").asStringValue().asString(), map.get("train_custom_id").asStringValue().asString(), mode, length, cars);
			try (final MessageBufferPacker out = MessagePack.newDefaultBufferPacker()) {
				out.packArrayHeader(cars.size());
				for (final VehicleCar car : cars) {
					car.encodeAllSaved(out);
				}
				try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(out.toByteArray())) {
					map.put("vehicleCars", in.unpackValue());
				}
			}
		}
	}

	private static void unpackSidingVehicleCars(String baseTrainType, String trainId, TransportMode transportMode, double railLength, ObjectArrayList<VehicleCar> vehicleCars) {
		try {
			String newBaseTrainType = baseTrainType;
			try {
				newBaseTrainType = Enum.valueOf(TrainType.class, baseTrainType.toUpperCase(Locale.ENGLISH)).baseTrainType;
			} catch (Exception ignored) {
			}
			final String[] trainTypeSplit = newBaseTrainType.split("_");
			final int trainLength = Integer.parseInt(trainTypeSplit[trainTypeSplit.length - 2]) + 1;
			final int trainWidth = Integer.parseInt(trainTypeSplit[trainTypeSplit.length - 1]);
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
		} catch (Exception ignored) {
		}
	}

	public static void readerBaseConvertKey(String key, Value value, Object2ObjectArrayMap<String, Value> map) {
		map.put(key, value);
		final String[] keySplit = key.split("_");

		if (keySplit.length == 0) {
			return;
		}

		final StringBuilder stringBuilder = new StringBuilder(keySplit[0]);
		for (int i = 1; i < keySplit.length; i++) {
			final String keyPart = keySplit[i];
			if (!keyPart.isEmpty()) {
				stringBuilder.append(keyPart.substring(0, 1).toUpperCase(Locale.ENGLISH));
				stringBuilder.append(keyPart.substring(1));
			}
		}

		map.put(stringBuilder.toString(), value);
	}

	private static Position convertPosition(long packedPosition) {
		return new Position(
			(int) (packedPosition << 64 - X_OFFSET - PACKED_X_LENGTH >> 64 - PACKED_X_LENGTH),
			(int) (packedPosition << 64 - PACKED_Y_LENGTH >> 64 - PACKED_Y_LENGTH),
			(int) (packedPosition << 64 - Z_OFFSET - PACKED_Z_LENGTH >> 64 - PACKED_Z_LENGTH)
		);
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

	// The following is copied from Minecraft's BlockPos and MathHelper
	private static final int SIZE_BITS_X = 1 + floorLog2(smallestEncompassingPowerOfTwo(30000000));
	private static final int SIZE_BITS_Z = SIZE_BITS_X;
	private static final int SIZE_BITS_Y = 64 - SIZE_BITS_X - SIZE_BITS_Z;
	private static final int BIT_SHIFT_Z = SIZE_BITS_Y;
	private static final int BIT_SHIFT_X = SIZE_BITS_Y + SIZE_BITS_Z;
	private static final long BITS_X = (1L << SIZE_BITS_X) - 1L;
	private static final long BITS_Y = (1L << SIZE_BITS_Y) - 1L;
	private static final long BITS_Z = (1L << SIZE_BITS_Z) - 1L;

	private static boolean isPowerOfTwo(int value) {
		return value != 0 && (value & value - 1) == 0;
	}

	private static int smallestEncompassingPowerOfTwo(int value) {
		int i = value - 1;
		i |= i >> 1;
		i |= i >> 2;
		i |= i >> 4;
		i |= i >> 8;
		i |= i >> 16;
		return i + 1;
	}

	private static int ceilLog2(int value) {
		value = isPowerOfTwo(value) ? value : smallestEncompassingPowerOfTwo(value);
		final int[] MULTIPLY_DE_BRUIJN_BIT_POSITION = {0, 1, 28, 2, 29, 14, 24, 3, 30, 22, 20, 15, 25, 17, 4, 8, 31, 27, 13, 23, 21, 19, 16, 7, 26, 12, 18, 6, 11, 5, 10, 9};
		return MULTIPLY_DE_BRUIJN_BIT_POSITION[(int) ((long) value * 125613361L >> 27) & 31];
	}

	private static int floorLog2(int value) {
		return ceilLog2(value) - (isPowerOfTwo(value) ? 0 : 1);
	}

	private static int unpackLongX(long packedPos) {
		return (int) (packedPos << 64 - BIT_SHIFT_X - SIZE_BITS_X >> 64 - SIZE_BITS_X);
	}

	private static int unpackLongY(long packedPos) {
		return (int) (packedPos << 64 - SIZE_BITS_Y >> 64 - SIZE_BITS_Y);
	}

	private static int unpackLongZ(long packedPos) {
		return (int) (packedPos << 64 - BIT_SHIFT_Z - SIZE_BITS_Z >> 64 - SIZE_BITS_Z);
	}

	public static Position fromLong(long packedPos) {
		return new Position(unpackLongX(packedPos), unpackLongY(packedPos), unpackLongZ(packedPos));
	}

	public static long asLong(Position position) {
		return asLong((int) position.getX(), (int) position.getY(), (int) position.getZ());
	}

	private static long asLong(int x, int y, int z) {
		long l = 0L;
		l |= ((long) x & BITS_X) << BIT_SHIFT_X;
		l |= ((long) y & BITS_Y);
		l |= ((long) z & BITS_Z) << BIT_SHIFT_Z;
		return l;
	}
}
