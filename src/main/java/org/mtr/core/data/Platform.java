package org.mtr.core.data;

import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectAVLTreeSet;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.PlatformSchema;
import org.mtr.core.oba.Stop;
import org.mtr.core.oba.StopDirection;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.EnumHelper;
import org.mtr.core.tool.LatLon;
import org.mtr.core.tool.Utilities;

import java.io.IOException;

/**
 * A boarding location inside a {@link Station} where vehicles dwell to pick up and drop off
 * passengers.
 *
 * <p>Each platform sits on exactly one {@link Rail} segment (its track) and is referenced by
 * the {@link Route}s that stop at it through {@link #routes}; {@link #routeColors} caches the
 * union of route colours for fast UI rendering, and {@link #anglesFromDepot} memoises the
 * approach angle from each depot so the OBA stop-direction lookup does not have to recompute
 * it.</p>
 */
public final class Platform extends PlatformSchema {

	public @Nullable Station area;

	public final ObjectAVLTreeSet<Route> routes = new ObjectAVLTreeSet<>();
	public final IntAVLTreeSet routeColors = new IntAVLTreeSet();
	private final Long2ObjectOpenHashMap<@Nullable Angle> anglesFromDepot = new Long2ObjectOpenHashMap<>();

	public Platform(Position position1, Position position2, TransportMode transportMode, Data data) {
		super(position1, position2, transportMode, data);
	}

	public Platform(Fields fields, Data data) {
		super(fields, data);
	}

	public Platform(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	@Override
	public boolean applyRequestFields(Request request) {
		return super.applyRequestFields(request);
	}

	public void setDwellTime(long dwellTime) {
		this.dwellTime = dwellTime;
	}

	public long getDwellTime() {
		return transportMode.continuousMovement ? 1 : Math.max(1, dwellTime);
	}

	public void setAngles(long depotId, @Nullable Angle angle) {
		anglesFromDepot.put(depotId, angle);
	}

	public String getStationName() {
		return area == null ? "" : area.getName();
	}

	public Stop getOBAStopElement(IntAVLTreeSet routesUsed) {
		Angle angle = null;
		for (final Angle checkAngle : anglesFromDepot.values()) {
			if (angle == null) {
				angle = checkAngle;
			} else if (angle != checkAngle) {
				angle = null;
				break;
			}
		}

		final LatLon latLon = new LatLon(getMidPosition());
		final String stationName = area == null ? "" : Utilities.formatName(area.getName());
		final Stop stop = new Stop(
			getHexId(),
			getHexId(),
			String.format("%s%s%s%s", stationName, !stationName.isEmpty() && !name.isEmpty() ? " - " : "", name.isEmpty() ? "" : "Platform ", name),
			latLon.lat(),
			latLon.lon(),
			EnumHelper.valueOf(StopDirection.NONE, angle == null ? "" : angle.getClosest45().toString())
		);

		routeColors.forEach(color -> {
			stop.addRouteId(Utilities.numberToPaddedHexString(color, 6));
			routesUsed.add(color);
		});

		return stop;
	}
}
