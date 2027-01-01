package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Depot;
import org.mtr.core.generated.operation.DepotOperationByNameSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

public final class DepotOperationByName extends DepotOperationByNameSchema {

	public DepotOperationByName() {
	}

	public DepotOperationByName(Fields fields) {
		super(fields);
	}

	public DepotOperationByName(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void setFilter(String filter) {
		this.filter = filter;
	}

	public void generate(Simulator simulator) {
		Depot.generateDepotsByName(simulator, filter);
	}

	public void clear(Simulator simulator) {
		Depot.clearDepotsByName(simulator, filter);
	}

	public void instantDeploy(Simulator simulator) {
		simulator.instantDeployDepotsByName(simulator, filter);
	}
}
