package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SignalModificationSchema;

import java.io.IOException;

public final class SignalModification extends SignalModificationSchema {

	public SignalModification(Position position1, Position position2, boolean clearAll) {
		super(position1, position2, clearAll);
	}

	public SignalModification(Fields fields) {
		super(fields);
	}

	public SignalModification(MessageUnpacker in) throws IOException {
		super(in);
	}

	@Override
	public boolean isValid() {
		return !position1.equals(position2);
	}

	@Override
	protected Position getPosition1() {
		return position1;
	}

	@Override
	protected Position getPosition2() {
		return position2;
	}

	@Nullable
	public Rail applyModificationToRail(Data data) {
		final Rail rail = data.railIdMap.get(getHexId());
		if (rail != null) {
			rail.applyModification(this);
		}
		return rail;
	}

	public void putColorToAdd(int color) {
		signalColorsAdd.add(color);
	}

	public void putColorToRemove(int color) {
		signalColorsRemove.add(color);
	}

	boolean getIsClearAll() {
		return clearAll;
	}

	LongArrayList getSignalColorsAdd() {
		return signalColorsAdd;
	}

	LongArrayList getSignalColorsRemove() {
		return signalColorsRemove;
	}
}
