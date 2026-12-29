package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Bind a model to a business type by class literal or fully qualified name. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface JavaClass {
	Class<?> value() default void.class;

	String name() default "";
}
