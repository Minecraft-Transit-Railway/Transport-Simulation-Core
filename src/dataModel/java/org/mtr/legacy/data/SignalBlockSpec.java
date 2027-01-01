package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaClass;
import org.mtr.core.generator.javadsl.JavaImplements;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.serializer.SerializedDataBaseWithId;

@Generate
@SavedEntity
@JavaClass(LegacySignalBlock.class)
@JavaImplements(SerializedDataBaseWithId.class)
public class SignalBlockSpec {

	long color;

	ObjectArrayList<String> rails;
}
