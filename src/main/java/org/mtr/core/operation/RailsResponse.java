package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Rail;
import org.mtr.core.generated.operation.RailsResponseSchema;

import java.io.IOException;

public final class RailsResponse extends RailsResponseSchema {

	RailsResponse() {
		super();
	}

	public RailsResponse(Fields fields) {
		super(fields);
	}

	public RailsResponse(MessageUnpacker in) throws IOException {
		super(in);
	}

	public ObjectImmutableList<Rail> getRails() {
		return new ObjectImmutableList<>(rails);
	}

	void add(Rail rail) {
		rails.add(rail);
	}
}
