package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Points;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.serializer.WriterBase;

/**
 * States of a group of points. Server-side it wraps the points; client-side it keeps the raw states to apply.
 */
public final class PointsResponse implements SerializedDataBase {

	private final ObjectArrayList<Points> pointsList;
	private final ObjectArrayList<ReaderBase> states = new ObjectArrayList<>();

	PointsResponse(ObjectArrayList<Points> pointsList) {
		this.pointsList = pointsList;
	}

	public PointsResponse(ReaderBase readerBase) {
		pointsList = new ObjectArrayList<>();
		updateData(readerBase);
	}

	public ObjectArrayList<ReaderBase> getStates() {
		return states;
	}

	@Override
	public void updateData(ReaderBase readerBase) {
		readerBase.iterateReaderArray("points", states::clear, states::add);
	}

	@Override
	public void serializeData(WriterBase writerBase) {
		final WriterBase.Array array = writerBase.writeArray("points");
		pointsList.forEach(points -> points.serializeData(array.writeChild()));
	}
}
