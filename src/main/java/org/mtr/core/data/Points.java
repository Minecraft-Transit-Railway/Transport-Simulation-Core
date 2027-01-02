package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.serializer.WriterBase;
import org.mtr.core.tool.Angle;

import org.jspecify.annotations.Nullable;

/**
 * A set of points (a turnout): a node where two or more rails leave in the same direction.
 * Exit {@code 0} is the normal (straight) position; the others are reverse positions, ordered from least to most diverging.
 * <p>
 * Server-side, trains ask for the exit they need ({@link #request}); a throw takes {@link #THROW_MILLIS}, and the points are
 * leased to one vehicle while it approaches and passes over them, so they can't be thrown under or in front of it.
 * Client-side, only the state is mirrored for rendering.
 */
public final class Points implements SerializedDataBase {

	public final Position position;
	public final Angle angle;
	/**
	 * Rails leaving {@link #position} at {@link #angle}; index {@code 0} is the normal position.
	 */
	public final ObjectImmutableList<Rail> exits;

	private int currentExit;
	private int targetExit;
	private long throwStartMillis;
	private long leaseVehicleId;
	private long leaseUntilMillis;
	/**
	 * When the current holder started holding the points, and when it was last actually on them.
	 */
	private long leaseStartMillis;
	private long lastOnPointsMillis;
	/**
	 * Snapshot written by {@link #tick(long)} for the network form, so serializing needs no clock.
	 */
	private boolean lockedSnapshot;
	private long throwElapsedSnapshot;

	public static final long THROW_MILLIS = 3000;
	public static final long LEASE_MILLIS = 1500;
	/**
	 * A vehicle that has only reserved the points (it is not on them yet) gives them up to another waiting vehicle after
	 * this long, so two vehicles waiting for each other can't deadlock.
	 */
	public static final long MAX_RESERVE_MILLIS = 20000;
	private static final long MANUAL_VEHICLE_ID = Long.MIN_VALUE;

	Points(Position position, Angle angle, ObjectArrayList<Rail> exits) {
		this.position = position;
		this.angle = angle;
		this.exits = new ObjectImmutableList<>(exits);
	}

	public String getId() {
		return getId(position, angle);
	}

	public static String getId(Position position, Angle angle) {
		return position.getX() + "_" + position.getY() + "_" + position.getZ() + "_" + angle.name();
	}

	/**
	 * @return the exit index of this rail, or {@code -1} if the rail is not one of the exits
	 */
	public int getExitIndex(Rail rail) {
		for (int i = 0; i < exits.size(); i++) {
			if (exits.get(i) == rail) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * @return the far end of an exit rail (the end that is not {@link #position})
	 */
	public Position getExitEnd(int exit) {
		final Rail rail = exits.get(exit);
		return rail.getPosition1().equals(position) ? rail.getPosition2() : rail.getPosition1();
	}

	public int getCurrentExit() {
		return currentExit;
	}

	public int getTargetExit() {
		return targetExit;
	}

	public boolean isThrowing() {
		return currentExit != targetExit;
	}

	/**
	 * @return how far the blades have moved from {@link #getCurrentExit()} to {@link #getTargetExit()}, from {@code 0} to {@code 1}
	 */
	public double getThrowProgress(long currentMillis) {
		return isThrowing() ? Math.max(0, Math.min(1, (double) (currentMillis - throwStartMillis) / THROW_MILLIS)) : 0;
	}

	public boolean isLocked(long currentMillis) {
		return leaseUntilMillis > currentMillis;
	}

	public long getLeaseVehicleId() {
		return leaseVehicleId;
	}

	/**
	 * A vehicle asks for the points to be set to an exit. Server-side only.
	 *
	 * @return {@code true} if the points are already set and locked to that exit for this vehicle, so it may pass;
	 * {@code false} if it must stop in front of them (a throw may have been started)
	 */
	public boolean request(long vehicleId, int exit, long currentMillis) {
		if (exit < 0 || exit >= exits.size()) {
			return false;
		}
		if (isLocked(currentMillis) && leaseVehicleId != vehicleId) {
			final boolean holderOnPoints = currentMillis - lastOnPointsMillis < LEASE_MILLIS;
			if (holderOnPoints || currentMillis - leaseStartMillis < MAX_RESERVE_MILLIS) {
				return false;
			}
			// The holder has only been reserving the points for too long without reaching them; let this vehicle have them
		}
		// Never throw points the vehicle itself is standing on
		if (leaseVehicleId == vehicleId && currentMillis - lastOnPointsMillis < LEASE_MILLIS && currentExit != exit) {
			return false;
		}
		// Reserve the points for this vehicle, so a second vehicle can't keep re-throwing them while they move
		if (leaseVehicleId != vehicleId || !isLocked(currentMillis)) {
			leaseStartMillis = currentMillis;
		}
		leaseVehicleId = vehicleId;
		leaseUntilMillis = currentMillis + LEASE_MILLIS;
		if (isThrowing()) {
			if (targetExit != exit) {
				startThrow(exit, currentMillis);
			}
			return false;
		}
		if (currentExit == exit) {
			return true;
		}
		startThrow(exit, currentMillis);
		return false;
	}

	/**
	 * Keep the points locked for a vehicle that is already on or right at them. Never starts a throw.
	 */
	public void hold(long vehicleId, int exit, long currentMillis) {
		if (!isThrowing() && currentExit == exit && (!isLocked(currentMillis) || leaseVehicleId == vehicleId)) {
			if (leaseVehicleId != vehicleId || !isLocked(currentMillis)) {
				leaseStartMillis = currentMillis;
			}
			lastOnPointsMillis = currentMillis;
			leaseVehicleId = vehicleId;
			leaseUntilMillis = currentMillis + LEASE_MILLIS;
		}
	}

	/**
	 * Throw the points from outside the simulation (a player or redstone). Refused while a vehicle holds them.
	 *
	 * @param exit the exit to set, or {@code -1} to move to the next exit
	 * @return {@code true} if the throw was accepted
	 */
	public boolean throwManually(int exit, long currentMillis) {
		if (isLocked(currentMillis) && leaseVehicleId != MANUAL_VEHICLE_ID) {
			return false;
		}
		final int newExit = exit < 0 ? (targetExit + 1) % exits.size() : Math.min(exit, exits.size() - 1);
		if (newExit != targetExit) {
			startThrow(newExit, currentMillis);
		}
		return true;
	}

	void tick(long currentMillis) {
		if (isThrowing() && currentMillis - throwStartMillis >= THROW_MILLIS) {
			currentExit = targetExit;
		}
		lockedSnapshot = isLocked(currentMillis);
		throwElapsedSnapshot = isThrowing() ? currentMillis - throwStartMillis : 0;
	}

	/**
	 * Client-side: apply a state received from the server.
	 */
	void applyFromServer(ReaderBase readerBase, long currentMillis) {
		currentExit = Math.max(0, Math.min(exits.size() - 1, readerBase.getInt("currentExit", currentExit)));
		targetExit = Math.max(0, Math.min(exits.size() - 1, readerBase.getInt("targetExit", targetExit)));
		throwStartMillis = currentMillis - readerBase.getLong("throwElapsed", 0);
		lockedSnapshot = readerBase.getBoolean("locked", false);
		leaseUntilMillis = lockedSnapshot ? Long.MAX_VALUE : 0;
	}

	/**
	 * Client-side: finish a throw locally once its time is up, so the animation ends even between server updates.
	 */
	void tickClient(long currentMillis) {
		if (isThrowing() && currentMillis - throwStartMillis >= THROW_MILLIS) {
			currentExit = targetExit;
		}
	}

	/**
	 * Keep the position and lock of the previous points at the same place when rails are rebuilt.
	 */
	void copyState(@Nullable Points oldPoints) {
		if (oldPoints != null && oldPoints.exits.size() == exits.size()) {
			currentExit = oldPoints.currentExit;
			targetExit = oldPoints.targetExit;
			throwStartMillis = oldPoints.throwStartMillis;
			leaseVehicleId = oldPoints.leaseVehicleId;
			leaseUntilMillis = oldPoints.leaseUntilMillis;
		}
	}

	void setSavedExit(int exit) {
		if (exit >= 0 && exit < exits.size()) {
			currentExit = exit;
			targetExit = exit;
		}
	}

	private void startThrow(int exit, long currentMillis) {
		targetExit = exit;
		throwStartMillis = currentMillis;
	}

	// Network form: what a client needs to draw the points

	@Override
	public void updateData(ReaderBase readerBase) {
		// State is applied through applyFromServer, which needs the local clock
	}

	@Override
	public void serializeData(WriterBase writerBase) {
		writerBase.writeString("id", getId());
		writerBase.writeInt("currentExit", currentExit);
		writerBase.writeInt("targetExit", targetExit);
		writerBase.writeLong("throwElapsed", throwElapsedSnapshot);
		writerBase.writeBoolean("locked", lockedSnapshot);
	}
}
