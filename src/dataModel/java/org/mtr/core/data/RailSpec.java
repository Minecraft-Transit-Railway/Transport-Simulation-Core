package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.NoC2S;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.tool.Angle;

@Generate
@SavedEntity
@GenerateRequestDto
@JavaExtends("org.mtr.core.data.TwoPositionsBase")
public class RailSpec {

	@Final Position position1;

	@Final Angle angle1;

	@Final Position position2;

	@Final Angle angle2;

	@Final Rail.Shape shape;

	@Final double verticalRadius;

	@Final long tiltPoints;

	@Final double tiltAngleDegrees1;

	@Final double tiltAngleDistance1a;

	@Final double tiltAngleDegrees1a;

	@Final double tiltAngleDegrees1b;

	@Final double tiltAngleDistance1b;

	@Final double tiltAngleDegreesMiddle;

	@Final double tiltAngleDistance2b;

	@Final double tiltAngleDegrees2b;

	@Final double tiltAngleDegrees2a;

	@Final double tiltAngleDistance2a;

	@Final double tiltAngleDegrees2;

	ObjectArrayList<String> styles;

	@Final long speedLimit1;

	@Final long speedLimit2;

	@Final boolean isPlatform;

	@Final boolean isSiding;

	@Final boolean canAccelerate;

	@Final boolean canTurnBack;

	@Final boolean canConnectRemotely;

	@Final boolean canHaveSignal;

	@NoC2S LongArrayList signalColors;

	@Final TransportMode transportMode;

	@NoC2S boolean stylesMigratedLegacy;
}
