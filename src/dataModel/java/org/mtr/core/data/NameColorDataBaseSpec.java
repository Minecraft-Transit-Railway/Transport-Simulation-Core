package org.mtr.core.data;

import org.mtr.core.generator.javadsl.ConstructorContext;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Id;
import org.mtr.core.generator.javadsl.Range;

@Generate
public abstract class NameColorDataBaseSpec {

	@Id @Final long id = new java.util.Random().nextLong();

	@Final TransportMode transportMode;

	String name;

	@Range(min = 0, max = 16777215) long color;

	@ConstructorContext Data data;
}
