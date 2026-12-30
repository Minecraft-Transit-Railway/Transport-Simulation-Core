package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.operation.ListDataRequestSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

/** The dashboard sends an empty array. The response is built entirely by the simulator. */
public final class ListDataRequest extends ListDataRequestSchema {

	public ListDataRequest() {
	}

	public ListDataRequest(MessageUnpacker in) throws IOException {
		super(in);
	}

	public ListDataResponse list(Simulator simulator) {
		return new ListDataResponse(simulator).list();
	}
}
