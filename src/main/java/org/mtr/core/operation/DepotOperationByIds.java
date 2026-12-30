package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Depot;
import org.mtr.core.generated.operation.DepotOperationByIdsSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

public final class DepotOperationByIds extends DepotOperationByIdsSchema {

	public DepotOperationByIds() {
	}

	public DepotOperationByIds(Fields fields) {
		super(fields);
	}

	public DepotOperationByIds(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void addDepotId(long depotId) {
		depotIds.add(depotId);
	}

	public void generate(Simulator simulator) {
		Depot.generateDepots(simulator, getDepots(simulator));
	}

	public void clear(Simulator simulator) {
		Depot.clearDepots(getDepots(simulator));
	}

	public void instantDeploy(Simulator simulator) {
		simulator.instantDeployDepots(getDepots(simulator));
	}

	private ObjectArrayList<Depot> getDepots(Simulator simulator) {
		final ObjectArrayList<Depot> depots = new ObjectArrayList<>();
		depotIds.forEach(depotId -> {
			final Depot depot = simulator.depotIdMap.get(depotId);
			if (depot != null) {
				depots.add(depot);
			}
		});
		return depots;
	}
}
