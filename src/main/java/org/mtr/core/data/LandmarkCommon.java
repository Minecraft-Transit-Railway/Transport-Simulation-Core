package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.LandmarkCommonSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;

public class LandmarkCommon extends LandmarkCommonSchema {

	public LandmarkCommon(Data data) {
		this(TransportMode.values()[0], data);
	}

	protected LandmarkCommon(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	public LandmarkCommon(Fields fields, Data data) {
		super(fields, data);
	}

	public LandmarkCommon(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	public boolean getUseRealTime() {
		return useRealTime;
	}

	public long getDensity(int hour) {
		return hour >= 0 && hour < Math.min(Utilities.HOURS_PER_DAY, densities.size()) ? densities.getLong(hour) : 0;
	}

	public void setUseRealTime(boolean useRealTime) {
		this.useRealTime = useRealTime;
	}

	public void setDensity(int hour, int density) {
		if (hour >= 0 && hour < Utilities.HOURS_PER_DAY) {
			while (densities.size() < Utilities.HOURS_PER_DAY) {
				densities.add(0);
			}
			densities.set(hour, Math.max(0, density));
		}
	}
}
