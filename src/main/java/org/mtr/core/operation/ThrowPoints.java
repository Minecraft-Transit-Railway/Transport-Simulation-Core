package org.mtr.core.operation;

import org.mtr.core.data.Position;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.serializer.WriterBase;
import org.mtr.core.simulation.Simulator;

/**
 * Throw every set of points at a node, from a player or redstone. Refused while a vehicle holds them.
 */
public final class ThrowPoints implements SerializedDataBase {

	private long x;
	private long y;
	private long z;
	/**
	 * The exit to set, or {@code -1} to move to the next exit.
	 */
	private int exit;
	/**
	 * Which set of points at the node, by its direction ({@link org.mtr.core.tool.Angle} name), or empty for all of them.
	 */
	private String angle = "";
	/**
	 * Outcome, filled in by the simulation: see the {@code RESULT_} constants.
	 */
	private int result;
	private int resultExit;
	private int exitCount;

	public static final int RESULT_NO_POINTS = 0;
	public static final int RESULT_SET_NORMAL = 1;
	public static final int RESULT_SET_REVERSE = 2;
	public static final int RESULT_LOCKED = 3;

	public ThrowPoints(Position position, int exit) {
		this(position, exit, "");
	}

	public ThrowPoints(Position position, int exit, String angle) {
		x = position.getX();
		y = position.getY();
		z = position.getZ();
		this.exit = exit;
		this.angle = angle;
	}

	public ThrowPoints(ReaderBase readerBase) {
		updateData(readerBase);
	}

	public ThrowPoints throwPoints(Simulator simulator) {
		final Position position = new Position(x, y, z);
		result = RESULT_NO_POINTS;
		simulator.pointsManager.forEach(points -> {
			if (points.position.equals(position) && (angle.isEmpty() || points.angle.name().equals(angle))) {
				if (points.throwManually(exit, simulator.getCurrentMillis())) {
					result = points.getTargetExit() == 0 ? RESULT_SET_NORMAL : RESULT_SET_REVERSE;
					resultExit = points.getTargetExit();
					exitCount = points.exits.size();
				} else if (result == RESULT_NO_POINTS) {
					result = RESULT_LOCKED;
				}
			}
		});
		return this;
	}

	public int getResult() {
		return result;
	}

	/**
	 * @return the exit the points were set to ({@code 0} is straight)
	 */
	public int getResultExit() {
		return resultExit;
	}

	public int getExitCount() {
		return exitCount;
	}

	@Override
	public void updateData(ReaderBase readerBase) {
		x = readerBase.getLong("x", 0);
		y = readerBase.getLong("y", 0);
		z = readerBase.getLong("z", 0);
		exit = readerBase.getInt("exit", -1);
		angle = readerBase.getString("angle", "");
		result = readerBase.getInt("result", RESULT_NO_POINTS);
		resultExit = readerBase.getInt("resultExit", 0);
		exitCount = readerBase.getInt("exitCount", 0);
	}

	@Override
	public void serializeData(WriterBase writerBase) {
		writerBase.writeLong("x", x);
		writerBase.writeLong("y", y);
		writerBase.writeLong("z", z);
		writerBase.writeInt("exit", exit);
		writerBase.writeString("angle", angle);
		writerBase.writeInt("result", result);
		writerBase.writeInt("resultExit", resultExit);
		writerBase.writeInt("exitCount", exitCount);
	}
}
