package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.extern.log4j.Log4j2;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.SignalModification;
import org.mtr.core.data.TransportMode;
import org.mtr.core.tool.Angle;

import java.util.List;
import java.util.UUID;

@Log4j2
final class LegacyRailLoader {

	static List<Rail> convert(List<LegacyRailNode> legacyRailNodes, List<LegacySignalBlock> legacySignalBlocks) {
		final List<Rail> rails = new ObjectArrayList<>();

		final Object2ObjectOpenHashMap<UUID, MTR3DataFixer.RailType> railCache = new Object2ObjectOpenHashMap<>();

		legacyRailNodes.forEach(legacyRailNode -> {
			final Position startPosition = legacyRailNode.getStartPosition();
			final long startPositionLong = legacyRailNode.getStartPositionLong();
			legacyRailNode.iterateConnections(railNodeConnection -> {
				final MTR3DataFixer.RailType railType = railNodeConnection.getRailType();
				final Position endPosition = railNodeConnection.getEndPosition();
				final long endPositionLong = railNodeConnection.getEndPositionLong();
				final Angle startAngle = railNodeConnection.getStartAngle();
				final Angle endAngle = railNodeConnection.getEndAngle();
				final TransportMode transportMode = railNodeConnection.getTransportMode();
				final String modelKey = railNodeConnection.getModelKey();
				final ObjectArrayList<String> styles;
				if (modelKey.isEmpty()) {
					styles = transportMode == TransportMode.BOAT ? new ObjectArrayList<>() : ObjectArrayList.of("default");
				} else if (modelKey.equals("null")) {
					styles = new ObjectArrayList<>();
				} else {
					// RailMath renders from the lexicographically smaller endpoint.
					final boolean flip = railNodeConnection.getIsSecondaryDirection() ^ (startPosition.compareTo(endPosition) > 0);
					styles = ObjectArrayList.of(modelKey + (flip ? "_2" : "_1"));
				}
				final double verticalRadius = railNodeConnection.getVerticalRadius();
				final UUID uuid = getUuid(startPositionLong, endPositionLong);
				final MTR3DataFixer.RailType oldRailType = railCache.remove(uuid);

				if (oldRailType != null) {
					final Rail rail = switch (railType) {
						case PLATFORM -> Rail.newPlatformRail(
							startPosition, startAngle,
							endPosition, endAngle,
							verticalRadius == 0 ? Rail.Shape.QUADRATIC : Rail.Shape.TWO_RADII, Math.max(verticalRadius, 0), 0,
							0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
							styles, transportMode
						);
						case SIDING -> Rail.newSidingRail(
							startPosition, startAngle,
							endPosition, endAngle,
							verticalRadius == 0 ? Rail.Shape.QUADRATIC : Rail.Shape.TWO_RADII, Math.max(verticalRadius, 0), 0,
							0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
							styles, transportMode
						);
						case TURN_BACK -> Rail.newTurnBackRail(
							startPosition, startAngle,
							endPosition, endAngle,
							verticalRadius == 0 ? Rail.Shape.QUADRATIC : Rail.Shape.TWO_RADII, Math.max(verticalRadius, 0), 0,
							0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
							styles, transportMode
						);
						default -> {
							final Rail.Shape shape = railType == MTR3DataFixer.RailType.CABLE_CAR || oldRailType == MTR3DataFixer.RailType.CABLE_CAR ? Rail.Shape.CABLE : (verticalRadius == 0 ? Rail.Shape.QUADRATIC : Rail.Shape.TWO_RADII);
							yield Rail.newRail(
								startPosition, startAngle,
								endPosition, endAngle,
								shape, Math.max(verticalRadius, 0), 0,
								0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
								styles, railType.speedLimitKilometersPerHour, oldRailType.speedLimitKilometersPerHour,
								false, false, true, railType == MTR3DataFixer.RailType.RUNWAY || oldRailType == MTR3DataFixer.RailType.RUNWAY, true, transportMode
							);
						}
					};

					final SignalModification signalModification = new SignalModification(startPosition, endPosition, false);
					legacySignalBlocks.forEach(legacySignalBlock -> {
						if (legacySignalBlock.isRail(startPosition, endPosition)) {
							signalModification.putColorToAdd(legacySignalBlock.getColor());
						}
					});
					rail.applyModification(signalModification);
					rails.add(rail);
				} else {
					railCache.put(uuid, railType);
				}
			});
		});
		if (!railCache.isEmpty()) {
			log.warn("Ignored {} legacy rail connections without a reverse connection", railCache.size());
		}
		return rails;
	}

	private static UUID getUuid(long value1, long value2) {
		return value1 > value2 ? new UUID(value1, value2) : new UUID(value2, value1);
	}
}
