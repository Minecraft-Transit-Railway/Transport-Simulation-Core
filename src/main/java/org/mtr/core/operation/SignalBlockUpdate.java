package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Rail;
import org.mtr.core.generated.operation.SignalBlockUpdateSchema;

import java.io.IOException;

public final class SignalBlockUpdate extends SignalBlockUpdateSchema {

	public SignalBlockUpdate(Rail rail) {
		super(rail.getHexId());
		rail.iteratePreBlockedSignalColors(preBlockedSignalColors::add);
		rail.iterateCurrentlyBlockedSignalColors(currentlyBlockedSignalColors::add);
	}

	public SignalBlockUpdate(Fields fields) {
		super(fields);
	}

	public SignalBlockUpdate(MessageUnpacker in) throws IOException {
		super(in);
	}

	public String getRailId() {
		return railId;
	}

	public LongArrayList getPreBlockedSignalColors() {
		return preBlockedSignalColors;
	}

	public LongArrayList getCurrentlyBlockedSignalColors() {
		return currentlyBlockedSignalColors;
	}
}
