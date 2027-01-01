package org.mtr.core.data;

import org.mtr.core.generated.data.SettingsSchema;
import org.mtr.core.tool.Utilities;

public class Settings extends SettingsSchema implements Utilities {

	public Settings(long lastSimulationMillis) {
		super(lastSimulationMillis);
	}

	public Settings(long simulationMillis, long gameMillis, long gameMillisPerDay, boolean timeMoving, long lastSetGameMillisMidnight) {
		this(simulationMillis);
		this.gameMillis = gameMillis;
		this.gameMillisPerDay = gameMillisPerDay;
		this.timeMoving = timeMoving;
		this.lastSetGameMillisMidnight = lastSetGameMillisMidnight;
	}

	public long getGameMillis() { return gameMillis; }
	public long getGameMillisPerDay() { return gameMillisPerDay; }
	public boolean isTimeMoving() { return timeMoving; }
	/** Rebase the game clock along with the wall clock, even for custom day lengths. */
	public long getLastSetGameMillisMidnight(long restoredSimulationMillis) {
		return lastSetGameMillisMidnight + (restoredSimulationMillis - lastSimulationMillis);
	}

	public Settings(Fields fields) {
		super(fields);
	}

	@Override
	public String getHexId() {
		return Utilities.numberToPaddedHexString(0);
	}

	@Override
	public boolean isValid() {
		return true;
	}

	public long getLastSimulationMillis() {
		final long currentMillis = System.currentTimeMillis();
		return lastSimulationMillis == 0 ? currentMillis : currentMillis - ((currentMillis - lastSimulationMillis) % MILLIS_PER_DAY);
	}
}
