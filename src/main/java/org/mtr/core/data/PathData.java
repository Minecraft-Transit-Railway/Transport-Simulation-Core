package org.mtr.core.data;

import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.PathDataSchema;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.ConditionalList;
import org.mtr.core.tool.Utilities;
import org.mtr.core.tool.Vector;

import java.io.IOException;
import java.util.Random;

public class PathData extends PathDataSchema implements ConditionalList {

	@Nullable
	private Rail rail;
	private long getRailCacheCooldown = 0;
	public final boolean reversePositions;

	private static final Random RANDOM = new Random();

	public PathData(Rail rail, long savedRailBaseId, long dwellTime, int stopIndex, Position startPosition, Position endPosition) {
		this(rail, savedRailBaseId, dwellTime, stopIndex, 0, 0, startPosition, rail.getStartAngle(startPosition), endPosition, rail.getStartAngle(endPosition));
	}

	public PathData(PathData oldPathData, double startDistance, double endDistance) {
		this(oldPathData.rail, oldPathData.savedRailBaseId, oldPathData.dwellTime, oldPathData.stopIndex, startDistance, endDistance, oldPathData.startPosition, oldPathData.startAngle, oldPathData.endPosition, oldPathData.endAngle);
		speedLimit = oldPathData.speedLimit;
	}

	public PathData(@Nullable Rail rail, long savedRailBaseId, long dwellTime, long stopIndex, double startDistance, double endDistance, Position startPosition, Angle startAngle, Position endPosition, Angle endAngle) {
		super(savedRailBaseId, dwellTime, stopIndex, startDistance, endDistance, startPosition, startAngle, endPosition, endAngle);
		this.rail = rail;
		reversePositions = startPosition.compareTo(endPosition) > 0;
	}

	public PathData(Fields fields) {
		super(fields);
		reversePositions = startPosition.compareTo(endPosition) > 0;
	}

	public PathData(MessageUnpacker in) throws IOException {
		super(in);
		reversePositions = startPosition.compareTo(endPosition) > 0;
	}

	@Override
	public boolean matchesCondition(double value) {
		return value >= startDistance;
	}

	public final Rail getRail() {
		return rail == null ? defaultRail() : rail;
	}

	// A synthetic fallback is useful for rendering, but cannot support a restored authority.
	boolean matchesPublishedTrainRail(Simulator simulator) {
		// Rebuilding a stop at the same coordinates can leave the old path pointing at a deleted ID.
		if (savedRailBaseId != 0 && !simulator.platformIdMap.containsKey(savedRailBaseId) && !simulator.sidingIdMap.containsKey(savedRailBaseId)) return false;
		final Rail actual = Data.tryGet(simulator.positionsToRail, startPosition, endPosition);
		return actual != null && actual == rail && actual.getTransportMode() == TransportMode.TRAIN &&
				actual.getStartAngle(startPosition) == startAngle && actual.getStartAngle(endPosition) == endAngle &&
				actual.railMath.isValid() && actual.getSpeedLimitMetersPerMillisecond(startPosition) > 0 &&
				(startDistance == endDistance || Math.abs(endDistance - startDistance - actual.railMath.getLength()) <= 1E-7);
	}

	public final long getSavedRailBaseId() {
		return savedRailBaseId;
	}

	public final double getStartDistance() {
		return startDistance;
	}

	public final double getEndDistance() {
		return endDistance;
	}

	public final long getDwellTime() {
		return dwellTime;
	}

	public final int getStopIndex() {
		return (int) stopIndex;
	}

	public boolean isSameRail(PathData pathData) {
		return startPosition.equals(pathData.startPosition) && endPosition.equals(pathData.endPosition);
	}

	public boolean isOppositeRail(PathData pathData) {
		return startPosition.equals(pathData.endPosition) && endPosition.equals(pathData.startPosition);
	}

	public Position getOrderedPosition1() {
		return reversePositions ? endPosition : startPosition;
	}

	public Position getOrderedPosition2() {
		return reversePositions ? startPosition : endPosition;
	}

	public Angle getFacingStart() {
		return getRail().getStartAngle(reversePositions);
	}

	public double getSpeedLimitMetersPerMillisecond() {
		return Utilities.kilometersPerHourToMetersPerMillisecond(getSpeedLimitKilometersPerHour());
	}

	public long getSpeedLimitKilometersPerHour() {
		return Math.max(1, speedLimit);
	}

	public double getRailLength() {
		return rail == null ? endDistance - startDistance : rail.railMath.getLength();
	}

	public boolean isDescending() {
		return endPosition.getY() < startPosition.getY();
	}

	public VehicleCommon.PositionAndTiltAngle getPositionAndTiltAngle(Data data, double rawValue) {
		writePathCache(data);

		if (rail != null && rail.railMath.isValid()) {
			return new VehicleCommon.PositionAndTiltAngle(rail.railMath.getPosition(rawValue, reversePositions), rail.railMath.getTiltAngle(rawValue, reversePositions));
		} else {
			// TODO better positioning when vehicle is moving too quickly
			final double ratio = Utilities.clampSafe(rawValue / getRailLength(), 0, 1);
			return new VehicleCommon.PositionAndTiltAngle(new Vector(
				startPosition.getX() + ratio * (endPosition.getX() - startPosition.getX()) + 0.5,
				startPosition.getY() + ratio * (endPosition.getY() - startPosition.getY()),
				startPosition.getZ() + ratio * (endPosition.getZ() - startPosition.getZ()) + 0.5
			), 0);
		}
	}

	public String getHexId(boolean reverse) {
		return reverse ? TwoPositionsBase.getHexIdRaw(endPosition, startPosition) : TwoPositionsBase.getHexIdRaw(startPosition, endPosition);
	}

	public boolean isSignalBlocked(long vehicleId, Rail.BlockReservation blockReservation) {
		return getRail().isBlocked(vehicleId, blockReservation);
	}

	public IntAVLTreeSet getSignalColors() {
		return getRail().getSignalColors();
	}

	private void writePathCache(Data data) {
		final long currentMillis = System.currentTimeMillis();
		if (currentMillis > getRailCacheCooldown) {
			rail = Data.tryGet(data.positionsToRail, startPosition, endPosition);
			if (rail == null) {
				rail = defaultRail();
			} else {
				getRailCacheCooldown = currentMillis + 1000 + RANDOM.nextInt(1000);
			}
		}
	}

	private Rail defaultRail() {
		final ObjectObjectImmutablePair<Angle, Angle> angles = Rail.getAngles(startPosition, startAngle.angleDegrees, endPosition, endAngle.angleDegrees);
		return Rail.newRail(
			startPosition, angles.left(),
			endPosition, angles.right(),
			Rail.Shape.QUADRATIC, 0, 0,
			0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
			new ObjectArrayList<>(), speedLimit == 0 ? SidingPathFinder.AIRPLANE_SPEED : speedLimit, 0,
			false, false, true, false, false, TransportMode.TRAIN
		);
	}

	public static void writePathCache(ObjectList<PathData> path, Data data, TransportMode transportMode) {
		for (int i = 0; i < path.size(); i++) {
			final PathData pathData = path.get(i);
			pathData.writePathCache(data);
			pathData.speedLimit = getRailSpeed(path, i, transportMode.defaultSpeedKilometersPerHour);
		}
	}

	/**
	 * Gets the rail speed on a path section. If {@link Rail#canAccelerate()} for the rail is {@code false}, (such as platform or turnback), search before and after for a rail with a speed.
	 *
	 * @param path                          the current path
	 * @param currentIndex                  the index of the current rail
	 * @param defaultSpeedKilometersPerHour the default value if searching fails
	 * @return the speed in km/h
	 */
	private static long getRailSpeed(ObjectList<PathData> path, int currentIndex, long defaultSpeedKilometersPerHour) {
		for (int offset = 0; offset <= Math.max(currentIndex, path.size() - currentIndex - 1); offset++) {
			for (int sign = -1; sign <= 1; sign += 2) {
				final PathData pathData = Utilities.getElement(path, currentIndex + sign * offset);

				if (pathData == null) {
					break;
				}

				if (pathData.getRail().canAccelerate()) {
					return pathData.getRail().getSpeedLimitKilometersPerHour(pathData.reversePositions);
				}

				if (offset == 0) {
					break;
				}
			}
		}

		return defaultSpeedKilometersPerHour;
	}
}
