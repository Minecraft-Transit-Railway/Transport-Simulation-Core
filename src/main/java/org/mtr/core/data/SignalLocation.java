package org.mtr.core.data;

import org.mtr.core.tool.Angle;

/** Player-configured signal at a node, facing the direction of travel. */
public record SignalLocation(Position position, Angle travelDirection) {
}
