package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaClass;
import org.mtr.core.generator.javadsl.JavaImplements;
import org.mtr.core.generator.javadsl.SavedEntity;

@Generate
@SavedEntity
@JavaClass(LegacySignalBlock.class)
@JavaImplements("org.mtr.core.serializer.SerializedDataBaseWithId")
public class SignalBlockSpec {

	long color;

	ObjectArrayList<String> rails;
}
