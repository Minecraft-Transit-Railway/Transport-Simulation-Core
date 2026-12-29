package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Enable JSON operations on the complete saved layout. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface GenerateJsonCodec {
	Direction value() default Direction.BOTH;

	enum Direction { READ, WRITE, BOTH }
}
