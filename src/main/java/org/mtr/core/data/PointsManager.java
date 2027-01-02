package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.tool.Angle;

import org.jspecify.annotations.Nullable;
import java.util.function.Consumer;

/**
 * Finds every set of points in the rail network and keeps their state.
 * Points are found automatically, so existing worlds need no changes: any node where two or more train rails leave in the
 * same direction is a set of points.
 */
public final class PointsManager {

	private final Object2ObjectOpenHashMap<String, Points> pointsMap = new Object2ObjectOpenHashMap<>();
	/**
	 * Saved positions waiting for their points to be found (loading happens before the rail network is built).
	 */
	private final Object2IntOpenHashMap<String> pendingSavedExits = new Object2IntOpenHashMap<>();

	/**
	 * Rebuild the points from the rail network, keeping the state of points that still exist.
	 */
	void rebuild(Object2ObjectOpenHashMap<Position, Object2ObjectOpenHashMap<Position, Rail>> positionsToRail) {
		final Object2ObjectOpenHashMap<String, Points> oldPointsMap = new Object2ObjectOpenHashMap<>(pointsMap);
		pointsMap.clear();

		positionsToRail.forEach((position, railsAtPosition) -> {
			final Object2ObjectOpenHashMap<Angle, ObjectArrayList<Rail>> railsByAngle = new Object2ObjectOpenHashMap<>();
			railsAtPosition.forEach((otherPosition, rail) -> {
				if (rail.getTransportMode() == TransportMode.TRAIN && !rail.canTurnBack()) {
					railsByAngle.computeIfAbsent(rail.getStartAngle(position), key -> new ObjectArrayList<>()).add(rail);
				}
			});

			railsByAngle.forEach((angle, rails) -> {
				if (rails.size() >= 2) {
					rails.sort((rail1, rail2) -> {
						final int compare = Double.compare(getDivergence(position, angle, rail1), getDivergence(position, angle, rail2));
						return compare == 0 ? rail1.getHexId().compareTo(rail2.getHexId()) : compare;
					});
					final Points points = new Points(position, angle, rails);
					final String id = points.getId();
					points.copyState(oldPointsMap.get(id));
					if (pendingSavedExits.containsKey(id)) {
						points.setSavedExit(pendingSavedExits.removeInt(id));
					}
					pointsMap.put(id, points);
				}
			});
		});
	}

	@Nullable
	public Points get(Position position, Angle angle) {
		return pointsMap.get(Points.getId(position, angle));
	}

	@Nullable
	public Points get(String id) {
		return pointsMap.get(id);
	}

	/**
	 * @return the points this rail is an exit of at the given end, or {@code null} if that end is not a set of points
	 */
	@Nullable
	public Points getPointsForRailEnd(Rail rail, Position railEnd) {
		final Points points = get(railEnd, rail.getStartAngle(railEnd));
		return points != null && points.getExitIndex(rail) >= 0 ? points : null;
	}

	public void forEach(Consumer<Points> consumer) {
		pointsMap.values().forEach(consumer);
	}

	public void forEachNear(Position position, double radius, Consumer<Points> consumer) {
		pointsMap.values().forEach(points -> {
			if (points.position.manhattanDistance(position) <= radius * 3) {
				consumer.accept(points);
			}
		});
	}

	public int size() {
		return pointsMap.size();
	}

	public void tick(long currentMillis) {
		pointsMap.values().forEach(points -> points.tick(currentMillis));
	}

	/**
	 * Client-side: apply states received from the server.
	 */
	public void applyFromServer(ObjectArrayList<ReaderBase> states, long currentMillis) {
		states.forEach(readerBase -> {
			final Points points = pointsMap.get(readerBase.getString("id", ""));
			if (points != null) {
				points.applyFromServer(readerBase, currentMillis);
			}
		});
	}

	/**
	 * Client-side: finish local throws whose time is up.
	 */
	public void tickClient(long currentMillis) {
		pointsMap.values().forEach(points -> points.tickClient(currentMillis));
	}

	// Saving: only the position of each set of points is kept

	public Object2IntOpenHashMap<String> getSavedExits() {
		final Object2IntOpenHashMap<String> savedExits = new Object2IntOpenHashMap<>(pendingSavedExits);
		pointsMap.forEach((id, points) -> {
			if (points.getTargetExit() != 0) {
				savedExits.put(id, points.getTargetExit());
			}
		});
		return savedExits;
	}

	public void loadSavedExits(Object2IntOpenHashMap<String> savedExits) {
		savedExits.forEach((id, exit) -> {
			final Points points = pointsMap.get(id);
			if (points == null) {
				pendingSavedExits.put(id, (int) exit);
			} else {
				points.setSavedExit(exit);
			}
		});
	}

	/**
	 * How far a rail strays from the straight-ahead direction: the sideways offset of its far end plus how much it turns.
	 * The smallest is the normal (straight) position.
	 */
	private static double getDivergence(Position position, Angle angle, Rail rail) {
		final Position otherPosition = rail.getPosition1().equals(position) ? rail.getPosition2() : rail.getPosition1();
		final double dx = otherPosition.getX() - position.getX();
		final double dz = otherPosition.getZ() - position.getZ();
		final double sideways = Math.abs(dx * angle.sin - dz * angle.cos);
		final double endAngle = rail.getStartAngle(otherPosition).getOpposite().angleDegrees;
		double turn = Math.abs(endAngle - angle.angleDegrees) % 360;
		if (turn > 180) {
			turn = 360 - turn;
		}
		return sideways + turn / 10;
	}
}
