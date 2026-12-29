package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SidingCommonSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;

public class SidingCommon extends SidingCommonSchema implements Utilities {

	private @Nullable DepotCommon area;

	public SidingCommon(Position position1, Position position2, double railLength, TransportMode transportMode, Data data) {
		this(getRailLength(railLength), position1, position2, transportMode, data);
	}

	protected SidingCommon(double railLength, Position position1, Position position2, TransportMode transportMode, Data data) {
		super(railLength, position1, position2, transportMode, data);
	}

	public SidingCommon(Fields fields, Data data) {
		super(fields, data);
	}

	public SidingCommon(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	public static final double ACCELERATION_DEFAULT = 1D / 250000;
	public static final double MAX_ACCELERATION = 1D / 50000;
	public static final double MIN_ACCELERATION = 1D / 2500000;

	@Nullable
	public DepotCommon getArea() {
		return area;
	}

	final void bindArea(@Nullable DepotCommon area) {
		this.area = area;
	}

	public double getRailLength() {
		return railLength;
	}

	public ObjectArrayList<VehicleCar> getVehicleCars() {
		return vehicleCars;
	}

	public boolean getIsManual() {
		return maxVehicles < 0;
	}

	public boolean getIsUnlimited() {
		return maxVehicles == 0;
	}

	public long getMaxVehicles() {
		return getIsManual() ? 1 : maxVehicles;
	}

	public int getDelayedVehicleSpeedIncreasePercentage() {
		return (int) delayedVehicleSpeedIncreasePercentage;
	}

	public int getDelayedVehicleReduceDwellTimePercentage() {
		return (int) delayedVehicleReduceDwellTimePercentage;
	}

	public int getTransportModeOrdinal() {
		return transportMode.ordinal();
	}

	public boolean getEarlyVehicleIncreaseDwellTime() {
		return earlyVehicleIncreaseDwellTime;
	}

	public double getMaxManualSpeed() {
		return maxManualSpeed;
	}

	public int getManualToAutomaticTime() {
		return (int) manualToAutomaticTime;
	}

	public double getAcceleration() {
		return acceleration;
	}

	public double getDeceleration() {
		return deceleration;
	}

	public void setVehicleCars(ObjectArrayList<VehicleCar> newVehicleCars) {
		vehicleCars.clear();
		double tempVehicleLength = 0;
		for (int i = 0; i < newVehicleCars.size(); i++) {
			final VehicleCar vehicleCar = newVehicleCars.get(i);
			if (tempVehicleLength + vehicleCar.getTotalLength(i == 0, true) > railLength) {
				break;
			}
			vehicleCars.add(vehicleCar);
			tempVehicleLength += vehicleCar.getTotalLength(i == 0, false);
			if (vehicleCars.size() >= transportMode.maxLength) {
				break;
			}
		}
	}

	public void setIsManual(boolean isManual) {
		maxVehicles = transportMode.continuousMovement ? 0 : (isManual ? -1 : 1);
	}

	public void setUnlimitedVehicles(boolean unlimitedVehicles) {
		maxVehicles = transportMode.continuousMovement ? 0 : (unlimitedVehicles ? 0 : 1);
	}

	public void setMaxVehicles(int newMaxVehicles) {
		maxVehicles = transportMode.continuousMovement ? 0 : Math.max(1, newMaxVehicles);
	}

	public void setDelayedVehicleSpeedIncreasePercentage(int delayedVehicleSpeedIncreasePercentage) {
		this.delayedVehicleSpeedIncreasePercentage = Utilities.clampSafe(delayedVehicleSpeedIncreasePercentage, 0, 100);
	}

	public void setDelayedVehicleReduceDwellTimePercentage(int delayedVehicleReduceDwellTimePercentage) {
		this.delayedVehicleReduceDwellTimePercentage = Utilities.clampSafe(delayedVehicleReduceDwellTimePercentage, 0, 100);
	}

	public void setEarlyVehicleIncreaseDwellTime(boolean earlyVehicleIncreaseDwellTime) {
		this.earlyVehicleIncreaseDwellTime = earlyVehicleIncreaseDwellTime;
	}

	public void setMaxManualSpeed(double maxManualSpeed) {
		this.maxManualSpeed = maxManualSpeed;
	}

	public void setManualToAutomaticTime(int manualToAutomaticTime) {
		this.manualToAutomaticTime = manualToAutomaticTime;
	}

	public void setAcceleration(double newAcceleration) {
		acceleration = transportMode.continuousMovement ? MAX_ACCELERATION : roundAcceleration(newAcceleration);
	}

	public void setDeceleration(double newDeceleration) {
		deceleration = transportMode.continuousMovement ? MAX_ACCELERATION : roundAcceleration(newDeceleration);
	}

	public String getDepotName() {
		return area == null ? "" : area.getName();
	}

	public static double getRailLength(double rawRailLength) {
		return Utilities.round(rawRailLength, 3);
	}

	public static double getTotalVehicleLength(ObjectArrayList<VehicleCar> vehicleCars) {
		double totalVehicleLength = 0;
		for (int i = 0; i < vehicleCars.size(); i++) {
			totalVehicleLength += vehicleCars.get(i).getTotalLength(i == 0, i == vehicleCars.size() - 1);
		}
		return totalVehicleLength;
	}

	public static double roundAcceleration(double acceleration) {
		final double tempAcceleration = Utilities.round(acceleration, 8);
		return tempAcceleration <= 0 ? ACCELERATION_DEFAULT : Utilities.clampSafe(tempAcceleration, MIN_ACCELERATION, MAX_ACCELERATION);
	}
}
