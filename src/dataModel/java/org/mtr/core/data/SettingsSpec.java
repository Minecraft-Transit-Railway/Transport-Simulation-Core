package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaImplements;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.Save;
import org.mtr.core.generator.javadsl.SavePolicy;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.serializer.SerializedDataBaseWithId;

@Generate
@SavedEntity
@JavaImplements(SerializedDataBaseWithId.class)
public class SettingsSpec {

	@Save(SavePolicy.ALWAYS_DEFERRED) @Final @Range(min = 0) long lastSimulationMillis;

	@Save(SavePolicy.ALWAYS_DEFERRED) long gameMillis;

	@Save(SavePolicy.ALWAYS_DEFERRED) long gameMillisPerDay = 1200000;

	@Save(SavePolicy.ALWAYS_DEFERRED) boolean timeMoving;

	@Save(SavePolicy.ALWAYS_DEFERRED) long lastSetGameMillisMidnight;
}
