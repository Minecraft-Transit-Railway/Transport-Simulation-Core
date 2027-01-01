package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.DepotCommonSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

public class DepotCommon extends DepotCommonSchema implements Utilities {

	public DepotCommon(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	public DepotCommon(Fields fields, Data data) {
		super(fields, data);
	}

	public DepotCommon(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	/**
	 * Continuous-movement vehicles (e.g. cable cars) depart at fixed-period intervals.
	 */
	public static final int CONTINUOUS_MOVEMENT_FREQUENCY = 8000;

	/**
	 * @param useRealTime whether to use wall-clock time ({@code true}) or in-game time ({@code false})
	 *                    for departure scheduling
	 */
	public void setUseRealTime(boolean useRealTime) {
		this.useRealTime = useRealTime;
	}

	/**
	 * Set the departure frequency for a given hour of the day.
	 *
	 * @param hour      hour index (0-23)
	 * @param frequency trains per hour
	 */
	public void setFrequency(int hour, int frequency) {
		if (hour >= 0 && hour < HOURS_PER_DAY) {
			while (frequencies.size() < HOURS_PER_DAY) {
				frequencies.add(0);
			}
			frequencies.set(hour, Math.max(0, frequency));
		}
	}

	/**
	 * @param repeatInfinitely whether the departure schedule should loop forever ({@code true})
	 *                         or respect the in-game day length ({@code false})
	 */
	public void setRepeatInfinitely(boolean repeatInfinitely) {
		this.repeatInfinitely = repeatInfinitely;
	}

	/** Applies to the next path generation. The default for existing depots is simple signaling. */
	public void setUsePathBasedSignaling(boolean usePathBasedSignaling) {
		this.usePathBasedSignaling = usePathBasedSignaling;
	}

	public boolean getUsePathBasedSignaling() {
		return usePathBasedSignaling;
	}

	/**
	 * @param cruisingAltitude the altitude at which vehicles in this depot travel
	 */
	public void setCruisingAltitude(long cruisingAltitude) {
		this.cruisingAltitude = cruisingAltitude;
	}

	/**
	 * @return the list of route IDs associated with this depot
	 */
	public LongArrayList getRouteIds() {
		return routeIds;
	}

	/**
	 * @return the timestamp of the last path generation attempt
	 */
	public long getLastGeneratedMillis() {
		return lastGeneratedMillis;
	}

	/** The last completed attempt, independent of the currently running trains. */
	public GenerationResult getGenerationResult() {
		return generationResult;
	}

	public List<ParamMessage> getGenerationErrors() {
		return Collections.unmodifiableList(generationErrors);
	}

	public boolean getRepeatInfinitely() {
		return repeatInfinitely;
	}

	public long getCruisingAltitude() {
		return cruisingAltitude;
	}

	public boolean getUseRealTime() {
		return useRealTime;
	}

	public long getFrequency(int hour) {
		return hour >= 0 && hour < Math.min(HOURS_PER_DAY, frequencies.size()) ? frequencies.getLong(hour) : 0;
	}

	public LongArrayList getRealTimeDepartures() {
		return realTimeDepartures;
	}

	public enum GenerationResult {
		NONE, SUCCESSFUL, PARTIAL_SUCCESS, FAILED
	}
}
