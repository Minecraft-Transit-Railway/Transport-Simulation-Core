package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.HomeCommonSchema;

import java.io.IOException;

public class HomeCommon extends HomeCommonSchema {

	public HomeCommon(Data data) {
		this(TransportMode.values()[0], data);
	}

	protected HomeCommon(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	public HomeCommon(Fields fields, Data data) {
		super(fields, data);
	}

	public HomeCommon(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	public long getPopulation() {
		return population;
	}

	public void setPopulation(long population) {
		this.population = population;
	}
}
