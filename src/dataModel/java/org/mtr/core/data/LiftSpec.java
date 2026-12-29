package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.tool.Angle;

@Generate
@SavedEntity
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class LiftSpec extends NameColorDataBaseSpec {

	@Range(min = 1) double height;

	@Range(min = 1) double width;

	@Range(min = 1) double depth;

	double offsetX;

	double offsetY;

	double offsetZ;

	boolean isDoubleSided;

	String style;

	Angle angle;

	@Range(min = 0) double railProgress;

	@Range(min = 0) double speed;

	@Range(min = 0) long stoppingCoolDown;

	ObjectArrayList<LiftFloor> floors;

	ObjectArrayList<LiftInstruction> instructions;

	ObjectArrayList<VehicleRidingEntity> ridingEntities;
}
