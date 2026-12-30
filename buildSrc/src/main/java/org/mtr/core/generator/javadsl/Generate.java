package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Opt into build-time model generation. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface Generate {
}
