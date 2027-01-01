package org.mtr.core.data;

import it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.*;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.TrainSignaling.ConflictResource;
import org.mtr.core.generated.data.RailSchema;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * One physical track segment in the world &mdash; the building block every {@link Vehicle}
 * actually moves along.
 *
 * <p>A rail spans two endpoints with directional speed limits, a curve {@link Shape} and a
 * tilt profile (delegated to {@link RailMath} for geometry); flags such as {@link #isPlatform},
 * {@link #isSiding}, {@link #canTurnBack}, {@link #canConnectRemotely} and
 * {@link #canHaveSignal} classify how the simulator may use it. Signal-block reservations
 * are tracked in pairs of pre-/currently-blocked vehicle id maps so the
 * {@link BlockReservation} state machine can distinguish "I'm holding this segment for a
 * vehicle that has not yet entered" from "a vehicle is occupying this segment now".</p>
 *
 * <p>Construction is funneled through the {@code newXxxRail(&hellip;)} static factories and
 * {@link #copy(Rail, ObjectArrayList)} so that the various rail flavours (generic, turn-back,
 * platform, siding) all run through a single canonical constructor.</p>
 */
public final class Rail extends RailSchema {

	private @Nullable String storageKey;
	private long manualBlockCooldown;
	private @Nullable ConflictResource pathTrack;
	private @Nullable Long2ObjectOpenHashMap<ConflictResource> pathColorGroups;

	public final double speedLimit1MetersPerMillisecond;
	public final double speedLimit2MetersPerMillisecond;
	public final RailMath railMath;

	private final ObjectOpenHashSet<Rail> connectedRails1 = new ObjectOpenHashSet<>();
	private final ObjectOpenHashSet<Rail> connectedRails2 = new ObjectOpenHashSet<>();
	private Long2LongAVLTreeMap preBlockedVehicleIds = new Long2LongAVLTreeMap();
	private Long2LongAVLTreeMap currentlyBlockedVehicleIds = new Long2LongAVLTreeMap();
	private Long2LongAVLTreeMap preBlockedVehicleIdsOld = new Long2LongAVLTreeMap();
	private Long2LongAVLTreeMap currentlyBlockedVehicleIdsOld = new Long2LongAVLTreeMap();
	private boolean preBlockedVehicleIdsChanged;
	private boolean currentlyBlockedVehicleIdsChanged;
	private final LongArrayList manualBlockColors = new LongArrayList();
	private final boolean reversePositions;

	private static final int MANUAL_BLOCK_DURATION = 1000;
	private static final java.util.HexFormat STORAGE_HEX = java.util.HexFormat.of().withUpperCase();

	@Override
	public String getStorageKey() {
		if (storageKey == null) storageKey = storageKey(position1, position2);
		return storageKey;
	}

	/** Preserve the existing endpoint order. Comparing packed longs would reorder negative Y or Z. */
	public static String storageKey(Position first, Position second) {
		final boolean reverse = first.compareTo(second) > 0;
		return STORAGE_HEX.toHexDigits((reverse ? second : first).toRailNodeKey()) + "-" +
				STORAGE_HEX.toHexDigits((reverse ? first : second).toRailNodeKey());
	}

	{
		// Older lists may contain the same connection several times.
		if (signalColors.size() > 1) setSignalColors(signalColorSet());
		reversePositions = position1.compareTo(position2) > 0;
		railMath = reversePositions ? new RailMath(
			position2, angle2,
			position1, angle1,
			shape, verticalRadius, (int) Utilities.clampSafe(tiltPoints, 2, 7),
			tiltAngleDegrees2, tiltAngleDistance2a, tiltAngleDegrees2a, tiltAngleDegrees2b, tiltAngleDistance2b, tiltAngleDegreesMiddle, tiltAngleDistance1b, tiltAngleDegrees1b, tiltAngleDegrees1a, tiltAngleDistance1a, tiltAngleDegrees1
		) : new RailMath(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, (int) Utilities.clampSafe(tiltPoints, 2, 7),
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2
		);
		speedLimit1MetersPerMillisecond = Utilities.kilometersPerHourToMetersPerMillisecond(speedLimit1);
		speedLimit2MetersPerMillisecond = Utilities.kilometersPerHourToMetersPerMillisecond(speedLimit2);
	}

	public static Rail newRail(Position position1, Angle angle1, Position position2, Angle angle2, Shape shape, double verticalRadius, long tiltPoints, double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2, ObjectArrayList<String> styles, long speedLimit1, long speedLimit2, boolean isPlatform, boolean isSiding, boolean canAccelerate, boolean canConnectRemotely, boolean canHaveSignal, TransportMode transportMode) {
		return new Rail(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			styles, speedLimit1, speedLimit2,
			isPlatform, isSiding, canAccelerate, false, canConnectRemotely, canHaveSignal, transportMode
		);
	}

	public static Rail newTurnBackRail(Position position1, Angle angle1, Position position2, Angle angle2, Shape shape, double verticalRadius, long tiltPoints, double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2, ObjectArrayList<String> styles, TransportMode transportMode) {
		return new Rail(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			styles, 80, 80,
			false, false, false, true, false, false, transportMode
		);
	}

	public static Rail newPlatformRail(Position position1, Angle angle1, Position position2, Angle angle2, Shape shape, double verticalRadius, long tiltPoints, double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2, ObjectArrayList<String> styles, TransportMode transportMode) {
		return newPlatformOrSidingRail(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			styles, true, transportMode
		);
	}

	public static Rail newSidingRail(Position position1, Angle angle1, Position position2, Angle angle2, Shape shape, double verticalRadius, long tiltPoints, double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2, ObjectArrayList<String> styles, TransportMode transportMode) {
		return newPlatformOrSidingRail(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			styles, false, transportMode
		);
	}

	private static Rail newPlatformOrSidingRail(Position position1, Angle angle1, Position position2, Angle angle2, Shape shape, double verticalRadius, long tiltPoints, double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2, ObjectArrayList<String> styles, boolean isPlatform, TransportMode transportMode) {
		final long speedLimit = isPlatform ? 80 : 40;
		return new Rail(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			styles, speedLimit, speedLimit,
			isPlatform, !isPlatform, false, false, false, true, transportMode
		);
	}

	public static Rail copy(Rail rail, Shape newShape, double newVerticalRadius, long newTiltPoints, double newTiltAngleDegrees1, double newTiltAngleDistance1a, double newTiltAngleDegrees1a, double newTiltAngleDegrees1b, double newTiltAngleDistance1b, double newTiltAngleDegreesMiddle, double newTiltAngleDistance2b, double newTiltAngleDegrees2b, double newTiltAngleDegrees2a, double newTiltAngleDistance2a, double newTiltAngleDegrees2) {
		return new Rail(
			rail.position1, rail.angle1,
			rail.position2, rail.angle2,
			newShape, newVerticalRadius, newTiltPoints,
			newTiltAngleDegrees1, newTiltAngleDistance1a, newTiltAngleDegrees1a, newTiltAngleDegrees1b, newTiltAngleDistance1b, newTiltAngleDegreesMiddle, newTiltAngleDistance2b, newTiltAngleDegrees2b, newTiltAngleDegrees2a, newTiltAngleDistance2a, newTiltAngleDegrees2,
			rail.styles, rail.speedLimit1, rail.speedLimit2,
			rail.isPlatform, rail.isSiding, rail.canAccelerate, rail.canTurnBack, rail.canConnectRemotely, rail.canHaveSignal, rail.transportMode
		);
	}

	public static Rail copy(Rail rail, ObjectArrayList<String> newStyles) {
		return new Rail(
			rail.position1, rail.angle1,
			rail.position2, rail.angle2,
			rail.shape, rail.verticalRadius, rail.tiltPoints,
			rail.tiltAngleDegrees1, rail.tiltAngleDistance1a, rail.tiltAngleDegrees1a, rail.tiltAngleDegrees1b, rail.tiltAngleDistance1b, rail.tiltAngleDegreesMiddle, rail.tiltAngleDistance2b, rail.tiltAngleDegrees2b, rail.tiltAngleDegrees2a, rail.tiltAngleDistance2a, rail.tiltAngleDegrees2,
			newStyles, rail.speedLimit1, rail.speedLimit2,
			rail.isPlatform, rail.isSiding, rail.canAccelerate, rail.canTurnBack, rail.canConnectRemotely, rail.canHaveSignal, rail.transportMode
		);
	}

	private Rail(
		Position position1, Angle angle1,
		Position position2, Angle angle2,
		Rail.Shape shape, double verticalRadius, long tiltPoints,
		double tiltAngleDegrees1, double tiltAngleDistance1a, double tiltAngleDegrees1a, double tiltAngleDegrees1b, double tiltAngleDistance1b, double tiltAngleDegreesMiddle, double tiltAngleDistance2b, double tiltAngleDegrees2b, double tiltAngleDegrees2a, double tiltAngleDistance2a, double tiltAngleDegrees2,
		ObjectArrayList<String> styles, long speedLimit1, long speedLimit2,
		boolean isPlatform, boolean isSiding, boolean canAccelerate, boolean canTurnBack, boolean canConnectRemotely, boolean canHaveSignal, TransportMode transportMode
	) {
		super(
			position1, angle1,
			position2, angle2,
			shape, verticalRadius, tiltPoints,
			tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, tiltAngleDegrees2,
			speedLimit1, speedLimit2,
			isPlatform, isSiding, canAccelerate, canTurnBack, canConnectRemotely, canHaveSignal, transportMode
		);
		this.styles.addAll(styles);
		stylesMigratedLegacy = true;
	}

	public Rail(Request request) {
		this(
			request.position1(), request.angle1(), request.position2(), request.angle2(),
			request.shape(), request.verticalRadius(), request.tiltPoints(),
			request.tiltAngleDegrees1(), request.tiltAngleDistance1a(), request.tiltAngleDegrees1a(), request.tiltAngleDegrees1b(), request.tiltAngleDistance1b(),
			request.tiltAngleDegreesMiddle(), request.tiltAngleDistance2b(), request.tiltAngleDegrees2b(), request.tiltAngleDegrees2a(), request.tiltAngleDistance2a(), request.tiltAngleDegrees2(),
			request.styles(), request.speedLimit1(), request.speedLimit2(),
			request.isPlatform(), request.isSiding(), request.canAccelerate(), request.canTurnBack(), request.canConnectRemotely(), request.canHaveSignal(), request.transportMode()
		);
	}

	public Rail(Fields fields) {
		super(fields);
	}

	public Rail(MessageUnpacker in) throws IOException {
		super(in);
	}

	/**
	 * A rail is valid if all the following conditions are met:
	 * <ul>
	 * <li>At least one of the speeds must be greater than 0</li>
	 * <li>Rail shape must be valid</li>
	 * <li>The rail is either a platform, a siding, neither, but not both</li>
	 * </ul>
	 *
	 * @return whether the above conditions are met
	 */
	@Override
	public boolean isValid() {
		return (speedLimit1 > 0 || speedLimit2 > 0) && railMath.isValid() && (!isPlatform || !isSiding);
	}

	@Override
	protected Position getPosition1() {
		return position1;
	}

	@Override
	protected Position getPosition2() {
		return position2;
	}

	public TransportMode getTransportMode() {
		return transportMode;
	}

	public Angle getStartAngle(boolean reversed) {
		return reversePositions == reversed ? angle1 : angle2;
	}

	public Angle getStartAngle(Position startPosition) {
		return position1.equals(startPosition) ? angle1 : angle2;
	}

	public int getTiltPoints() {
		return (int) Utilities.clampSafe(tiltPoints, 2, 7);
	}

	public double getTiltAngleDegrees1() {
		return tiltAngleDegrees1;
	}

	public double getTiltAngleDistance1a() {
		return tiltAngleDistance1a;
	}

	public double getTiltAngleDegrees1a() {
		return tiltAngleDegrees1a;
	}

	public double getTiltAngleDegrees1b() {
		return tiltAngleDegrees1b;
	}

	public double getTiltAngleDistance1b() {
		return tiltAngleDistance1b;
	}

	public double getTiltAngleDegreesMiddle() {
		return tiltAngleDegreesMiddle;
	}

	public double getTiltAngleDistance2b() {
		return tiltAngleDistance2b;
	}

	public double getTiltAngleDegrees2b() {
		return tiltAngleDegrees2b;
	}

	public double getTiltAngleDegrees2a() {
		return tiltAngleDegrees2a;
	}

	public double getTiltAngleDistance2a() {
		return tiltAngleDistance2a;
	}

	public double getTiltAngleDegrees2() {
		return tiltAngleDegrees2;
	}

	public ObjectImmutableList<DoubleDoubleImmutablePair> getTiltPointsAndAngles() {
		return railMath.getTiltPointsAndAngles(reversePositions);
	}

	public double getSpeedLimitMetersPerMillisecond(boolean reversed) {
		return reversePositions == reversed ? speedLimit1MetersPerMillisecond : speedLimit2MetersPerMillisecond;
	}

	public double getSpeedLimitMetersPerMillisecond(Position startPosition) {
		return position1.equals(startPosition) ? speedLimit1MetersPerMillisecond : speedLimit2MetersPerMillisecond;
	}

	public long getSpeedLimitKilometersPerHour(boolean reversed) {
		return reversePositions == reversed ? speedLimit1 : speedLimit2;
	}

	public boolean canAccelerate() {
		return canAccelerate;
	}

	public boolean isPlatform() {
		return isPlatform;
	}

	public boolean isSiding() {
		return isSiding;
	}

	public boolean canTurnBack() {
		return canTurnBack;
	}

	public boolean canConnectRemotely() {
		return canConnectRemotely;
	}

	public boolean closeTo(Position position, double radius) {
		return Utilities.isBetween(position, railMath.minX, railMath.minY, railMath.minZ, railMath.maxX, railMath.maxY, railMath.maxZ, radius);
	}

	public void tick1(Simulator simulator) {
		tick1(simulator.clients.toArray(new Client[simulator.clients.size()]));
	}

	public void tick1(Client[] clients) {
		final boolean needsUpdate = preBlockedVehicleIdsChanged || currentlyBlockedVehicleIdsChanged || preBlockedVehicleIds.size() != preBlockedVehicleIdsOld.size() || currentlyBlockedVehicleIds.size() != currentlyBlockedVehicleIdsOld.size();
		for (final Client client : clients) {
			if (closeTo(client.getPosition(), client.getUpdateRadius())) {
				client.update(this, needsUpdate);
			}
		}

		final Long2LongAVLTreeMap previousPreBlockedVehicleIds = preBlockedVehicleIdsOld;
		preBlockedVehicleIdsOld = preBlockedVehicleIds;
		preBlockedVehicleIds = previousPreBlockedVehicleIds;
		preBlockedVehicleIds.clear();

		final Long2LongAVLTreeMap previousCurrentlyBlockedVehicleIds = currentlyBlockedVehicleIdsOld;
		currentlyBlockedVehicleIdsOld = currentlyBlockedVehicleIds;
		currentlyBlockedVehicleIds = previousCurrentlyBlockedVehicleIds;
		currentlyBlockedVehicleIds.clear();

		preBlockedVehicleIdsChanged = false;
		currentlyBlockedVehicleIdsChanged = false;
	}

	public void tick2(long millisElapsed) {
		if (manualBlockCooldown > 0) {
			if (isNotBlocked(preBlockedVehicleIds, 0) && isNotBlocked(currentlyBlockedVehicleIds, 0) && isNotBlocked(preBlockedVehicleIdsOld, 0) && isNotBlocked(currentlyBlockedVehicleIdsOld, 0)) {
				manualBlockColors.forEach(color -> {
					final ConflictResource group = pathColorGroups == null ? null : pathColorGroups.get(color);
					if (group == null || !group.isHeld()) reserveRail(0, color, new ObjectOpenHashSet<>(), this, true);
				});
			}
			manualBlockCooldown = Math.max(0, manualBlockCooldown - millisElapsed);
		}
	}

	/**
	 * For newly created rails, look for connecting rails and copy the tilt angles.
	 *
	 * @return a copy of the rail with the new tilt angles
	 */
	public Rail getUpdatedRailTiltAnglesFromConnections(Data data) {
		Rail newRail1 = null;
		Rail newRail2 = null;

		for (final Rail rail : getConnectedRails(data, position1)) {
			final boolean useOpposite = rail.position2.equals(position1);
			newRail1 = getUpdatedRailTiltAngles(
				this, rail.getHexId(),
				useOpposite ? rail.position2 : rail.position1,
				useOpposite ? rail.angle2 : rail.angle1,
				useOpposite ? rail.tiltAngleDegrees2 * (rail.reversePositions ? 1 : -1) : rail.tiltAngleDegrees1 * (rail.reversePositions ? -1 : 1)
			);
			break;
		}

		for (final Rail rail : getConnectedRails(data, position2)) {
			final boolean useOpposite = rail.position1.equals(position2);
			newRail2 = getUpdatedRailTiltAngles(
				this, rail.getHexId(),
				useOpposite ? rail.position1 : rail.position2,
				useOpposite ? rail.angle1 : rail.angle2,
				useOpposite ? rail.tiltAngleDegrees1 * (rail.reversePositions ? -1 : 1) : rail.tiltAngleDegrees2 * (rail.reversePositions ? 1 : -1)
			);
			break;
		}

		return Rail.copy(
			this, shape, verticalRadius, tiltPoints,
			newRail1 == null ? tiltAngleDegrees1 : newRail1.tiltAngleDegrees1, tiltAngleDistance1a, tiltAngleDegrees1a, tiltAngleDegrees1b, tiltAngleDistance1b, tiltAngleDegreesMiddle, tiltAngleDistance2b, tiltAngleDegrees2b, tiltAngleDegrees2a, tiltAngleDistance2a, newRail2 == null ? tiltAngleDegrees2 : newRail2.tiltAngleDegrees2
		);
	}

	/**
	 * If a rail is a platform or siding, check to see if the corresponding platform or siding exists. Otherwise, create it. Look for connecting rails and update their tilt angles.
	 */
	public void checkOrCreateSavedRailAndUpdateTiltAngles(Simulator data, ObjectArrayList<Platform> platformsToAdd, ObjectArrayList<? super Siding> sidingsToAdd, ObjectArrayList<Rail> railsToUpdate) {
		if (isPlatform && data.platforms.stream().noneMatch(platform -> platform.containsPos(position1) && platform.containsPos(position2))) {
			final Platform platform = new Platform(position1, position2, transportMode, data);
			data.platforms.add(platform);
			platformsToAdd.add(platform);
		}

		if (isSiding && data.sidings.stream().noneMatch(siding -> siding.containsPos(position1) && siding.containsPos(position2))) {
			final Siding siding = new Siding(position1, position2, railMath.getLength(), transportMode, data);
			data.sidings.add(siding);
			sidingsToAdd.add(siding);
		}

		updateConnectingRailsTiltAngles(data, getConnectedRails(data, position1), getHexId(), position1, angle1, tiltAngleDegrees1 * (reversePositions ? -1 : 1), railsToUpdate);
		updateConnectingRailsTiltAngles(data, getConnectedRails(data, position2), getHexId(), position2, angle2, tiltAngleDegrees2 * (reversePositions ? 1 : -1), railsToUpdate);
	}

	public ObjectImmutableList<String> getStyles() {
		return new ObjectImmutableList<>(styles);
	}

	/** Keep the instance referenced by published routes, simple reservations and manual blocks. */
	public boolean tryApplyStyles(Request request) {
		// Request includes every editable field. Compare with just the proposed styles substituted.
		if (!new Request(copy(this, request.styles())).equals(request)) return false;
		return applyRequestFields(request);
	}

	public IntAVLTreeSet getSignalColors() {
		final IntAVLTreeSet returnSet = new IntAVLTreeSet();
		signalColors.forEach(color -> returnSet.add((int) color));
		return returnSet;
	}

	/** Publish both indexes immediately so later edits in the same batch see the replacement. */
	public void replace(Data data) {
		final Rail previous = data.railIdMap.put(getHexId(), this);
		if (previous != null && previous != this) {
			copySignalColors(previous);
			// Replacing a link preserves both endpoints and its colors. Old plans may still use its locks.
			pathTrack = previous.pathTrack;
			pathColorGroups = previous.pathColorGroups == null ? null : previous.pathColorGroups.clone();
			data.rails.remove(previous);
		}
		data.rails.add(this);
		writePositionsToRailCache(data.positionsToRail);
	}

	public void copySignalColors(Rail rail) {
		signalColors.clear();
		signalColors.addAll(rail.signalColors);
	}

	public void iteratePreBlockedSignalColors(LongConsumer consumer) {
		preBlockedVehicleIds.keySet().forEach(consumer);
	}

	public void iterateCurrentlyBlockedSignalColors(LongConsumer consumer) {
		currentlyBlockedVehicleIds.keySet().forEach(consumer);
	}

	/** For initial construction and legacy import. Use SignalModification.tryApply for live edits. */
	public void applyModification(SignalModification modification) {
		if (!matchesPositions(modification)) return;
		final LongSet colors = signalColorSet();
		modification.applyTo(colors);
		setSignalColors(colors);
	}

	LongSet signalColorSet() {
		return new LongLinkedOpenHashSet(signalColors);
	}

	boolean hasSameSignalColors(LongSet colors) {
		return signalColors.size() == colors.size() && colors.containsAll(signalColors);
	}

	void setSignalColors(LongSet colors) {
		signalColors.clear();
		signalColors.addAll(colors);
	}

	/** Drop only the cached components that can split. Published blocks retain their lock sets. */
	public void invalidateColorGroupsBeforeRemoval() {
		if (pathColorGroups == null) return;
		for (final long color : signalColors) {
			if (!pathColorGroups.containsKey(color)) continue;
			final Set<Rail> members = new HashSet<>();
			members.add(this);
			expandColorGroup(color, members);
			for (final Rail rail : members) if (rail != this) rail.forgetColorGroup(color);
		}
	}

	void forgetColorGroup(long color) {
		if (pathColorGroups != null) pathColorGroups.remove(color);
	}

	boolean hasManualBlockRequest() {
		return manualBlockCooldown > 0 && !manualBlockColors.isEmpty();
	}

	// Include the seeds even when they are about to receive the color for the first time.
	static void expandColorGroup(long color, Set<Rail> members) {
		final ArrayDeque<Rail> pending = new ArrayDeque<>(members);
		while (!pending.isEmpty()) {
			final Rail rail = pending.removeFirst();
			for (final Rail next : rail.connectedRails1) if (next.signalColors.contains(color) && members.add(next)) pending.add(next);
			for (final Rail next : rail.connectedRails2) if (next.signalColors.contains(color) && members.add(next)) pending.add(next);
		}
	}

	/**
	 * Manually block a rail for one second (not with a vehicle). This should be called externally.
	 */
	public void blockRail(LongArrayList colors) {
		manualBlockCooldown = MANUAL_BLOCK_DURATION;
		manualBlockColors.clear();
		manualBlockColors.addAll(colors.isEmpty() ? signalColors : colors);
	}

	// Materialize only colors touched by a published route.
	// Always index the complete route. Return false on a repeated rail or a separated visit to a group.
	boolean indexRouteResources(Map<ConflictResource, Integer> lastSections, int index) {
		if (pathTrack == null) pathTrack = new ConflictResource();
		boolean singleVisit = lastSections.put(pathTrack, index) == null;
		for (final long color : signalColors) {
			if (pathColorGroups == null || !pathColorGroups.containsKey(color)) {
				final ConflictResource group = new ConflictResource();
				final Set<Rail> members = new HashSet<>();
				members.add(this);
				expandColorGroup(color, members);
				for (final Rail rail : members) {
					if (rail.pathColorGroups == null) rail.pathColorGroups = new Long2ObjectOpenHashMap<>();
					rail.pathColorGroups.putIfAbsent(color, group);
				}
			}
			final Integer previous = lastSections.put(pathColorGroups.get(color), index);
			if (previous != null && previous != index - 1) singleVisit = false;
		}
		return singleVisit;
	}

	boolean hasSignalColors() {
		return !signalColors.isEmpty();
	}

	boolean sharesSignalColorWith(Rail other) {
		for (long color : signalColors) if (other.signalColors.contains(color)) return true;
		return false;
	}

	boolean hasPathColorGroup(ConflictResource resource) {
		return pathColorGroups != null && pathColorGroups.containsValue(resource);
	}

	void addSimpleTrainProtection(Set<ConflictResource> resources) {
		if (pathTrack != null) resources.add(pathTrack);
		if (pathColorGroups != null) resources.addAll(pathColorGroups.values());
	}

	boolean isPathProtected() {
		if (pathTrack != null && pathTrack.isHeld()) return true;
		if (pathColorGroups != null) {
			for (final ConflictResource group : pathColorGroups.values()) if (group.isHeld()) return true;
		}
		return false;
	}

	boolean hasSimpleReservation() {
		return !preBlockedVehicleIds.isEmpty() || !preBlockedVehicleIdsOld.isEmpty() ||
				!currentlyBlockedVehicleIds.isEmpty() || !currentlyBlockedVehicleIdsOld.isEmpty();
	}

	// Inspect the published resources without indexing any new tracks or color groups.
	void forEachPathResource(BiConsumer<ConflictResource, @Nullable Long> consumer) {
		if (pathTrack != null) consumer.accept(pathTrack, null);
		if (pathColorGroups != null) pathColorGroups.long2ObjectEntrySet().forEach(entry -> consumer.accept(entry.getValue(), entry.getLongKey()));
	}

	interface ReservationConsumer {
		void accept(boolean previousFrame, BlockReservation state, long color, long vehicleId);
	}

	// Same order as hasSimpleReservation, including the old frame during admission.
	void forEachReservation(ReservationConsumer consumer) {
		preBlockedVehicleIds.long2LongEntrySet().forEach(entry -> consumer.accept(false, BlockReservation.PRE_RESERVE, entry.getLongKey(), entry.getLongValue()));
		preBlockedVehicleIdsOld.long2LongEntrySet().forEach(entry -> consumer.accept(true, BlockReservation.PRE_RESERVE, entry.getLongKey(), entry.getLongValue()));
		currentlyBlockedVehicleIds.long2LongEntrySet().forEach(entry -> consumer.accept(false, BlockReservation.CURRENTLY_RESERVE, entry.getLongKey(), entry.getLongValue()));
		currentlyBlockedVehicleIdsOld.long2LongEntrySet().forEach(entry -> consumer.accept(true, BlockReservation.CURRENTLY_RESERVE, entry.getLongKey(), entry.getLongValue()));
	}

	void forEachManualRequest(BiConsumer<Long, Long> consumer) {
		if (manualBlockCooldown > 0) for (long color : manualBlockColors) consumer.accept(color, manualBlockCooldown);
	}

	boolean isBlocked(long vehicleId, BlockReservation blockReservation) {
		if (isPathProtected()) return true;
		if (signalColors.isEmpty() || isNotBlocked(preBlockedVehicleIds, vehicleId) && isNotBlocked(currentlyBlockedVehicleIds, vehicleId) && isNotBlocked(preBlockedVehicleIdsOld, vehicleId) && isNotBlocked(currentlyBlockedVehicleIdsOld, vehicleId)) {
			if (blockReservation != BlockReservation.DO_NOT_RESERVE) {
				signalColors.forEach(color -> reserveRail(vehicleId, color, new ObjectOpenHashSet<>(), this, blockReservation == BlockReservation.CURRENTLY_RESERVE));
			}
			return false;
		} else {
			return true;
		}
	}

	void writePositionsToRailCache(Object2ObjectOpenHashMap<Position, Object2ObjectOpenHashMap<Position, Rail>> positionsToRail) {
		Data.put(positionsToRail, position1, position2, oldValue -> this, Object2ObjectOpenHashMap::new);
		Data.put(positionsToRail, position2, position1, oldValue -> this, Object2ObjectOpenHashMap::new);
	}

	void writeConnectedRailsCacheFromMap(Object2ObjectOpenHashMap<Position, Object2ObjectOpenHashMap<Position, Rail>> positionsToRail) {
		writeConnectedRailsCacheFromMap(positionsToRail, position1, connectedRails1);
		writeConnectedRailsCacheFromMap(positionsToRail, position2, connectedRails2);
	}

	private void writeConnectedRailsCacheFromMap(Object2ObjectOpenHashMap<Position, Object2ObjectOpenHashMap<Position, Rail>> positionsToRail, Position position, ObjectOpenHashSet<Rail> connectedRails) {
		connectedRails.clear();
		positionsToRail.getOrDefault(position, new Object2ObjectOpenHashMap<>()).forEach((connectedPosition, rail) -> {
			if (!equals(rail)) {
				connectedRails.add(rail);
			}
		});
	}

	/**
	 * A helper method that can be used for finding appropriate angles when creating rails.
	 *
	 * @return angles that make sense for the two supplied positions
	 */
	public static ObjectObjectImmutablePair<Angle, Angle> getAngles(Position positionStart, float angle1, Position positionEnd, float angle2) {
		final float angleDifference = (float) Math.toDegrees(Math.atan2(positionEnd.getZ() - positionStart.getZ(), positionEnd.getX() - positionStart.getX()));
		return new ObjectObjectImmutablePair<>(
			Angle.fromAngle(angle1 + (Angle.similarFacing(angleDifference, angle1) ? 0 : 180)),
			Angle.fromAngle(angle2 + (Angle.similarFacing(angleDifference, angle2) ? 180 : 0))
		);
	}

	private static void reserveRail(long vehicleId, long color, ObjectOpenHashSet<Rail> visitedRails, Rail rail, boolean currentlyBlocked) {
		if (!visitedRails.contains(rail) && rail.signalColors.contains(color)) {
			if (currentlyBlocked) {
				rail.currentlyBlockedVehicleIdsChanged |= !rail.currentlyBlockedVehicleIdsOld.containsKey(color);
				rail.currentlyBlockedVehicleIds.put(color, vehicleId);
			} else {
				rail.preBlockedVehicleIdsChanged |= !rail.preBlockedVehicleIdsOld.containsKey(color);
				rail.preBlockedVehicleIds.put(color, vehicleId);
			}
			visitedRails.add(rail);
			rail.connectedRails1.forEach(connectedRail -> reserveRail(vehicleId, color, visitedRails, connectedRail, currentlyBlocked));
			rail.connectedRails2.forEach(connectedRail -> reserveRail(vehicleId, color, visitedRails, connectedRail, currentlyBlocked));
		}
	}

	private static boolean isNotBlocked(Long2LongAVLTreeMap blockedVehicleIds, long vehicleId) {
		final LongIterator iterator = blockedVehicleIds.values().iterator();
		while (iterator.hasNext()) {
			if (iterator.nextLong() != vehicleId) {
				return false;
			}
		}
		return true;
	}

	private static void updateConnectingRailsTiltAngles(Data data, ObjectCollection<Rail> rails, String hexId, Position position, Angle angle, double tiltAngleDegrees, ObjectArrayList<Rail> railsToUpdate) {
		rails.forEach(rail -> {
			final Rail updatedRail = getUpdatedRailTiltAngles(rail, hexId, position, angle, tiltAngleDegrees);
			if (updatedRail != null) {
				updatedRail.replace(data);
				railsToUpdate.add(updatedRail);
			}
		});
	}

	@Nullable
	private static Rail getUpdatedRailTiltAngles(Rail rail, String hexId, Position position, Angle angle, double tiltAngleDegrees) {
		if (!rail.getHexId().equals(hexId)) {
			final boolean useOpposite = rail.position2.equals(position);
			final boolean sameAngle = (useOpposite ? rail.angle2 : rail.angle1) == angle;
			final double expectedTiltAngleDegrees = (rail.reversePositions == useOpposite == sameAngle ? 1 : -1) * tiltAngleDegrees;
			if (expectedTiltAngleDegrees != (useOpposite ? rail.tiltAngleDegrees2 : rail.tiltAngleDegrees1)) {
				return Rail.copy(
					rail, rail.shape, rail.verticalRadius, rail.tiltPoints,
					useOpposite ? rail.tiltAngleDegrees1 : expectedTiltAngleDegrees, rail.tiltAngleDistance1a, rail.tiltAngleDegrees1a, rail.tiltAngleDegrees1b, rail.tiltAngleDistance1b, rail.tiltAngleDegreesMiddle, rail.tiltAngleDistance2b, rail.tiltAngleDegrees2b, rail.tiltAngleDegrees2a, rail.tiltAngleDistance2a, useOpposite ? expectedTiltAngleDegrees : rail.tiltAngleDegrees2
				);
			}
		}

		return null;
	}

	private static ObjectCollection<Rail> getConnectedRails(Data data, Position position) {
		final Object2ObjectOpenHashMap<Position, Rail> railConnections = data.positionsToRail.get(position);
		return railConnections == null ? new ObjectArrayList<>() : railConnections.values();
	}

	public enum Shape {QUADRATIC, TWO_RADII, CABLE}

	public enum BlockReservation {DO_NOT_RESERVE, PRE_RESERVE, CURRENTLY_RESERVE}
}
