package org.mtr.core.operation;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Rail;
import org.mtr.core.generated.operation.BlockRailsSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

public final class BlockRails extends BlockRailsSchema {

	public BlockRails(ObjectArrayList<String> railIds, IntArrayList signalColors) {
		this.railIds.addAll(railIds);
		signalColors.forEach(this.signalColors::add);
	}

	public BlockRails(Fields fields) {
		super(fields);
	}

	public BlockRails(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void blockRails(Simulator simulator) {
		railIds.forEach(railId -> {
			final Rail rail = simulator.railIdMap.get(railId);
			if (rail != null) {
				rail.blockRail(signalColors);
			}
		});
	}
}
