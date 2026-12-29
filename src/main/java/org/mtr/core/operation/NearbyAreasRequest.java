package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.AreaBase;
import org.mtr.core.data.Position;
import org.mtr.core.generated.operation.NearbyAreasRequestSchema;

import java.io.IOException;

public final class NearbyAreasRequest extends NearbyAreasRequestSchema {

	public NearbyAreasRequest(Position position, long radius) {
		super(position, radius);
	}

	public NearbyAreasRequest(Fields fields) {
		super(fields);
	}

	public NearbyAreasRequest(MessageUnpacker in) throws IOException {
		super(in);
	}

	public NearbyAreasResponse query(ObjectArraySet<? extends AreaBase> areaSet) {
		final NearbyAreasResponse nearbyAreasResponse = new NearbyAreasResponse();
		areaSet.forEach(area -> {
			if (area.inArea(position, radius)) {
				nearbyAreasResponse.add(area);
			}
		});
		return nearbyAreasResponse;
	}
}
