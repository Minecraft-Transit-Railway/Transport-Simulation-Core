package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Enable root columns. The optional class literal or fully qualified name applies only to root loading. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface SavedEntity {
	Class<?> value() default void.class;

	String name() default "";
}
