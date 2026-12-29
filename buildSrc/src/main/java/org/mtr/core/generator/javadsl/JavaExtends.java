package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Business superclass bridging to the generated parent. Use name for a qualified, possibly parameterized type. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface JavaExtends {
	Class<?> value() default void.class;

	String name() default "";
}
