package org.jetbrains.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Compile-only stub (Minecraft 1.12.2 does not ship the JetBrains annotations jar). Never packaged
 * into the jar; the annotations have CLASS retention, and the JVM ignores annotations whose class is
 * absent, so bytecode compiled against this is unaffected.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER, ElementType.LOCAL_VARIABLE,
    ElementType.TYPE_USE, ElementType.TYPE_PARAMETER })
public @interface NotNull {

    String value() default "";
}
