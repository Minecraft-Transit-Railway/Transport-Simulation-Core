package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Points;
import org.mtr.core.data.Position;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.serializer.WriterBase;
import org.mtr.core.simulation.Simulator;

/**
 * Client asks for the state of every set of points near a position, to draw them.
 */
public final class PointsRequest implements SerializedDataBase {

	private long x;
	private long y;
	private long z;
	private double radius;

	public PointsRequest(Position position, double radius) {
		x = position.getX();
		y = position.getY();
		z = position.getZ();
		this.radius = radius;
	}

	public PointsRequest(ReaderBase readerBase) {
		updateData(readerBase);
	}

	public PointsResponse query(Simulator simulator) {
		final ObjectArrayList<Points> pointsList = new ObjectArrayList<>();
		simulator.pointsManager.forEachNear(new Position(x, y, z), radius, pointsList::add);
		return new PointsResponse(pointsList);
	}

	@Override
	public void updateData(ReaderBase readerBase) {
		x = readerBase.getLong("x", 0);
		y = readerBase.getLong("y", 0);
		z = readerBase.getLong("z", 0);
		radius = readerBase.getDouble("radius", 0);
	}

	@Override
	public void serializeData(WriterBase writerBase) {
		writerBase.writeLong("x", x);
		writerBase.writeLong("y", y);
		writerBase.writeLong("z", z);
		writerBase.writeDouble("radius", radius);
	}
}
