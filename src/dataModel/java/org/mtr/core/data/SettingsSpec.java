package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaImplements;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.SavedEntity;

@Generate
@SavedEntity
@JavaImplements("org.mtr.core.serializer.SerializedDataBaseWithId")
public class SettingsSpec {

	@Final @Range(min = 0) long lastSimulationMillis;
}
