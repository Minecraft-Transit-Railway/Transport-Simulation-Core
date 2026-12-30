package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SavedRailBaseSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;

/** Track shared by platforms and sidings. Each concrete type binds its own area. */
public abstract class SavedRailBase extends SavedRailBaseSchema {

	public @Nullable Rail rail;

	public SavedRailBase(Position position1, Position position2, TransportMode transportMode, Data data) {
		super(position1, position2, transportMode, data);
		name = "1";
	}

	public SavedRailBase(Fields fields, Data data) {
		super(fields, data);
	}

	public SavedRailBase(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	@Override
	public boolean isValid() {
		return true;
	}

	public boolean containsPos(Position position) {
		return position1.equals(position) || position2.equals(position);
	}

	public Position getMidPosition() {
		final Position offsetPosition = position1.offset(position2);
		return new Position(offsetPosition.getX() / 2, offsetPosition.getY() / 2, offsetPosition.getZ() / 2);
	}

	public boolean isInvalidSavedRail() {
		updateRailCache();
		return rail == null || this instanceof Platform && !rail.isPlatform() || this instanceof SidingCommon && !rail.isSiding();
	}

	public Position getRandomPosition() {
		return position1;
	}

	public Position getOtherPosition(Position position) {
		return position.equals(position1) ? position2 : position1;
	}

	public boolean closeTo(Position position, double radius) {
		return Utilities.isBetween(position, position1, position2, radius);
	}

	public double getApproximateClosestDistance(Position position) {
		if (rail == null) {
			return Double.MAX_VALUE;
		} else {
			final double[] previousPosition = {0, 0, 0};
			final double[] closestDistance = {Double.MAX_VALUE};

			rail.railMath.render((x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, tiltAngle) -> {
				iterateAndCheckDistance(x1, y1, z1, previousPosition, position, closestDistance);
				iterateAndCheckDistance(x3, y3, z3, previousPosition, position, closestDistance);
			}, 1, 0, 0);

			return closestDistance[0];
		}
	}

	public void updateRailCache() {
		rail = Data.tryGet(data.positionsToRail, position1, position2);
	}

	private static void iterateAndCheckDistance(double x, double y, double z, double[] previousPosition, Position position, double[] closestDistance) {
		if (x != previousPosition[0] || y != previousPosition[1] || z != previousPosition[2]) {
			previousPosition[0] = x;
			previousPosition[1] = y;
			previousPosition[2] = z;
			final Position newPosition = new Position((long) Math.floor(x), (long) Math.floor(y), (long) Math.floor(z));
			final long newDistance = newPosition.manhattanDistance(position);
			if (newDistance < closestDistance[0]) {
				closestDistance[0] = newDistance;
			}
		}
	}

	private static boolean isNumber(String text) {
		try {
			Double.parseDouble(text);
			return true;
		} catch (Exception e) {
			return false;
		}
	}

	@Override
	public int compareTo(NameColorDataBase compare) {
		final boolean thisIsNumber = isNumber(name);
		final boolean compareIsNumber = isNumber(compare.getName());

		if (thisIsNumber && compareIsNumber) {
			final int floatCompare = Float.compare(Float.parseFloat(name), Float.parseFloat(compare.getName()));
			return floatCompare == 0 ? super.compareTo(compare) : floatCompare;
		} else if (thisIsNumber) {
			return -1;
		} else if (compareIsNumber) {
			return 1;
		} else {
			return super.compareTo(compare);
		}
	}
}
