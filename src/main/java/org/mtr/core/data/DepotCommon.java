package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.DepotCommonSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.function.IntConsumer;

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

	/**
	 * @return the status of the last path generation attempt
	 */
	public GeneratedStatus getLastGeneratedStatus() {
		return lastGeneratedStatus;
	}

	/**
	 * @param generationStatusConsumer               if path generation failed between two saved rails, this consumer will be called with the saved rail IDs that path generation failed at
	 * @param lastGeneratedFailedSidingCountConsumer if path generation failed between the siding and the main path, this consumer will be called with the number of sidings that couldn't connect to the main path
	 */
	public void getFailedPlatformIds(GenerationStatusConsumer generationStatusConsumer, IntConsumer lastGeneratedFailedSidingCountConsumer) {
		if (lastGeneratedFailedStartId != 0 && lastGeneratedFailedEndId != 0) {
			generationStatusConsumer.accept(lastGeneratedFailedStartId, lastGeneratedFailedEndId);
		}
		if (lastGeneratedFailedSidingCount > 0) {
			lastGeneratedFailedSidingCountConsumer.accept((int) lastGeneratedFailedSidingCount);
		}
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

	@FunctionalInterface
	public interface GenerationStatusConsumer {
		void accept(long lastGeneratedFailedStartId, long lastGeneratedFailedEndId);
	}

	public enum GeneratedStatus {
		NONE, SUCCESSFUL, NO_SIDINGS, TWO_PLATFORMS_REQUIRED, PATH_NOT_FOUND
	}
}
