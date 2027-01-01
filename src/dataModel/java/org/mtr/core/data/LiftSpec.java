package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.Save;
import org.mtr.core.generator.javadsl.SavePolicy;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.tool.Angle;

@Generate
@SavedEntity
@JavaExtends(NameColorDataBase.class)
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

	@Save(SavePolicy.ALWAYS_DEFERRED) @Range(min = 0) double railProgress;

	@Save(SavePolicy.ALWAYS_DEFERRED) @Range(min = 0) double speed;

	@Save(SavePolicy.ALWAYS_DEFERRED) @Range(min = 0) long stoppingCoolDown;

	ObjectArrayList<LiftFloor> floors;

	@Save(SavePolicy.ALWAYS_DEFERRED) ObjectArrayList<LiftInstruction> instructions;

	@Save(SavePolicy.ALWAYS_DEFERRED) ObjectArrayList<VehicleRidingEntity> ridingEntities;
}
